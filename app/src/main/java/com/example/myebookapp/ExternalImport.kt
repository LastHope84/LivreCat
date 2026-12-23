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
     * Imports one chosen file. A ZIP that holds EPUBs becomes a small library
     * shelf named after the archive: every EPUB is extracted and added as an
     * ordinary book, and a convenience copy is saved under
     * Downloads/MyEbookApp/<archive name>/ keeping any nested folders.
     */
    suspend fun importBatch(context: Context, uri: Uri): ImportBatch = withContext(Dispatchers.IO) {
        val name = displayName(context, uri)
        val extension = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (extension != "zip") return@withContext ImportBatch(listOf(import(context, uri)))
        val entryNames = zipEntryNames(context, uri)
        val epubs = BookBundle.epubEntries(entryNames)
        if (epubs.isEmpty()) return@withContext ImportBatch(listOf(import(context, uri)))
        importBookBundle(context, uri, name.orEmpty(), epubs.toSet())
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
        epubNames: Set<String>
    ): ImportBatch {
        val shelfName = BookBundle.shelfName(archiveName)
        val archiveFolder = BookBundle.folderName(archiveName)
        val archiveDir = File(File(context.filesDir, "imports").apply { mkdirs() }, "archives").apply { mkdirs() }
            .let { File(it, archiveFolder).apply { mkdirs() } }
        val canonicalRoot = archiveDir.canonicalPath + File.separator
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
                            val normalized = entry.name.replace('\\', '/').trimStart('/')
                            if (normalized in epubNames) {
                                val parts = BookBundle.safeRelativeParts(normalized)
                                if (parts.isNotEmpty()) {
                                    val target = File(archiveDir, parts.joinToString(File.separator))
                                    if (target.canonicalPath.startsWith(canonicalRoot)) {
                                        target.parentFile?.mkdirs()
                                        var size = 0L
                                        target.outputStream().buffered().use { out ->
                                            val buffer = ByteArray(32 * 1024)
                                            while (true) {
                                                val read = zip.read(buffer)
                                                if (read <= 0) break
                                                size += read
                                                totalBytes += read
                                                if (size > 128L * 1024 * 1024 || totalBytes > 512L * 1024 * 1024) {
                                                    throw IllegalStateException("This ZIP archive is too large to extract.")
                                                }
                                                out.write(buffer, 0, read)
                                            }
                                        }
                                        if (size > 0) extracted += target to parts else target.delete()
                                    }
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
        if (extracted.isEmpty()) throw IllegalStateException("No EPUB files could be read from this ZIP archive.")

        val dao = AppDatabase.getInstance(context).bookDao()
        val books = ArrayList<BookEntity>()
        for ((file, parts) in extracted) {
            val fileUri = Uri.fromFile(file)
            val meta = try {
                EpubParser.parseEpub(context, fileUri, file.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                basicMeta(file.name)
            }
            val cover = meta.coverBitmap?.let { LibraryScanner.saveWebpThumbnail(context, fileUri.toString(), it) }
            val entry = BookEntity(
                uriString = fileUri.toString(),
                fileName = file.name,
                format = "EPUB",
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
                tags = meta.tags
            )
            dao.clearRemoved(entry.uriString)
            dao.insertIgnore(entry)
            books += dao.getByUri(entry.uriString) ?: entry
            runCatching { ImportCopies.save(context, file, BookBundle.downloadsFolder(archiveFolder, parts)) }
        }
        var shelf = dao.getAllCustomShelvesOnce().firstOrNull { it.name.equals(shelfName, ignoreCase = true) }
        if (shelf == null) {
            val newId = dao.createCustomShelf(CustomShelf(name = shelfName))
            shelf = if (newId != -1L) CustomShelf(id = newId, name = shelfName)
            else dao.getAllCustomShelvesOnce().firstOrNull { it.name.equals(shelfName, ignoreCase = true) }
        }
        shelf?.let { dao.addBooksToCustomShelf(it.id, books.map { book -> book.id }) }
        return ImportBatch(books, shelfName)
    }

    suspend fun import(context: Context, uri: Uri): BookEntity = withContext(Dispatchers.IO) {
        val name = displayName(context, uri)
            ?: throw IllegalStateException("This file has no name. Save it to a folder and add the folder instead.")
        val extension = name.substringAfterLast('.', "").lowercase()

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
                tags = meta.tags
            )
            val dao = AppDatabase.getInstance(context).bookDao()
            dao.clearRemoved(entry.uriString)
            dao.insertIgnore(entry)
            return@withContext dao.getByUri(entry.uriString)
                ?: throw IllegalStateException("Could not add the converted book to the library.")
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
            tags = meta.tags
        )
        val dao = AppDatabase.getInstance(context).bookDao()
        // Adding the file again is an explicit request to keep it.
        dao.clearRemoved(entry.uriString)
        dao.insertIgnore(entry)
        dao.getByUri(entry.uriString)
            ?: throw IllegalStateException("Could not add the file to the library.")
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
