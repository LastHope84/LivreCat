package com.example.myebookapp

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupInfo(
    val createdAt: Long,
    val appVersion: String,
    val includeBooks: Boolean,
    val bookCount: Int,
    val shelfCount: Int,
    /** Language packs the backup expects, as "en>it" keys. Model files are never included. */
    val translationPacks: List<String> = emptyList()
)

data class BackupSummary(
    val books: Int,
    val shelves: Int,
    val covers: Int,
    val bookFiles: Int
)

data class RestoreSummary(
    val books: Int,
    val shelves: Int,
    val bookFiles: Int,
    /** Packs the backup expected that this device does not have; never restored, only reported. */
    val missingTranslationPacks: List<Pair<String, String>> = emptyList()
)

/**
 * A backup is a plain .zip:
 *  - manifest.json: format, schema version, date, app version, whether books are included
 *  - library.json: books, shelves, shelf membership, conversion links, quotes, bookmarks and PDF annotations
 *  - prefs.json: app settings
 *  - covers/ and covers_export/: app-generated cover images
 *  - books/imports/, books/converted_epubs/ and books/created_epubs/: optional app-owned book files
 *
 * Restore replaces the library database in one transaction. Source ebook files
 * in the user's folders are never read, written or deleted.
 */
object BackupRestore {
    private const val FORMAT = "myebookapp-backup"
    private const val SCHEMA = 1
    private const val LAST_AUTO_SCAN_KEY = "last_auto_scan"

    private val PREF_NAMES = listOf(
        "my_ebook_theme_prefs",
        "my_ebook_reader_prefs_v2",
        "tts_prefs",
        "library_visibility",
        "my_ebook_folders",
        "my_ebook_history_prefs"
    )

