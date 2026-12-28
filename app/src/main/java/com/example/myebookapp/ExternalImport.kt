package com.example.myebookapp

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Files opened from another app (Downloads, a file manager, a share sheet) only
 * carry a temporary read grant. Copying them into app storage lets the library
 * keep working after the granting app is gone.
 */
data class ImportBatch(val books: List<BookEntity>, val shelfName: String? = null)

object ExternalImport {
    private val SUPPORTED = mapOf(
        "epub" to "EPUB",
        "cbz" to "CBZ",
        "cbr" to "CBR",
        "pdf" to "PDF",
        "mobi" to "MOBI",
        "azw3" to "AZW3",
        "azw" to "AZW3",
        "prc" to "AZW3",
        "zip" to "CBZ",
        "rar" to "CBR"
    )

    /**
     * Imports one chosen file. A ZIP that holds books becomes a small library
     * shelf named after the archive: every supported book is extracted and
     * added as an ordinary entry, and a convenience copy is saved under
     * Downloads/MyEbookApp/<archive name>/ keeping any nested folders.
     */
    suspend fun importBatch(
        context: Context,
        uri: Uri,
        receivedViaLocalSend: Boolean = false
    ): ImportBatch = withContext(Dispatchers.IO) {
        val rawName = displayName(context, uri)
        val extension = resolveExtension(context, uri, rawName)
        if (extension != "zip") {
            return@withContext ImportBatch(listOf(import(context, uri, receivedViaLocalSend)))
        }
        val name = effectiveName(rawName.orEmpty(), extension)
        val entryNames = zipEntryNames(context, uri)
        val books = BookBundle.bookEntries(entryNames)
        if (books.isEmpty()) {
            return@withContext ImportBatch(listOf(import(context, uri, receivedViaLocalSend)))
        }
        importBookBundle(context, uri, name, books.toSet(), receivedViaLocalSend)
    }

    /**
     * Some share sources (Chrome downloads among them) hand over a content URI
     * whose display name has lost its extension, or a generic MIME type. Trust
     * a known extension first, then the MIME type, then the file's own bytes.
     */
    private fun resolveExtension(context: Context, uri: Uri, name: String?): String {
        val fromName = name.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (fromName.isNotEmpty() && (TextEpubConverter.supports(fromName) || SUPPORTED.containsKey(fromName))) {
            return fromName
        }
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim().orEmpty()
        val fromMime = when (mime) {
            "application/epub+zip" -> "epub"
            "application/pdf" -> "pdf"
            "application/x-mobipocket-ebook" -> "mobi"
            "application/vnd.amazon.mobi8-ebook" -> "azw3"
            "application/zip", "application/x-zip-compressed", "application/vnd.comicbook+zip",
            "application/x-cbz", "application/comicbook+zip", "application/x-comicbook+zip" -> null
            "application/vnd.comicbook-rar", "application/x-cbr", "application/x-rar-compressed",
            "application/vnd.rar", "application/x-rar" -> "rar"
            "text/html" -> "html"
            "application/xhtml+xml" -> "xhtml"
            "application/x-fictionbook+xml", "application/fb2+xml" -> "fb2"
            "application/msword" -> "doc"
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            "application/rtf", "text/rtf" -> "rtf"
            "application/vnd.oasis.opendocument.text" -> "odt"
            else -> null
        }
        val isZipMime = mime in setOf(
            "application/zip", "application/x-zip-compressed", "application/vnd.comicbook+zip",
            "application/x-cbz", "application/comicbook+zip", "application/x-comicbook+zip"
        )
        if (isZipMime) {
            val sniffed = sniffExtension(context, uri)
            return if (sniffed.isNotEmpty()) sniffed else "zip"
        }
        if (mime == "text/plain" || mime == "application/octet-stream" ||
            mime == "application/xml" || mime == "text/xml" || mime.isEmpty()) {
            val sniffed = sniffExtension(context, uri)
            if (sniffed.isNotEmpty()) return sniffed
            if (mime == "text/plain") return "txt"
        }
        if (fromMime != null) return fromMime
        return sniffExtension(context, uri)
    }

