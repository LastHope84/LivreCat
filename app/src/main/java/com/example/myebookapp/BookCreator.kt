package com.example.myebookapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/**
 * Building a brand-new EPUB from text typed in the app. The editor works in
 * plain text with a small, familiar formatting subset (blank-line paragraphs,
 * **bold**, *italic*, # headings, > quotes and -/1. lists); the pure functions
 * here keep that conversion testable without Android.
 */
object BookCreator {
    const val SOURCE_FORMAT = "CREATED"
    const val DOWNLOADS_FOLDER = "Created"

    data class DraftChapter(val title: String, val body: String)

    data class DraftBook(
        val title: String,
        val author: String,
        val language: String,
        val chapters: List<DraftChapter>,
        val coverBytes: ByteArray? = null,
        val coverMediaType: String? = null,
        val coverExtension: String? = null,
        val stylesheet: String? = null
    )

    data class CoverData(
        val bytes: ByteArray,
        val mediaType: String,
        val extension: String
    )

    val DEFAULT_CSS = """
body { line-height: 1.5; margin: 0 5%; }
h1 { text-align: center; margin: 1.2em 0 0.8em; font-size: 1.5em; }
h2 { margin: 1.1em 0 0.5em; font-size: 1.25em; }
h3 { margin: 1em 0 0.4em; font-size: 1.1em; }
h4 { margin: 0.9em 0 0.3em; font-size: 1.05em; }
p { margin: 0 0 0.8em; text-align: justify; }
blockquote { margin: 0.8em 1.5em; font-style: italic; }
ul, ol { margin: 0.6em 0 0.8em 1.4em; }
li { margin-bottom: 0.2em; }
code { font-family: monospace; }
hr { border: 0; border-top: 1px solid #999; margin: 1em 0; }
""".trimIndent()

    fun defaultLanguage(): String = Locale.getDefault().language.takeIf { it.matches(Regex("[a-z]{2,8}")) } ?: "en"

    /** Null when the draft is ready to build; otherwise a message for the editor. */
    fun validate(draft: DraftBook): String? {
        if (draft.title.trim().isEmpty()) return "Give the book a title."
        val usable = draft.chapters.filter { it.body.isNotBlank() }
        if (draft.chapters.isEmpty()) return "Add at least one chapter."
        if (usable.isEmpty()) return "Write some text in at least one chapter."
        val css = draft.stylesheet?.takeIf { it.isNotBlank() }
        if (css != null) {
            EpubStyles.problem(css)?.let { return it }
        }
        return null
    }