    suspend fun export(
        context: Context,
        db: AppDatabase,
        uri: Uri,
        includeBooks: Boolean,
        onProgress: (String) -> Unit = {}
    ): BackupSummary = withContext(Dispatchers.IO) {
        val dao = db.bookDao()
        val books = dao.getAllBooksOnce()
        val shelves = dao.getAllCustomShelvesOnce()
        val shelfBooks = dao.getAllShelfBooksOnce()
        val links = dao.getAllConversionLinksOnce()
        val quotes = dao.getAllQuotesOnce()
        val bookmarks = dao.getAllBookmarksOnce()
        val pdfAnnotations = dao.getAllPdfAnnotationsOnce()
        val sessions = dao.getAllReadingSessionsOnce()
        val removedBooks = dao.getRemovedBooks()

        val library = JSONObject().apply {
            put("books", JSONArray().apply { books.forEach { put(it.toJson()) } })
            put("shelves", JSONArray().apply { shelves.forEach { put(it.toJson()) } })
            put("shelfBooks", JSONArray().apply { shelfBooks.forEach { put(it.toJson()) } })
            put("conversionLinks", JSONArray().apply { links.forEach { put(it.toJson()) } })
            put("quotes", JSONArray().apply { quotes.forEach { put(it.toJson()) } })
            put("bookmarks", JSONArray().apply { bookmarks.forEach { put(it.toJson()) } })
            put("pdfAnnotations", JSONArray().apply { pdfAnnotations.forEach { put(it.toJson()) } })
            put("readingSessions", JSONArray().apply { sessions.forEach { put(it.toJson()) } })
            put("removedBooks", JSONArray().apply { removedBooks.forEach { put(it.toJson()) } })
        }
        val manifest = JSONObject().apply {
            put("format", FORMAT)
            put("schemaVersion", SCHEMA)
            put("createdAt", System.currentTimeMillis())
            put("appVersion", appVersion(context))
            put("includeBooks", includeBooks)
            put("bookCount", books.size)
            put("shelfCount", shelves.size)
            // Model files stay on the device; the list is only a record of what
            // the backup was made with, so a restore can name what is missing.
            put("translationPacks", JSONArray().apply {
                TranslationPacks.installedKeys(context).forEach { put(it) }
            })
        }

        var covers = 0
        var bookFiles = 0
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: error("Could not open the backup file for writing.")
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putText("manifest.json", manifest.toString())
            zip.putText("library.json", library.toString())
            zip.putText("prefs.json", readPrefs(context).toString())
            onProgress("Backing up covers…")
            // Only files the library still points at: covers are keyed by URI
            // hash and export covers by timestamp, so rescans and restores leave
            // orphans behind. Packing those made a 113-book backup walk 20k files.
            val referenced = buildSet {
                books.forEach { book ->
                    book.coverPath?.let { add(it) }
                    book.exportCoverPath?.let { add(it) }
                    book.uriString?.let { add(it.removePrefix("file://")) }
                }
            }
            covers += zip.putDir(
                File(context.filesDir, "covers"), "covers",
                include = { it.absolutePath in referenced }
            ) { onProgress("Backing up covers… $it files") }
            covers += zip.putDir(
                File(context.filesDir, "covers_export"), "covers_export",
                include = { it.absolutePath in referenced }
            ) { onProgress("Backing up covers… $it files") }
            if (includeBooks) {
                bookFiles += zip.putDir(
                    File(context.filesDir, "imports"), "books/imports",
                    include = { it.absolutePath in referenced }
                ) { onProgress("Backing up books… $it files") }
                bookFiles += zip.putDir(
                    File(context.filesDir, "converted_epubs"), "books/converted_epubs",
                    include = { it.absolutePath in referenced }
                ) { onProgress("Backing up converted books… $it files") }
                bookFiles += zip.putDir(
                    File(context.filesDir, "created_epubs"), "books/created_epubs",
                    include = { it.absolutePath in referenced }
                ) { onProgress("Backing up created books… $it files") }
            }
        }
        BackupSummary(books.size, shelves.size, covers, bookFiles)
    }

    suspend fun inspect(context: Context, uri: Uri): BackupInfo = withContext(Dispatchers.IO) {
        val (manifestBytes, libraryBytes) = readManifestAndLibrary(context, uri)
        val manifest = JSONObject(String(manifestBytes, Charsets.UTF_8))
        if (manifest.optString("format") != FORMAT) error("This file is not a MyEbookApp backup.")
        if (manifest.optInt("schemaVersion", 0) > SCHEMA) {
            error("This backup was made by a newer version of the app.")
        }
        val library = JSONObject(String(libraryBytes
            ?: error("The backup is missing its library data."), Charsets.UTF_8))
        BackupInfo(
            createdAt = manifest.optLong("createdAt", 0L),
            appVersion = manifest.optString("appVersion", ""),
            includeBooks = manifest.optBoolean("includeBooks", false),
            bookCount = library.optJSONArray("books")?.length() ?: 0,
            shelfCount = library.optJSONArray("shelves")?.length() ?: 0,
            translationPacks = manifest.optJSONArray("translationPacks").toStrings().toList().sorted()
        )
    }

    suspend fun restore(
        context: Context,
        db: AppDatabase,
        uri: Uri,
        onProgress: (String) -> Unit = {}
    ): RestoreSummary =
        withContext(Dispatchers.IO) {
            val manifest = JSONObject(String(readEntry(context, uri, "manifest.json")
                ?: error("This file is not a MyEbookApp backup."), Charsets.UTF_8))
            if (manifest.optString("format") != FORMAT) error("This file is not a MyEbookApp backup.")
            if (manifest.optInt("schemaVersion", 0) > SCHEMA) {
                error("This backup was made by a newer version of the app.")
            }

            // One pass reads the library and preferences and unpacks covers/books.
            // Re-importing the same backup no longer reopens and re-reads the zip
            // for each piece, and replacing existing files is a fast rename.
            onProgress("Restoring files…")
            val archived = readLibraryAndExtract(
                context,
                uri,
                context.filesDir.path,
                manifest.optBoolean("includeBooks", false),
                onProgress
            )
            val library = JSONObject(String(archived.library
                ?: error("The backup is missing its library data."), Charsets.UTF_8))

            // A backup from a differently named app carries that package's paths.
            val filesDir = context.filesDir.path
            val books = library.optJSONArray("books").toObjects().mapNotNull { it.toBook() }
                .map { book ->
                    book.copy(
                        uriString = BackupPaths.rebaseUri(book.uriString, filesDir),
                        coverPath = BackupPaths.rebase(book.coverPath, filesDir),
                        exportCoverPath = BackupPaths.rebase(book.exportCoverPath, filesDir)
                    )
                }
                .distinctBy { it.id }
            val bookIds = books.mapTo(HashSet()) { it.id }
            val shelves = library.optJSONArray("shelves").toObjects().mapNotNull { it.toShelf() }
                .distinctBy { it.id }
                .distinctBy { it.name.lowercase() }
            val shelfIds = shelves.mapTo(HashSet()) { it.id }
            val shelfBooks = library.optJSONArray("shelfBooks").toObjects().mapNotNull { it.toShelfBook() }
                .filter { it.shelfId in shelfIds && it.bookId in bookIds }
                .distinctBy { it.shelfId to it.bookId }
            val links = library.optJSONArray("conversionLinks").toObjects().mapNotNull { it.toConversionLink() }
                .filter { it.sourceBookId in bookIds && it.outputBookId in bookIds && it.sourceBookId != it.outputBookId }
                .distinctBy { it.sourceBookId }
            val removed = library.optJSONArray("removedBooks").toObjects().mapNotNull { it.toRemovedBook() }
                .map { it.copy(uriString = BackupPaths.rebaseUri(it.uriString, filesDir)) }
                .distinctBy { it.uriString }
            val quotes = library.optJSONArray("quotes").toObjects().mapNotNull { it.toQuote() }
                .filter { it.bookId in bookIds }
                .distinctBy { it.id }
            val bookmarks = library.optJSONArray("bookmarks").toObjects().mapNotNull { it.toBookmark() }
                .filter { it.bookId in bookIds }
                .distinctBy { it.id }
            val pdfAnnotations = library.optJSONArray("pdfAnnotations").toObjects().mapNotNull { it.toPdfAnnotation() }
                .filter { it.bookId in bookIds }
                .distinctBy { it.id }
            val sessions = library.optJSONArray("readingSessions").toObjects().mapNotNull { it.toReadingSession() }
                .filter { it.bookId in bookIds }
                .distinctBy { it.id }

            // Files were extracted above: if extraction failed, the old library stays intact.
            val bookFiles = archived.bookFiles

            onProgress("Restoring library data…")
            val dao = db.bookDao()
            db.withTransaction {
                dao.deleteAllConversionLinks()
                dao.deleteAllShelfBooks()
                dao.deleteAllCustomShelves()
                dao.deleteAllQuotes()
                dao.deleteAllBookmarks()
                dao.deleteAllPdfAnnotations()
                dao.deleteAllReadingSessions()
                dao.clearAllRemoved()
                dao.deleteAllBooks()
                if (shelves.isNotEmpty()) dao.restoreCustomShelves(shelves)
                if (books.isNotEmpty()) dao.restoreBooks(books)
                if (links.isNotEmpty()) dao.restoreConversionLinks(links)
                if (shelfBooks.isNotEmpty()) dao.restoreShelfBooks(shelfBooks)
                if (quotes.isNotEmpty()) dao.restoreQuotes(quotes)
                if (bookmarks.isNotEmpty()) dao.restoreBookmarks(bookmarks)
                if (pdfAnnotations.isNotEmpty()) dao.restorePdfAnnotations(pdfAnnotations)
                if (sessions.isNotEmpty()) dao.restoreReadingSessions(sessions)
                if (removed.isNotEmpty()) dao.restoreRemoved(removed)
            }

            runCatching {
                archived.prefs?.let { applyPrefs(context, JSONObject(String(it, Charsets.UTF_8))) }
            }

            // Packs are not restored, only reported: the backup says which were
            // installed, the device says which it still has.
            val recordedPacks = manifest.optJSONArray("translationPacks").toStrings().toList()
            val missingPacks = TranslationPacks.missingFromBackup(context, recordedPacks)

            RestoreSummary(books.size, shelves.size, bookFiles, missingPacks)
        }

    // ---- books and shelves ----

    private fun BookEntity.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("uriString", uriString)
        put("fileName", fileName)
        put("format", format)
        put("fileSize", fileSize)
        put("lastModified", lastModified)
        put("title", title)
        put("author", author)
        put("publishingDate", publishingDate)
        put("publisher", publisher)
        put("language", language)
        put("coverPath", coverPath ?: JSONObject.NULL)
        put("lastLocatorJson", lastLocatorJson ?: JSONObject.NULL)
        put("progressPercent", progressPercent)
        put("lastOpenedAt", lastOpenedAt)
        put("metadataExtracted", metadataExtracted)
        put("series", series ?: JSONObject.NULL)
        put("seriesIndex", seriesIndex ?: JSONObject.NULL)
        put("tags", tags ?: JSONObject.NULL)
        put("metadataEdited", metadataEdited)
        put("exportCoverPath", exportCoverPath ?: JSONObject.NULL)
        put("isFavorite", isFavorite)
        put("readingStatus", readingStatus)
        put("scanRootUri", scanRootUri ?: JSONObject.NULL)
        put("scanParentId", scanParentId ?: JSONObject.NULL)
        put("sourceFormat", sourceFormat ?: JSONObject.NULL)
        put("receivedViaLocalSend", receivedViaLocalSend)
        put("rating", rating)
        put("journalNotes", journalNotes ?: JSONObject.NULL)
        put("journalOpinion", journalOpinion ?: JSONObject.NULL)
        put("inJournal", inJournal)
        put("journalOnly", journalOnly)
    }

    private fun JSONObject.toBook(): BookEntity? {
        val id = optLong("id", -1L)
        val uri = optString("uriString", "")
        val fileName = optString("fileName", "")
        val format = optString("format", "").uppercase()
        if (id <= 0 || uri.isBlank() || fileName.isBlank() || format.isBlank()) return null
        val status = optString("readingStatus", "NEW")
            .takeIf { it in setOf("NEW", "TBR", "READING", "FINISHED") } ?: "NEW"
        val seriesIndex = optDouble("seriesIndex", Double.NaN)
        val rating = optInt("rating", 0).coerceIn(0, 5)
        val journalNotes = optStringOrNull("journalNotes")
        val journalOpinion = optStringOrNull("journalOpinion")
        return BookEntity(
            id = id,
            uriString = uri,
            fileName = fileName,
            format = format,
            fileSize = optLong("fileSize", 0L),
            lastModified = optLong("lastModified", 0L),
            title = optString("title", fileName.substringBeforeLast('.')),
            author = optString("author", "Unknown"),
            publishingDate = optString("publishingDate", ""),
            publisher = optString("publisher", ""),
            language = optString("language", ""),
            coverPath = optStringOrNull("coverPath"),
            lastLocatorJson = optStringOrNull("lastLocatorJson"),
            progressPercent = optDouble("progressPercent", 0.0).coerceIn(0.0, 1.0),
            lastOpenedAt = optLong("lastOpenedAt", 0L),
            metadataExtracted = optBoolean("metadataExtracted", true),
            series = optStringOrNull("series"),
            seriesIndex = if (seriesIndex.isNaN()) null else seriesIndex,
            tags = optStringOrNull("tags"),
            metadataEdited = optBoolean("metadataEdited", false),
            exportCoverPath = optStringOrNull("exportCoverPath"),
            isFavorite = optBoolean("isFavorite", false),
            readingStatus = status,
            scanRootUri = optStringOrNull("scanRootUri"),
            scanParentId = optStringOrNull("scanParentId"),
            sourceFormat = sourceFormatFor(uri, optStringOrNull("sourceFormat")),
            receivedViaLocalSend = optBoolean("receivedViaLocalSend", false),
            rating = rating,
            journalNotes = journalNotes,
            journalOpinion = journalOpinion,
            inJournal = if (has("inJournal")) optBoolean("inJournal", false) else (rating > 0 || !journalNotes.isNullOrBlank() || !journalOpinion.isNullOrBlank()),
            journalOnly = optBoolean("journalOnly", false)
        )
    }

    private fun sourceFormatFor(uri: String, recorded: String?): String? {
        recorded?.trim()?.uppercase()?.takeIf { it.isNotBlank() }?.let { return it }
        // Backups made before the Created shelf did not record it for created books.
        return if (uri.contains("/created_epubs/")) BookCreator.SOURCE_FORMAT else null
    }

    private fun CustomShelf.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
    }

    private fun JSONObject.toShelf(): CustomShelf? {
        val id = optLong("id", -1L)
        val name = optString("name", "").trim()
        return if (id > 0 && name.isNotEmpty()) CustomShelf(id, name) else null
    }

    private fun CustomShelfBook.toJson(): JSONObject = JSONObject().apply {
        put("shelfId", shelfId)
        put("bookId", bookId)
    }

    private fun JSONObject.toShelfBook(): CustomShelfBook? {
        val shelfId = optLong("shelfId", -1L)
        val bookId = optLong("bookId", -1L)
        return if (shelfId > 0 && bookId > 0) CustomShelfBook(shelfId, bookId) else null
    }

    private fun ConversionLink.toJson(): JSONObject = JSONObject().apply {
        put("sourceBookId", sourceBookId)
        put("outputBookId", outputBookId)
    }

    private fun JSONObject.toConversionLink(): ConversionLink? {
        val source = optLong("sourceBookId", -1L)
        val output = optLong("outputBookId", -1L)
        return if (source > 0 && output > 0) ConversionLink(source, output) else null
    }

    private fun ReadingSessionEntity.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("bookId", bookId)
        put("startedAt", startedAt)
        put("endedAt", endedAt)
    }

    private fun JSONObject.toReadingSession(): ReadingSessionEntity? {
        val id = optLong("id", -1L)
        val bookId = optLong("bookId", -1L)
        val started = optLong("startedAt", 0L)
        val ended = optLong("endedAt", 0L)
        if (id <= 0 || bookId <= 0 || started <= 0 || ended < started) return null
        return ReadingSessionEntity(id = id, bookId = bookId, startedAt = started, endedAt = ended)
    }

    private fun BookmarkEntity.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("bookId", bookId)
        put("locatorJson", locatorJson ?: JSONObject.NULL)
        put("pageIndex", pageIndex ?: JSONObject.NULL)
        put("label", label ?: JSONObject.NULL)
        put("createdAt", createdAt)
    }

    private fun JSONObject.toBookmark(): BookmarkEntity? {
        val id = optLong("id", -1L)
        val bookId = optLong("bookId", -1L)
        if (id <= 0 || bookId <= 0) return null
        val locator = optStringOrNull("locatorJson")
        val page = optInt("pageIndex", -1).takeIf { it >= 0 }
        // A bookmark with neither a locator nor a page cannot be reopened.
        if (locator == null && page == null) return null
        return BookmarkEntity(
            id = id,
            bookId = bookId,
            locatorJson = locator,
            pageIndex = page,
            label = optStringOrNull("label"),
            createdAt = optLong("createdAt", System.currentTimeMillis())
        )
    }

    private fun QuoteEntity.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("bookId", bookId)
        put("text", text)
        put("locatorJson", locatorJson ?: JSONObject.NULL)
        put("pageIndex", pageIndex ?: JSONObject.NULL)
        put("label", label ?: JSONObject.NULL)
        put("createdAt", createdAt)
        put("note", note ?: JSONObject.NULL)
        put("highlightColor", highlightColor ?: JSONObject.NULL)
    }

    private fun PdfAnnotationEntity.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("bookId", bookId)
        put("pageIndex", pageIndex)
        put("kind", kind)
        put("color", color)
        put("opacity", opacity.toDouble())
        put("width", width.toDouble())
        put("dataJson", dataJson)
        put("createdAt", createdAt)
    }

    private fun JSONObject.toPdfAnnotation(): PdfAnnotationEntity? {
        val id = optLong("id", -1L)
        val bookId = optLong("bookId", -1L)
        val pageIndex = optInt("pageIndex", -1)
        val kind = optString("kind", "").trim().uppercase()
        val dataJson = optString("dataJson", "")
        if (id <= 0 || bookId <= 0 || pageIndex < 0 || kind.isEmpty() || dataJson.isBlank()) return null
        val opacity = optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f)
        val width = optDouble("width", 0.005).toFloat().coerceAtLeast(0.001f)
        return PdfAnnotationEntity(
            id = id,
            bookId = bookId,
            pageIndex = pageIndex,
            kind = kind,
            color = optInt("color", 0x212121) and 0xFFFFFF,
            opacity = opacity,
            width = width,
            dataJson = dataJson,
            createdAt = optLong("createdAt", System.currentTimeMillis())
        )
    }

    private fun JSONObject.toQuote(): QuoteEntity? {
        val id = optLong("id", -1L)
        val bookId = optLong("bookId", -1L)
        val text = optString("text", "").trim()
        if (id <= 0 || bookId <= 0 || text.isEmpty()) return null
        val page = optInt("pageIndex", -1)
        return QuoteEntity(
            id = id,
            bookId = bookId,
            text = text,
            locatorJson = optStringOrNull("locatorJson"),
            pageIndex = page.takeIf { it >= 0 },
            label = optStringOrNull("label"),
            note = optStringOrNull("note"),
            highlightColor = optStringOrNull("highlightColor"),
            createdAt = optLong("createdAt", 0L)
        )
    }

    private fun RemovedBook.toJson(): JSONObject = JSONObject().apply {
        put("uriString", uriString)
        put("identity", identity)
        put("fileName", fileName)
        put("removedAt", removedAt)
    }

    private fun JSONObject.toRemovedBook(): RemovedBook? {
        val uri = optString("uriString", "")
        val identity = optString("identity", "")
        val fileName = optString("fileName", "").ifBlank { uri.substringAfterLast('/') }
        if (uri.isBlank() || identity.isBlank()) return null
        return RemovedBook(uri, identity, fileName, optLong("removedAt", 0L))
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    // ---- preferences ----

    private fun readPrefs(context: Context): JSONObject {
        val root = JSONObject()
        for (name in PREF_NAMES) {
            val all = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
            if (all.isEmpty()) continue
            val values = JSONObject()
            for ((key, value) in all) {
                if (name == "my_ebook_theme_prefs" && key == LAST_AUTO_SCAN_KEY) continue
                values.put(key, encodePref(value) ?: continue)
            }
            if (values.length() > 0) root.put(name, values)
        }
        return root
    }

    private fun encodePref(value: Any?): JSONObject? = when (value) {
        is Boolean -> JSONObject().put("t", "b").put("v", value)
        is Int -> JSONObject().put("t", "i").put("v", value)
        is Long -> JSONObject().put("t", "l").put("v", value)
        is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
        is String -> JSONObject().put("t", "s").put("v", value)
        is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray().apply {
            value.filterIsInstance<String>().forEach { put(it) }
        })
        else -> null
    }

    private fun applyPrefs(context: Context, root: JSONObject) {
        for (name in PREF_NAMES) {
            val values = root.optJSONObject(name) ?: continue
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = prefs.edit().clear()
            val keys = values.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = values.optJSONObject(key) ?: continue
                when (item.optString("t")) {
                    "b" -> editor.putBoolean(key, item.optBoolean("v"))
                    "i" -> editor.putInt(key, item.optInt("v"))
                    "l" -> editor.putLong(key, item.optLong("v"))
                    "f" -> editor.putFloat(key, item.optDouble("v").toFloat())
                    "s" -> editor.putString(key, item.optString("v"))
                    "ss" -> editor.putStringSet(key, item.optJSONArray("v").toStrings())
                }
            }
            editor.commit()
        }
    }

    // ---- zip helpers ----

    private fun ZipOutputStream.putText(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    /**
     * Book formats and images are already compressed. Deflating them again costs
     * minutes of CPU on a large library and saves nothing, so those entries are
     * stored as-is; anything textual still compresses.
     */
    private val ALREADY_COMPRESSED = setOf(
        "epub", "cbz", "cbr", "pdf", "mobi", "azw", "azw3", "prc", "zip", "rar",
        "jpg", "jpeg", "png", "webp", "gif", "ttf", "otf", "woff", "woff2",
        "mp3", "m4a", "ogg", "opus"
    )

    private const val COPY_BUFFER = 256 * 1024
    private const val PROGRESS_BYTES = 8L * 1024 * 1024
    private const val PROGRESS_FILES = 20

    private fun ZipOutputStream.putDir(
        dir: File,
        prefix: String,
        include: (File) -> Boolean = { true },
        onProgress: (Int) -> Unit = {}
    ): Int {
        if (!dir.isDirectory) return 0
        var count = 0
        dir.walkTopDown().filter { it.isFile && include(it) }.forEach { file ->
            val relative = file.relativeTo(dir).invariantSeparatorsPath
            if (relative.isBlank() || relative.startsWith("..")) return@forEach
            val name = "$prefix/$relative"
            setLevel(
                if (name.substringAfterLast('.', "").lowercase() in ALREADY_COMPRESSED) {
                    java.util.zip.Deflater.NO_COMPRESSION
                } else {
                    java.util.zip.Deflater.DEFAULT_COMPRESSION
                }
            )
            putNextEntry(ZipEntry(name))
            file.inputStream().buffered(COPY_BUFFER).use { it.copyTo(this, COPY_BUFFER) }
            closeEntry()
            count++
            if (count % 20 == 0) onProgress(count)
        }
        return count
    }

    private data class ArchivedRestore(
        val library: ByteArray?,
        val prefs: ByteArray?,
        val bookFiles: Int
    )

    private fun readManifestAndLibrary(context: Context, uri: Uri): Pair<ByteArray, ByteArray?> {
        var manifest: ByteArray? = null
        var library: ByteArray? = null
        val input = context.contentResolver.openInputStream(uri) ?: error("Could not open the backup file.")
        input.buffered(COPY_BUFFER).use { buffered ->
            ZipInputStream(buffered).use { zip ->
                var entry = zip.nextEntry
                while (entry != null && (manifest == null || library == null)) {
                    if (!entry.isDirectory) {
                        when (entry.name) {
                            "manifest.json" -> manifest = zip.readBytes()
                            "library.json" -> library = zip.readBytes()
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        return (manifest ?: error("This file is not a MyEbookApp backup.")) to library
    }

    private fun readEntry(context: Context, uri: Uri, name: String): ByteArray? {
        val input = context.contentResolver.openInputStream(uri) ?: error("Could not open the backup file.")
        input.buffered(COPY_BUFFER).use { buffered ->
            ZipInputStream(buffered).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name == name) return zip.readBytes()
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        return null
    }

    private fun referencedTargets(libraryBytes: ByteArray, filesDir: String): Set<String> {
        val library = JSONObject(String(libraryBytes, Charsets.UTF_8))
        val array = library.optJSONArray("books") ?: return emptySet()
        val out = HashSet<String>()
        for (i in 0 until array.length()) {
            val book = array.optJSONObject(i) ?: continue
            book.optStringOrNull("coverPath")
                ?.let { BackupPaths.rebase(it, filesDir) }?.let { out.add(it) }
            book.optStringOrNull("exportCoverPath")
                ?.let { BackupPaths.rebase(it, filesDir) }?.let { out.add(it) }
            book.optStringOrNull("uriString")
                ?.let { BackupPaths.rebaseUri(it, filesDir).removePrefix("file://") }?.let { out.add(it) }
        }
        return out
    }

    private fun readLibraryAndExtract(
        context: Context,
        uri: Uri,
        filesDir: String,
        allowBooks: Boolean,
        onProgress: (String) -> Unit
    ): ArchivedRestore {
        var library: ByteArray? = null
        var prefs: ByteArray? = null
        var referenced: Set<String>? = null
        var books = 0
        var files = 0
        var totalBytes = 0L
        var reportedBytes = 0L
        val buffer = ByteArray(COPY_BUFFER)
        val input = context.contentResolver.openInputStream(uri) ?: error("Could not open the backup file.")
        input.buffered(COPY_BUFFER).use { buffered ->
            ZipInputStream(buffered).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        when (entry.name) {
                            "library.json" -> {
                                val bytes = zip.readBytes()
                                library = bytes
                                // Covers and books come after library.json in our
                                // archives. Older backups packed orphaned covers;
                                // skipping anything the library does not point at
                                // avoids unpacking tens of thousands of dead files.
                                referenced = runCatching { referencedTargets(bytes, filesDir) }.getOrNull()
                            }
                            "prefs.json" -> prefs = zip.readBytes()
                            else -> {
                                val name = entry.name
                                val allowed = allowBooks || !name.startsWith("books/")
                                val target = if (allowed) targetFor(context, name) else null
                                val refs = referenced
                                val keep = target != null && (refs == null || target.absolutePath in refs)
                                if (target != null && keep) {
                                    target.parentFile?.mkdirs()
                                    val temp = File(target.parentFile, target.name + ".restore_tmp")
                                    temp.outputStream().buffered(COPY_BUFFER).use { out ->
                                        while (true) {
                                            val read = zip.read(buffer)
                                            if (read <= 0) break
                                            out.write(buffer, 0, read)
                                            totalBytes += read
                                            if (totalBytes - reportedBytes >= PROGRESS_BYTES) {
                                                reportedBytes = totalBytes
                                                onProgress("Restoring files… ${totalBytes / (1024 * 1024)} MB")
                                            }
                                        }
                                    }
                                    installRestoredFile(temp, target)
                                    files++
                                    if (name.startsWith("books/")) books++
                                    if (files % PROGRESS_FILES == 0) {
                                        onProgress("Restoring files… $files files")
                                    }
                                }
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        return ArchivedRestore(library, prefs, books)
    }

    private fun installRestoredFile(temp: File, target: File) {
        // On Android, renameTo can refuse to overwrite an existing target, which
        // used to force a full second copy of every restored book on re-import.
        // Removing the old file first keeps repeated restores to one write.
        if (target.exists()) target.delete()
        if (temp.renameTo(target)) return
        temp.inputStream().buffered(COPY_BUFFER).use { input ->
            target.outputStream().buffered(COPY_BUFFER).use { out ->
                input.copyTo(out, COPY_BUFFER)
            }
        }
        temp.delete()
    }

    private fun targetFor(context: Context, name: String): File? {
        if (name.startsWith("/") || name.split('/').any { it == ".." }) return null
        val roots = listOf(
            "covers/" to File(context.filesDir, "covers"),
            "covers_export/" to File(context.filesDir, "covers_export"),
            "books/imports/" to File(context.filesDir, "imports"),
            "books/converted_epubs/" to File(context.filesDir, "converted_epubs"),
            "books/created_epubs/" to File(context.filesDir, "created_epubs")
        )
        for ((prefix, dir) in roots) {
            if (name.startsWith(prefix)) {
                val relative = name.removePrefix(prefix)
                if (relative.isNotBlank() && !relative.startsWith("/")) return File(dir, relative)
            }
        }
        return null
    }

    private fun JSONArray?.toObjects(): List<JSONObject> {
        if (this == null) return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until length()) optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun JSONArray?.toStrings(): Set<String> {
        if (this == null) return emptySet()
        val out = mutableSetOf<String>()
        for (i in 0 until length()) out.add(optString(i))
        return out
    }

    private fun appVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: ""
}
