package com.example.myebookapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import java.io.BufferedOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object FileOpener {

    fun formatReadablePath(uriString: String): String {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file") {
            val path = uri.path ?: return uriString
            val idx = listOf("/created_epubs/", "/converted_epubs/").map { path.indexOf(it) }.filter { it >= 0 }.minOrNull()
            return if (idx != null) "App Storage" + path.substring(idx) else path
        }
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        if (!docId.isNullOrBlank()) {
            return when {
                docId.startsWith("primary:") -> "Internal Storage/" + docId.removePrefix("primary:")
                docId.contains(":") -> "Storage (${docId.substringBefore(":")})/${docId.substringAfter(":")}"
                else -> docId
            }
        }
        return Uri.decode(uriString)
    }

    fun openContainingFolder(context: Context, uriString: String): String? {
        val uri = Uri.parse(uriString)
        val readable = formatReadablePath(uriString)

        if (uri.scheme == "content") {
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            val parentDocId = docId?.let { id ->
                when {
                    id.contains("/") -> id.substringBeforeLast("/")
                    id.contains(":") -> id.substringBefore(":") + ":"
                    else -> null
                }
            }
            val authority = uri.authority ?: "com.android.externalstorage.documents"
            val targetUris = buildList {
                if (!parentDocId.isNullOrBlank()) {
                    runCatching { add(DocumentsContract.buildDocumentUriUsingTree(uri, parentDocId)) }
                    runCatching { add(DocumentsContract.buildDocumentUri(authority, parentDocId)) }
                }
                add(uri)
            }
            for (target in targetUris) {
                for (mime in listOf(DocumentsContract.Document.MIME_TYPE_DIR, "resource/folder")) {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(target, mime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (runCatching { context.startActivity(intent) }.isSuccess) return null
                }
            }
        }

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Book Path", readable))
        return if (uri.scheme == "file") {
            "Book is in private App Storage — path copied to clipboard."
        } else {
            "No file manager accepted this folder link — path copied to clipboard."
        }
    }

    suspend fun prepareShareIntent(context: Context, books: List<BookEntity>): Intent {
        return buildAttachmentChooser(context, books, kindleEmail = null)
    }

    suspend fun prepareKindleEmailIntent(context: Context, books: List<BookEntity>, kindleEmail: String): Intent {
        require(kindleEmail.isNotBlank()) { "Set your @kindle.com address in Settings first." }
        return buildAttachmentChooser(context, books, kindleEmail = kindleEmail.trim())
    }

    /**
     * Packs every book on a shelf into one ZIP archive named after the shelf,
     * keeping edited EPUBs and annotated PDFs as corrected copies and leaving
     * the library originals untouched.
     */
    suspend fun prepareShelfZipShareIntent(context: Context, shelfName: String, books: List<BookEntity>): Intent {
        require(books.isNotEmpty()) { "No books selected." }
        val authority = "${context.packageName}.fileprovider"
        val sharedDir = File(context.cacheDir, "shared_books").apply {
            mkdirs()
            listFiles()?.forEach { it.deleteRecursively() }
        }
        val sourcesDir = File(sharedDir, "_sources").apply { mkdirs() }
        val zipFile = File(sharedDir, BookBundle.zipName(shelfName))
        val dao = AppDatabase.getInstance(context).bookDao()
        val usedNames = mutableSetOf<String>()
        try {
            ZipOutputStream(BufferedOutputStream(zipFile.outputStream())).use { zip ->
                for (book in books) {
                    val source = prepareZipSource(context, book, sourcesDir, dao)
                    val entryName = BookBundle.uniqueZipEntryName(
                        BookBundle.zipEntryName(book.fileName, book.title, book.format),
                        usedNames
                    )
                    zip.putNextEntry(ZipEntry(entryName))
                    source.inputStream().buffered().use { input -> input.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            zipFile.delete()
            throw e
        } finally {
            sourcesDir.deleteRecursively()
        }
        check(zipFile.isFile && zipFile.length() > 0) { "Could not create the shelf archive." }
        val uri = FileProvider.getUriForFile(context, authority, zipFile)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "$shelfName (${books.size} book${if (books.size == 1) "" else "s"})")
            clipData = ClipData.newUri(context.contentResolver, "Shelf archive", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share $shelfName")
    }

    private suspend fun prepareZipSource(context: Context, book: BookEntity, dir: File, dao: BookDao): File {
        val extension = book.fileName.substringAfterLast('.', "").takeIf { it.isNotBlank() }
            ?: book.format.lowercase()
        val stem = book.fileName.substringBeforeLast('.', book.fileName)
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim().ifBlank { "book" }.take(80)

        if (book.format == "EPUB" && book.metadataEdited) {
            val dest = uniqueLocalFile(dir, stem, "epub")
            if (runCatching { EpubExporter.export(context, book, dest) }.getOrDefault(false) && dest.isFile) {
                return dest
            }
            dest.delete()
        }

        if (book.format == "PDF") {
            val annotations = dao.getPdfAnnotationsForBookOnce(book.id)
                .mapNotNull { PdfAnnotationCodec.decode(it) }
            if (annotations.isNotEmpty()) {
                val dest = uniqueLocalFile(dir, stem, "pdf")
                val source = runCatching {
                    PdfTextSource.textFile(context, book.uriString, book.fileSize, book.lastModified)
                }.getOrNull()
                if (source != null && PdfAnnotationExport.export(context, source, annotations, dest) && dest.isFile) {
                    return dest
                }
                dest.delete()
            }
        }

        val srcUri = Uri.parse(book.uriString)
        if (srcUri.scheme == "file" && srcUri.path != null) {
            val direct = File(srcUri.path!!)
            if (direct.isFile) return direct
        }
        val dest = uniqueLocalFile(dir, stem, extension)
        val input = if (srcUri.scheme == "file" && srcUri.path != null) {
            File(srcUri.path!!).inputStream()
        } else {
            context.contentResolver.openInputStream(srcUri)
        } ?: error("Could not read ${book.fileName}")
        input.use { ins ->
            dest.outputStream().buffered().use { out -> ins.copyTo(out) }
        }
        return dest
    }

    private fun uniqueLocalFile(dir: File, stem: String, extension: String): File {
        var file = File(dir, if (extension.isBlank()) stem else "$stem.$extension")
        var index = 2
        while (file.exists()) {
            file = File(dir, if (extension.isBlank()) "${stem}_$index" else "${stem}_$index.$extension")
            index++
        }
        return file
    }

    /**
     * Copies the book (or exports its in-app edits and PDF annotations) to a
     * readable cache file for a LocalSend transfer, with a name the receiver
     * can recognise.
     */
    suspend fun prepareLocalSendFile(context: Context, book: BookEntity): File {
        val dir = File(context.cacheDir, "localsend_outgoing").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        val ext = book.fileName.substringAfterLast('.', "").takeIf { it.isNotBlank() }
            ?: book.format.lowercase()
        var name = book.fileName.ifBlank { "book.$ext" }
        if (!name.contains('.')) name = "$name.$ext"
        name = LocalSendProtocol.sanitizeFileName(name)
        val dest = File(dir, name)
        val exported = if (book.format == "EPUB" && book.metadataEdited) {
            val epubName = if (name.lowercase().endsWith(".epub")) name else name.substringBeforeLast('.') + ".epub"
            val epubDest = File(dir, epubName)
            runCatching { EpubExporter.export(context, book, epubDest) }.getOrDefault(false) && epubDest.isFile
        } else false
        if (exported) {
            return File(dir, if (name.lowercase().endsWith(".epub")) name else name.substringBeforeLast('.') + ".epub")
        }
        // A PDF with annotations sends an annotated copy; the library file
        // itself stays exactly as it was.
        if (book.format == "PDF") {
            val annotations = AppDatabase.getInstance(context).bookDao()
                .getPdfAnnotationsForBookOnce(book.id)
                .mapNotNull { PdfAnnotationCodec.decode(it) }
            if (annotations.isNotEmpty()) {
                val pdfDest = if (name.lowercase().endsWith(".pdf")) dest else File(dir, name.substringBeforeLast('.') + ".pdf")
                val source = runCatching {
                    PdfTextSource.textFile(context, book.uriString, book.fileSize, book.lastModified)
                }.getOrNull()
                if (source != null &&
                    PdfAnnotationExport.export(context, source, annotations, pdfDest) &&
                    pdfDest.isFile
                ) {
                    if (pdfDest != dest) dest.delete()
                    return pdfDest
                }
                pdfDest.delete()
            }
        }
        val srcUri = Uri.parse(book.uriString)
        val input = if (srcUri.scheme == "file" && srcUri.path != null) {
            File(srcUri.path!!).inputStream()
        } else {
            context.contentResolver.openInputStream(srcUri)
        } ?: error("Could not read ${book.fileName}")
        input.use { ins ->
            dest.outputStream().buffered().use { out -> ins.copyTo(out) }
        }
        return dest
    }

    private suspend fun buildAttachmentChooser(
        context: Context,
        books: List<BookEntity>,
        kindleEmail: String?
    ): Intent {
        require(books.isNotEmpty()) { "No books selected." }

        val authority = "${context.packageName}.fileprovider"
        val sharedDir = File(context.cacheDir, "shared_books").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }

        val uris = ArrayList<Uri>(books.size)
        val usedNames = mutableSetOf<String>()
        val dao = AppDatabase.getInstance(context).bookDao()

        for (book in books) {
            val srcUri = Uri.parse(book.uriString)
            val directUri = if (srcUri.scheme == "file" && srcUri.path != null) {
                val f = File(srcUri.path!!)
                if (f.exists()) runCatching { FileProvider.getUriForFile(context, authority, f) }.getOrNull()
                else null
            } else null

            // Books edited in the app are shared with their corrections baked in.
            val exported = if (book.format == "EPUB" && book.metadataEdited) {
                val authorPart = book.author.takeIf { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                val stem = if (authorPart != null) "${book.title} - $authorPart" else book.title
                val base = stem.ifBlank { book.fileName.substringBeforeLast('.') }
                    .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    .ifBlank { "book" }
                var finalName = "$base.epub"
                var idx = 2
                while (!usedNames.add(finalName.lowercase())) {
                    finalName = "${base}_$idx.epub"
                    idx++
                }
                val dest = File(sharedDir, finalName)
                if (EpubExporter.export(context, book, dest)) {
                    runCatching { FileProvider.getUriForFile(context, authority, dest) }.getOrNull()
                } else null
            } else null

            // A PDF with annotations shares an annotated copy; the library file
            // itself stays exactly as it was.
            val annotatedPdf = if (book.format == "PDF") {
                val annotations = dao.getPdfAnnotationsForBookOnce(book.id).mapNotNull { PdfAnnotationCodec.decode(it) }
                if (annotations.isEmpty()) null else {
                    val cleanName = book.fileName
                        .substringBeforeLast('.')
                        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        .ifBlank { "book" }
                    var finalName = "$cleanName.pdf"
                    var idx = 2
                    while (!usedNames.add(finalName.lowercase())) {
                        finalName = "${cleanName}_$idx.pdf"
                        idx++
                    }
                    val dest = File(sharedDir, finalName)
                    val source = runCatching {
                        PdfTextSource.textFile(context, book.uriString, book.fileSize, book.lastModified)
                    }.getOrNull()
                    if (source != null && PdfAnnotationExport.export(context, source, annotations, dest)) {
                        runCatching { FileProvider.getUriForFile(context, authority, dest) }.getOrNull()
                    } else {
                        usedNames.remove(finalName.lowercase())
                        null
                    }
                }
            } else null

            val shareUri = annotatedPdf ?: exported ?: directUri ?: run {
                val cleanName = book.fileName
                    .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    .ifBlank { "book.${book.format.lowercase()}" }

                var finalName = cleanName
                var idx = 2
                while (!usedNames.add(finalName.lowercase())) {
                    val base = cleanName.substringBeforeLast('.')
                    val ext = cleanName.substringAfterLast('.', "")
                    finalName = if (ext.isNotEmpty()) "${base}_$idx.$ext" else "${base}_$idx"
                    idx++
                }

                val dest = File(sharedDir, finalName)
                val input = if (srcUri.scheme == "file" && srcUri.path != null) {
                    File(srcUri.path!!).inputStream()
                } else {
                    context.contentResolver.openInputStream(srcUri)
                } ?: error("Could not read ${book.fileName}")

                input.use { ins ->
                    dest.outputStream().buffered().use { out -> ins.copyTo(out) }
                }
                FileProvider.getUriForFile(context, authority, dest)
            }
            uris.add(shareUri)
        }

        val allEpub = books.all { it.format == "EPUB" }
        val mimeType = if (kindleEmail != null) "message/rfc822" else if (allEpub) "application/epub+zip" else "*/*"

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uris.first())
                putExtra(Intent.EXTRA_SUBJECT, books.first().title)
                if (kindleEmail != null) putExtra(Intent.EXTRA_EMAIL, arrayOf(kindleEmail))
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_SUBJECT, "${uris.size} ebooks")
                if (kindleEmail != null) putExtra(Intent.EXTRA_EMAIL, arrayOf(kindleEmail))
            }
        }

        val clipData = ClipData.newUri(context.contentResolver, "Ebook", uris.first())
        for (i in 1 until uris.size) clipData.addItem(ClipData.Item(uris[i]))
        intent.clipData = clipData
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val chooserTitle = when {
            kindleEmail != null -> "Send to Kindle ($kindleEmail)"
            uris.size == 1 -> "Share ${books.first().title}"
            else -> "Share ${uris.size} ebooks"
        }
        return Intent.createChooser(intent, chooserTitle)
    }
}