    fun buildEpub(draft: DraftBook): ByteArray {
        val problem = validate(draft)
        require(problem == null) { problem ?: "This book cannot be built." }
        val language = draft.language.trim().lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z]{2,8}(-[a-z0-9]{1,8})*")) } ?: "en"
        val chapters = draft.chapters.mapIndexedNotNull { index, chapter ->
            if (chapter.body.isBlank()) null
            else TextChapter(
                title = chapter.title.trim().ifBlank { "Chapter ${index + 1}" },
                bodyHtml = markdownToHtml(chapter.body)
            )
        }
        val book = TextBook(
            title = draft.title.trim(),
            author = draft.author.trim().ifBlank { "Unknown" },
            language = language,
            chapters = chapters,
            coverBytes = draft.coverBytes,
            coverMediaType = draft.coverMediaType,
            coverExtension = draft.coverExtension,
            stylesheet = draft.stylesheet?.takeIf { it.isNotBlank() }
                ?.let { if (EpubStyles.problem(it) == null) it else DEFAULT_CSS }
                ?: DEFAULT_CSS
        )
        return TextEpubConverter.buildEpub(book)
    }

    /** A tiny, safe Markdown-like conversion to the HTML body of one chapter. */
    fun markdownToHtml(text: String): String {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').trim().lines()
        val out = StringBuilder()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) { i++; continue }
            val heading = Regex("^(#{1,3})\\s+(.+)$").find(line)
            if (heading != null) {
                val level = 1 + heading.groupValues[1].length
                out.append("<h").append(level).append(">")
                    .append(inline(heading.groupValues[2].trim()))
                    .append("</h").append(level).append(">\n")
                i++
                continue
            }
            if (line.matches(Regex("^\\s*(-{3,}|\\*{3,})\\s*$"))) {
                out.append("<hr/>\n")
                i++
                continue
            }
            if (line.matches(Regex("^\\s*>.*"))) {
                val body = ArrayList<String>()
                while (i < lines.size && lines[i].matches(Regex("^\\s*>.*"))) {
                    body += lines[i].trimStart().removePrefix(">").trimStart()
                    i++
                }
                out.append("<blockquote><p>")
                    .append(inline(body.filter { it.isNotBlank() }.joinToString(" ")))
                    .append("</p></blockquote>\n")
                continue
            }
            if (line.matches(Regex("^\\s*[-*]\\s+.*"))) {
                out.append("<ul>\n")
                while (i < lines.size && lines[i].matches(Regex("^\\s*[-*]\\s+.*"))) {
                    val item = lines[i].replaceFirst(Regex("^\\s*[-*]\\s+"), "")
                    out.append("<li>").append(inline(item)).append("</li>\n")
                    i++
                }
                out.append("</ul>\n")
                continue
            }
            if (line.matches(Regex("^\\s*\\d+[.)]\\s+.*"))) {
                out.append("<ol>\n")
                while (i < lines.size && lines[i].matches(Regex("^\\s*\\d+[.)]\\s+.*"))) {
                    val item = lines[i].replaceFirst(Regex("^\\s*\\d+[.)]\\s+"), "")
                    out.append("<li>").append(inline(item)).append("</li>\n")
                    i++
                }
                out.append("</ol>\n")
                continue
            }
            val paragraph = ArrayList<String>()
            while (i < lines.size && !isBlockStart(lines[i])) {
                paragraph += lines[i].trim()
                i++
            }
            if (paragraph.isNotEmpty()) {
                out.append("<p>").append(inline(paragraph.joinToString(" "))).append("</p>\n")
            } else {
                // A line only looked like a block starter; keep it as text.
                out.append("<p>").append(inline(line.trim())).append("</p>\n")
                i++
            }
        }
        return out.toString().trim().ifBlank { "<p></p>" }
    }

    private fun isBlockStart(line: String): Boolean =
        line.isBlank() ||
            Regex("^#{1,3}\\s+.+$").matches(line) ||
            Regex("^\\s*>.*").matches(line) ||
            Regex("^\\s*[-*]\\s+.*").matches(line) ||
            Regex("^\\s*\\d+[.)]\\s+.*").matches(line) ||
            Regex("^\\s*(-{3,}|\\*{3,})\\s*$").matches(line)

    private fun inline(raw: String): String {
        var s = raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        // Links: keep only http/https/mailto, turning everything else back to text.
        s = Regex("\\[([^\\]]+)\\]\\(([^)]+)\\)").replace(s) { m ->
            val label = m.groupValues[1]
            val url = m.groupValues[2].trim()
            if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("mailto:")) {
                "<a href=\"${url.replace("\"", "&quot;")}\">$label</a>"
            } else label
        }
        s = Regex("\\*\\*([^*]+)\\*\\*").replace(s) { "<strong>${it.groupValues[1]}</strong>" }
        s = Regex("\\*([^*]+)\\*").replace(s) { "<em>${it.groupValues[1]}</em>" }
        s = Regex("_([^_]+)_").replace(s) { "<em>${it.groupValues[1]}</em>" }
        s = Regex("`([^`]+)`").replace(s) { "<code>${it.groupValues[1]}</code>" }
        return s
    }

    private fun safeStem(title: String): String = title.trim()
        .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_")
        .trim('.', ' ').take(80).ifBlank { "new book" }

    /** Reading a cover image from a picker URI, keeping it reasonably sized. */
    fun loadCover(context: Context, uri: Uri): CoverData? {
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(32 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(chunk)
                    if (read <= 0) break
                    total += read
                    if (total > 12 * 1024 * 1024) return@use null
                    buffer.write(chunk, 0, read)
                }
                buffer.toByteArray()
            }
        }.getOrNull() ?: return null
        if (raw.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val mime = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT)
        val ext = when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "jpg"
        }
        // Large covers are scaled down to 1600 px on the long edge and re-encoded.
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        if (longEdge <= 1600 && raw.size <= 3 * 1024 * 1024 && ext != "gif") {
            return CoverData(raw, if (mime == null) "image/jpeg" else mime, ext)
        }
        var sample = 1
        while (longEdge / sample > 3200) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null
        val scale = minOf(1f, 1600f / maxOf(decoded.width, decoded.height))
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(
            decoded, (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1), true
        ) else decoded
        val out = ByteArrayOutputStream()
        val usePng = ext == "png" && scaled.hasAlpha()
        val ok = scaled.compress(if (usePng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, out)
        if (!ok) return CoverData(raw, if (mime == null) "image/jpeg" else mime, ext)
        return CoverData(out.toByteArray(), if (usePng) "image/png" else "image/jpeg", if (usePng) "png" else "jpg")
    }

    /** Builds the EPUB, stores it under app storage, saves a Downloads copy and adds it to the library. */
    suspend fun saveToLibrary(context: Context, draft: DraftBook): BookEntity {
        val bytes = buildEpub(draft)
        val dir = File(context.filesDir, "created_epubs").apply { mkdirs() }
        val stem = safeStem(draft.title)
        var file = File(dir, "$stem.epub")
        var suffix = 2
        while (file.exists()) {
            file = File(dir, "${stem}_$suffix.epub")
            suffix++
        }
        file.outputStream().buffered().use { it.write(bytes) }
        runCatching { ImportCopies.save(context, file, listOf(DOWNLOADS_FOLDER)) }
        val uri = Uri.fromFile(file)
        val cover = draft.coverBytes?.let { raw ->
            runCatching { BitmapFactory.decodeByteArray(raw, 0, raw.size) }.getOrNull()
        }?.let { bitmap ->
            LibraryScanner.saveWebpThumbnail(context, "${uri}|created|${System.nanoTime()}", bitmap)
        }
        val language = draft.language.trim().lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z]{2,8}(-[a-z0-9]{1,8})*")) } ?: "en"
        val entry = BookEntity(
            uriString = uri.toString(),
            fileName = file.name,
            format = "EPUB",
            fileSize = file.length(),
            lastModified = file.lastModified(),
            title = draft.title.trim(),
            author = draft.author.trim().ifBlank { "Unknown" },
            publishingDate = "",
            publisher = "",
            language = language,
            coverPath = cover,
            lastLocatorJson = null,
            progressPercent = 0.0,
            lastOpenedAt = 0L,
            metadataExtracted = true,
            sourceFormat = SOURCE_FORMAT
        )
        val dao = AppDatabase.getInstance(context).bookDao()
        dao.clearRemoved(entry.uriString)
        dao.insertIgnore(entry)
        return dao.getByUri(entry.uriString) ?: entry
    }
}