    /** Reads just enough bytes to tell a book apart when its name/MIME say nothing. */
    private fun sniffExtension(context: Context, uri: Uri): String {
        val stream = openRaw(context, uri) ?: return ""
        val head = ByteArray(4096)
        val read = runCatching {
            stream.use { input ->
                var total = 0
                while (total < head.size) {
                    val n = input.read(head, total, head.size - total)
                    if (n <= 0) break
                    total += n
                }
                total
            }
        }.getOrDefault(0)
        if (read <= 0) return ""
        if (read >= 4 && head[0] == '%'.code.toByte() && head[1] == 'P'.code.toByte() &&
            head[2] == 'D'.code.toByte() && head[3] == 'F'.code.toByte()) return "pdf"
        if (read >= 4 && head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte() &&
            head[2] == 0x11.toByte() && head[3] == 0xE0.toByte()) return "doc"
        if (read >= 4 && head[0] == 'R'.code.toByte() && head[1] == 'a'.code.toByte() &&
            head[2] == 'r'.code.toByte() && head[3] == '!'.code.toByte()) return "rar"
        if (read >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte()) {
            val names = runCatching { zipEntryNames(context, uri) }.getOrDefault(emptyList())
            return when {
                names.any { it.equals("word/document.xml", true) } -> "docx"
                names.any { it.equals("content.xml", true) } -> "odt"
                names.any { it.equals("META-INF/container.xml", true) } -> "epub"
                names.any { it.endsWith(".epub", true) } -> "zip"
                names.any { entry ->
                    entry.substringAfterLast('.', "").lowercase(Locale.ROOT) in
                        setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif")
                } -> "cbz"
                else -> "zip"
            }
        }
        if (read >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte()) return ""
        if (read >= 4 && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() &&
            head[2] == 'N'.code.toByte() && head[3] == 'G'.code.toByte()) return ""
        if (read >= 4 && head[0] == 'G'.code.toByte() && head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte()) return ""
        val text = String(head, 0, read, Charsets.ISO_8859_1)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (text.startsWith("{\\rtf")) return "rtf"
        val lower = text.lowercase(Locale.ROOT)
        if (lower.contains("<fictionbook")) return "fb2"
        if (lower.contains("<!doctype html") || lower.contains("<html")) return "html"
        val printable = text.count { it == '\n' || it == '\r' || it == '\t' || it.code in 0x20..0x7E || it.code >= 0xA0 }
        if (text.isNotEmpty() && printable >= text.length * 9 / 10) return "txt"
        return ""
    }

    private fun effectiveName(rawName: String, extension: String): String {
        if (extension.isEmpty()) return rawName
        if (rawName.substringAfterLast('.', "").equals(extension, ignoreCase = true)) return rawName
        val base = if ('.' in rawName) rawName.substringBeforeLast('.') else rawName
        return if (base.isBlank()) "imported.$extension" else "$base.$extension"
    }

    private fun zipEntryNames(context: Context, uri: Uri): List<String> {
        val stream = openRaw(context, uri)
            ?: throw IllegalStateException("Permission expired or the file moved.")
        val names = ArrayList<String>()
        try {
            stream.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            names += entry.name.replace('\\', '/').trimStart('/')
                            if (names.size > 20_000) throw IllegalStateException("This ZIP archive has too many entries.")
                        }
                        entry = zip.nextEntry
                    }
                }
            }
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException("This file is not a readable ZIP archive.", e)
        }
        return names
    }

    private fun openRaw(context: Context, uri: Uri): InputStream? =
        if (uri.scheme == "file") uri.path?.let { runCatching { File(it).inputStream() }.getOrNull() }
        else context.contentResolver.openInputStream(uri)

    private suspend fun importBookBundle(
        context: Context,
        uri: Uri,
        archiveName: String,
        bookNames: Set<String>,
        receivedViaLocalSend: Boolean = false
    ): ImportBatch {
        val dao = AppDatabase.getInstance(context).bookDao()
        val requestedShelf = BookBundle.shelfName(archiveName)
        val existingShelves = dao.getAllCustomShelvesOnce()
        val baseShelf = BookBundle.baseShelfName(requestedShelf)
        // Reuse the shelf from the first copy when Android or a browser saved a
        // second download as "Archive (1).zip", so the same books and folder
        // are not created twice.
        val matchedShelf = existingShelves.firstOrNull { it.name.equals(requestedShelf, ignoreCase = true) }
            ?: if (baseShelf != requestedShelf) {
                existingShelves.firstOrNull { it.name.equals(baseShelf, ignoreCase = true) }
            } else null
        val shelfName = matchedShelf?.name ?: requestedShelf
        val archiveFolder = if (matchedShelf != null) {
            BookBundle.folderForShelf(matchedShelf.name)
        } else {
            BookBundle.folderName(archiveName)
        }
        val archiveDir = File(File(context.filesDir, "imports").apply { mkdirs() }, "archives").apply { mkdirs() }
            .let { File(it, archiveFolder).apply { mkdirs() } }
        val canonicalRoot = archiveDir.canonicalPath + File.separator
        val freeBytes = archiveDir.usableSpace
        val extracted = ArrayList<Pair<File, List<String>>>()
        var totalBytes = 0L
        val source = openRaw(context, uri)
            ?: throw IllegalStateException("Permission expired or the file moved.")
        try {
            source.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val parts = BookBundle.safeRelativeParts(entry.name)
                            if (parts.isNotEmpty() && parts.joinToString("/") in bookNames) {
                                val target = File(archiveDir, parts.joinToString(File.separator))
                                if (target.canonicalPath.startsWith(canonicalRoot)) {
                                    target.parentFile?.mkdirs()
                                    var size = 0L
                                    try {
                                        target.outputStream().buffered().use { out ->
                                            val buffer = ByteArray(32 * 1024)
                                            while (true) {
                                                val read = zip.read(buffer)
                                                if (read <= 0) break
                                                size += read
                                                totalBytes += read
                                                BookBundle.extractionError(size, totalBytes, freeBytes)?.let {
                                                    throw IllegalStateException(it)
                                                }
                                                out.write(buffer, 0, read)
                                            }
                                        }
                                    } catch (e: Exception) {
                                        target.delete()
                                        throw e
                                    }
                                    if (size > 0) extracted += target to parts else target.delete()
                                }
                            }
                        }
                        entry = zip.nextEntry
                    }
                }
            }
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException("Could not read this ZIP archive.", e)
        }
        if (extracted.isEmpty()) throw IllegalStateException("No books could be read from this ZIP archive.")

        val books = ArrayList<BookEntity>()
        for ((file, parts) in extracted) {
            val extension = file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val format = SUPPORTED[extension]
            if (format == null) {
                file.delete()
                continue
            }
            val fileUri = Uri.fromFile(file)
            val meta = try {
                when (format) {
                    "EPUB" -> EpubParser.parseEpub(context, fileUri, file.name)
                    "CBZ" -> ComicParser.parse(context, fileUri, file.name).let {
                        EpubMetadata(
                            fileName = file.name,
                            title = it.title,
                            author = it.author,
                            publishingDate = it.publishingDate,
                            publisher = it.publisher,
                            language = it.language,
                            coverBitmap = it.coverBitmap,
                            series = it.series,
                            seriesIndex = it.seriesIndex,
                            tags = it.tags
                        )
                    }
                    "PDF" -> PdfParser.parse(context, fileUri.toString(), file.name, file.length(), file.lastModified())
                    "CBR" -> CbrParser.parse(context, fileUri, file.name, file.length(), file.lastModified())
                    else -> basicMeta(file.name)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                basicMeta(file.name)
            }
            val cover = meta.coverBitmap?.let { LibraryScanner.saveWebpThumbnail(context, fileUri.toString(), it) }
            val entry = BookEntity(
                uriString = fileUri.toString(),
                fileName = file.name,
                format = format,
                fileSize = file.length(),
                lastModified = file.lastModified(),
                title = meta.title,
                author = meta.author,
                publishingDate = meta.publishingDate,
                publisher = meta.publisher,
                language = meta.language,
                coverPath = cover,
                lastLocatorJson = null,
                progressPercent = 0.0,
                lastOpenedAt = 0L,
                metadataExtracted = true,
                series = meta.series,
                seriesIndex = meta.seriesIndex,
                tags = meta.tags,
                receivedViaLocalSend = receivedViaLocalSend
            )
            dao.clearRemoved(entry.uriString)
            dao.insertIgnore(entry)
            val stored = dao.getByUri(entry.uriString) ?: entry
            if (receivedViaLocalSend && !stored.receivedViaLocalSend) {
                dao.markReceivedViaLocalSend(stored.id)
                books += stored.copy(receivedViaLocalSend = true)
            } else {
                books += stored
            }
            runCatching { ImportCopies.save(context, file, BookBundle.downloadsFolder(archiveFolder, parts)) }
        }
        var shelf = matchedShelf
        if (shelf == null) {
            val newId = dao.createCustomShelf(CustomShelf(name = shelfName))
            shelf = if (newId != -1L) CustomShelf(id = newId, name = shelfName)
            else dao.getAllCustomShelvesOnce().firstOrNull { it.name.equals(shelfName, ignoreCase = true) }
        }
        shelf?.let { dao.addBooksToCustomShelf(it.id, books.map { book -> book.id }) }
        return ImportBatch(books, shelfName)
    }

    suspend fun import(
        context: Context,
        uri: Uri,
        receivedViaLocalSend: Boolean = false
    ): BookEntity = withContext(Dispatchers.IO) {
        val rawName = displayName(context, uri)
            ?: throw IllegalStateException("This file has no name. Save it to a folder and add the folder instead.")
        val extension = resolveExtension(context, uri, rawName)
        if (extension.isEmpty()) {
            throw IllegalStateException("This file type is not supported. Try EPUB, CBZ, PDF, MOBI, AZW3, TXT, HTML, FB2, DOC, DOCX, RTF or ODT.")
        }
        val name = effectiveName(rawName, extension)

        // Plain text, HTML, FictionBook, Word, RTF and OpenDocument files become EPUBs on import.
        if (TextEpubConverter.supports(extension)) {
            val converted = TextEpubConverter.convert(context, uri, name)
            runCatching { ImportCopies.save(context, converted) }
            val fileUri = Uri.fromFile(converted)
            val meta = try {
                EpubParser.parseEpub(context, fileUri, converted.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                basicMeta(converted.name)
            }
            val cover = meta.coverBitmap?.let { LibraryScanner.saveWebpThumbnail(context, fileUri.toString(), it) }
            val entry = BookEntity(
                uriString = fileUri.toString(),
                fileName = converted.name,
                format = "EPUB",
                fileSize = converted.length(),
                lastModified = converted.lastModified(),
                title = meta.title,
                author = meta.author,
                publishingDate = meta.publishingDate,
                publisher = meta.publisher,
                language = meta.language,
                coverPath = cover,
                lastLocatorJson = null,
                progressPercent = 0.0,
                lastOpenedAt = 0L,
                metadataExtracted = true,
                series = meta.series,
                seriesIndex = meta.seriesIndex,
                tags = meta.tags,
                sourceFormat = sourceFormatFor(extension),
                receivedViaLocalSend = receivedViaLocalSend
            )
            val dao = AppDatabase.getInstance(context).bookDao()
            dao.clearRemoved(entry.uriString)
            dao.insertIgnore(entry)
            val stored = dao.getByUri(entry.uriString)
                ?: throw IllegalStateException("Could not add the converted book to the library.")
            if (receivedViaLocalSend && !stored.receivedViaLocalSend) {
                dao.markReceivedViaLocalSend(stored.id)
                return@withContext stored.copy(receivedViaLocalSend = true)
            }
            return@withContext stored
        }

        val format = SUPPORTED[extension]
            ?: throw IllegalStateException("This file type is not supported. Try EPUB, CBZ, PDF, MOBI, AZW3, TXT, HTML, FB2, DOC, DOCX, RTF or ODT.")

        val dir = File(context.filesDir, "imports").apply { mkdirs() }
        val dest = destinationFile(context, dir, uri, name)
        val created = !dest.exists()
        if (created) {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Permission expired or the file moved.")
            input.use { source -> dest.outputStream().buffered().use { out -> source.copyTo(out) } }
        }
        if (dest.length() <= 0) {
            if (created) dest.delete()
            throw IllegalStateException("The file is empty.")
        }
        val fileUri = Uri.fromFile(dest)
        // .zip and .rar are accepted as comics only when they actually contain page images.
        if (extension == "zip" || extension == "rar") {
            try {
                if (format == "CBZ") ComicParser.parse(context, fileUri, dest.name)
                else CbrParser.parse(context, fileUri, dest.name, dest.length(), dest.lastModified())
            } catch (e: CancellationException) {
                if (created) dest.delete()
                throw e
            } catch (e: Exception) {
                if (created) dest.delete()
                throw IllegalStateException("This archive does not contain comic page images.", e)
            }
        }
        if (created) ImportCopies.save(context, dest)

        val meta = try {
            when (format) {
                "EPUB" -> EpubParser.parseEpub(context, fileUri, dest.name)
                "CBZ" -> ComicParser.parse(context, fileUri, dest.name).let {
                    EpubMetadata(
                        fileName = dest.name,
                        title = it.title,
                        author = it.author,
                        publishingDate = it.publishingDate,
                        publisher = it.publisher,
                        language = it.language,
                        coverBitmap = it.coverBitmap,
                        series = it.series,
                        seriesIndex = it.seriesIndex,
                        tags = it.tags
                    )
                }
                "PDF" -> PdfParser.parse(context, fileUri.toString(), dest.name, dest.length(), dest.lastModified())
                "CBR" -> CbrParser.parse(context, fileUri, dest.name, dest.length(), dest.lastModified())
                else -> basicMeta(dest.name)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            basicMeta(dest.name)
        }

        val cover = meta.coverBitmap?.let { LibraryScanner.saveWebpThumbnail(context, fileUri.toString(), it) }
        val entry = BookEntity(
            uriString = fileUri.toString(),
            fileName = dest.name,
            format = format,
            fileSize = dest.length(),
            lastModified = dest.lastModified(),
            title = meta.title,
            author = meta.author,
            publishingDate = meta.publishingDate,
            publisher = meta.publisher,
            language = meta.language,
            coverPath = cover,
            lastLocatorJson = null,
            progressPercent = 0.0,
            lastOpenedAt = 0L,
            metadataExtracted = true,
            series = meta.series,
            seriesIndex = meta.seriesIndex,
            tags = meta.tags,
            receivedViaLocalSend = receivedViaLocalSend
        )
        val dao = AppDatabase.getInstance(context).bookDao()
        // Adding the file again is an explicit request to keep it.
        dao.clearRemoved(entry.uriString)
        dao.insertIgnore(entry)
        val stored = dao.getByUri(entry.uriString)
            ?: throw IllegalStateException("Could not add the file to the library.")
        if (receivedViaLocalSend && !stored.receivedViaLocalSend) {
            dao.markReceivedViaLocalSend(stored.id)
            return@withContext stored.copy(receivedViaLocalSend = true)
        }
        return@withContext stored
    }

    /** Plain text shared from another app becomes a small TXT-imported EPUB. */
    suspend fun importSharedText(context: Context, text: String): BookEntity = withContext(Dispatchers.IO) {
        val trimmed = text.trim()
        require(trimmed.isNotBlank()) { "The shared text is empty." }
        val firstLine = trimmed.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val stem = firstLine.take(40).replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "Shared text" }
        val dir = File(context.cacheDir, "shared_import").apply { mkdirs() }
        val temp = File(dir, "$stem.txt")
        temp.writeText(trimmed, Charsets.UTF_8)
        try {
            import(context, Uri.fromFile(temp))
        } finally {
            runCatching { temp.delete() }
        }
    }

    /** The shelf a converted import belongs to: TXT, HTML, FB2, DOC, DOCX, RTF or ODT. */
    private fun sourceFormatFor(extension: String): String = when (extension.lowercase(Locale.ROOT)) {
        "txt", "text" -> "TXT"
        "html", "htm", "xhtml" -> "HTML"
        else -> extension.uppercase(Locale.ROOT)
    }

    private fun basicMeta(name: String) = EpubMetadata(
        fileName = name,
        title = name.substringBeforeLast('.').ifBlank { "Untitled" },
        author = "Unknown",
        publishingDate = "Unknown",
        publisher = "Unknown",
        language = "Unknown",
        coverBitmap = null
    )

    private fun displayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment?.substringAfterLast('/')
        val fromProvider = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return fromProvider?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    /** Reopening the same download reuses its copy instead of duplicating storage. */
    private fun destinationFile(context: Context, dir: File, uri: Uri, name: String): File {
        val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "imported" }
        val existing = File(dir, safe)
        val providerSize = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            } ?: 0L
        }.getOrDefault(0L)
        if (existing.isFile && providerSize > 0 && existing.length() == providerSize) return existing

        var candidate = existing
        val base = safe.substringBeforeLast('.')
        val extension = safe.substringAfterLast('.', "")
        var index = 2
        while (candidate.exists()) {
            candidate = File(dir, if (extension.isEmpty()) "${base}_$index" else "${base}_$index.$extension")
            index++
        }
        return candidate
    }
}
