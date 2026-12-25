package com.example.myebookapp

import android.content.Context
import android.net.Uri
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Entities
import org.jsoup.safety.Safelist
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Turning plain text, HTML and FictionBook (FB2) files into ordinary EPUBs
 * when they are imported. The archive builder and the three format readers are
 * plain Kotlin so they can be tested without Android; the context method only
 * reads the chosen file and stores the resulting EPUB in app storage.
 */
internal data class TextChapter(val title: String, val bodyHtml: String)
internal data class TextBook(
    val title: String,
    val author: String,
    val language: String,
    val chapters: List<TextChapter>,
    val coverBytes: ByteArray? = null,
    val coverMediaType: String? = null,
    val coverExtension: String? = null,
    val resources: List<TextResource> = emptyList(),
    val stylesheet: String? = null
)

/** An extra file (usually an image) placed under OEBPS/ and referenced from a chapter. */
internal data class TextResource(val href: String, val mediaType: String, val bytes: ByteArray)

object TextEpubConverter {
    private val EXTENSIONS = setOf("txt", "text", "html", "htm", "xhtml", "fb2",
        "docx", "doc", "rtf", "odt")
    private val CONTROL_CHARS = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")
    private val HEADING = Regex("(?im)^[ \\t]{0,3}(?:chapter|capitolo|parte|part|libro|book)\\b[^\\n]{0,70}$")

    fun supports(extension: String): Boolean = extension.lowercase(Locale.ROOT) in EXTENSIONS

    /** Reads [sourceUri], converts it and writes a new EPUB under app storage/imports. */
    fun convert(context: Context, sourceUri: Uri, sourceFileName: String): File {
        val extension = sourceFileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        require(supports(extension)) { "This file type cannot be converted to EPUB." }
        val input = if (sourceUri.scheme == "file") {
            File(sourceUri.path ?: error("Missing file path.")).inputStream()
        } else {
            context.contentResolver.openInputStream(sourceUri) ?: error("Could not read the selected file.")
        }
        val bytes = input.use { it.readBytes() }
        require(bytes.isNotEmpty()) { "The file is empty." }
        require(bytes.size <= 64 * 1024 * 1024) { "This file is too large to convert (over 64 MB)." }
        val epub = convertBytes(extension, bytes, sourceFileName)
        val dir = File(context.filesDir, "imports").apply { mkdirs() }
        val base = sourceFileName.substringBeforeLast('.')
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim().ifBlank { "converted" }.take(80)
        var out = File(dir, "$base.epub")
        var suffix = 2
        while (out.exists()) {
            out = File(dir, "${base}_$suffix.epub")
            suffix++
        }
        out.outputStream().buffered().use { it.write(epub) }
        return out
    }

    internal fun convertBytes(extension: String, bytes: ByteArray, fileName: String): ByteArray =
        when (extension.lowercase(Locale.ROOT)) {
            "txt", "text" -> convertTxt(bytes, fileName)
            "html", "htm", "xhtml" -> convertHtml(bytes, fileName)
            "fb2" -> convertFb2(bytes, fileName)
            "docx", "doc", "rtf", "odt" -> DocumentEpubConverter.convert(extension, bytes, fileName)
            else -> throw IllegalArgumentException("This file type cannot be converted to EPUB.")
        }

    // ---------- TXT ----------

    internal fun convertTxt(bytes: ByteArray, fileName: String): ByteArray {
        val text = decodeText(bytes).replace("\u0000", "")
        val fallback = fileName.substringBeforeLast('.').trim().ifBlank { "Untitled" }
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val raw = ArrayList<Pair<String, String>>()
        val headings = HEADING.findAll(normalized).toList()
        if (headings.size >= 2) {
            val opening = normalized.substring(0, headings.first().range.first).trim()
            if (opening.isNotEmpty()) raw += "Opening" to opening
            headings.forEachIndexed { index, match ->
                val bodyStart = match.range.last + 1
                val bodyEnd = if (index + 1 < headings.size) headings[index + 1].range.first else normalized.length
                val body = normalized.substring(bodyStart, bodyEnd).trim()
                val title = match.value.trim().replace(Regex("\\s+"), " ").take(100)
                if (body.isNotEmpty()) raw += title to body
            }
        } else if ('\u000c' in normalized) {
            normalized.split('\u000c').map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { index, body ->
                raw += "Part ${index + 1}" to body
            }
        } else {
            val trimmed = normalized.trim()
            val paragraphs = trimmed.split(Regex("\\n\\s*\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
            val chunks = chunkParagraphs(paragraphs, 24000)
            if (chunks.size <= 1) raw += fallback to trimmed
            else chunks.forEachIndexed { index, body -> raw += "$fallback — Part ${index + 1}" to body }
        }
        if (raw.isEmpty()) throw IllegalStateException("No readable text was found in this file.")
        val chapters = raw.map { (title, body) -> TextChapter(title, paragraphsToHtml(body)) }
            .filter { it.bodyHtml.isNotBlank() }
        if (chapters.isEmpty()) throw IllegalStateException("No readable text was found in this file.")
        return buildEpub(TextBook(fallback, "Unknown", "en", chapters))
    }

    private fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        val strict = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return runCatching { strict.decode(ByteBuffer.wrap(bytes)).toString() }
            .getOrElse { String(bytes, Charset.forName("windows-1252")) }
    }

    private fun chunkParagraphs(paragraphs: List<String>, limit: Int): List<String> {
        val chunks = ArrayList<String>()
        val current = StringBuilder()
        for (paragraph in paragraphs) {
            if (current.isNotEmpty() && current.length + paragraph.length + 2 > limit) {
                chunks += current.toString()
                current.setLength(0)
            }
            if (current.isNotEmpty()) current.append("\n\n")
            current.append(paragraph)
        }
        if (current.isNotEmpty()) chunks += current.toString()
        return chunks
    }

    private fun paragraphsToHtml(text: String): String {
        val paragraphs = text.replace("\r\n", "\n").replace('\r', '\n')
            .split(Regex("\\n\\s*\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        return paragraphs.joinToString("\n") { paragraph ->
            val lines = paragraph.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size <= 1) {
                "<p>" + xmlEscape(cleanXml(lines.firstOrNull().orEmpty())) + "</p>"
            } else {
                // One block per line instead of <br/>: WebView selection gets
                // unreliable across line-break elements, which made selecting
                // text in a converted TXT jump and flash.
                lines.mapIndexed { index, line ->
                    val cls = if (index == lines.lastIndex) " class=\"line end\"" else " class=\"line\""
                    "<p$cls>" + xmlEscape(cleanXml(line)) + "</p>"
                }.joinToString("\n")
            }
        }
    }

    // ---------- HTML ----------

    internal fun convertHtml(bytes: ByteArray, fileName: String): ByteArray {
        val document = Jsoup.parse(ByteArrayInputStream(bytes), null, "")
        val fallback = fileName.substringBeforeLast('.').trim().ifBlank { "Untitled" }
        val title = document.title().trim().ifBlank { fallback }
        val author = document.select("meta[name=author]").attr("content").trim().ifBlank { "Unknown" }
        val rawLang = document.select("html").attr("lang").trim().lowercase(Locale.ROOT).substringBefore('-')
        val language = rawLang.takeIf { it.matches(Regex("[a-z]{2,8}")) } ?: "en"
        document.select("script, style, iframe, object, embed, noscript, template").remove()
        val bodyHtml = document.body()?.html().orEmpty()
        val outputSettings = Document.OutputSettings()
            .syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml)
            .charset(Charsets.UTF_8)
            .prettyPrint(false)
        val safelist = Safelist.relaxed().removeTags("img").addTags("hr")
            .addProtocols("a", "href", "http", "https", "mailto")
            .preserveRelativeLinks(false)
        val safe = fixEntities(Jsoup.clean(bodyHtml, "", safelist, outputSettings))
        val cleaned = Jsoup.parseBodyFragment(safe)
        cleaned.outputSettings().syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml).prettyPrint(false)
        val elements = cleaned.body().children().toList()
        val headingIndexes = elements.indices.filter { elements[it].tagName().lowercase(Locale.ROOT) in setOf("h1", "h2") }
        val chapters = ArrayList<TextChapter>()
        if (headingIndexes.size >= 2) {
            if (headingIndexes.first() > 0) {
                val opening = elements.subList(0, headingIndexes.first()).joinToString("\n") { fixEntities(it.outerHtml()) }
                if (opening.isNotBlank()) chapters += TextChapter(title, opening)
            }
            headingIndexes.forEachIndexed { position, start ->
                val end = if (position + 1 < headingIndexes.size) headingIndexes[position + 1] else elements.size
                val heading = elements[start]
                val chapterTitle = heading.text().trim().take(120).ifBlank { "Chapter ${chapters.size + 1}" }
                val body = elements.subList(start + 1, end).joinToString("\n") { fixEntities(it.outerHtml()) }
                    .ifBlank { "<p>${xmlEscape(cleanXml(heading.text()))}</p>" }
                chapters += TextChapter(chapterTitle, body)
            }
        } else {
            var body = safe
            if (elements.size == 1 && elements[0].tagName().equals("h1", true)) body = ""
            if (body.isBlank()) body = "<p>No readable text was found.</p>"
            chapters += TextChapter(title, body)
        }
        if (chapters.isEmpty()) throw IllegalStateException("No readable text was found in this HTML file.")
        return buildEpub(TextBook(title, author, language, chapters))
    }

    /** jsoup's XHTML escape mode can still spell non-breaking spaces as &nbsp;, which XML does not define. */
    private fun fixEntities(html: String): String =
        html.replace("&nbsp;", "&#160;").replace("&copy;", "&#169;").replace("&reg;", "&#174;")

    // ---------- FB2 ----------

    internal fun convertFb2(bytes: ByteArray, fileName: String): ByteArray {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
        }
        val document = runCatching { factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)) }
            .getOrElse { throw IllegalStateException("This FB2 file is not valid XML.") }
        val root = document.documentElement ?: throw IllegalStateException("This FB2 file has no content.")
        val fallback = fileName.substringBeforeLast('.').trim().ifBlank { "Untitled" }
        val description = child(root, "description")
        val titleInfo = child(description, "title-info")
        val title = child(titleInfo, "book-title")?.textContent?.trim().orEmpty().ifBlank { fallback }
        val authors = childElements(titleInfo, "author").mapNotNull { author ->
            listOf("first-name", "middle-name", "last-name")
                .mapNotNull { child(author, it)?.textContent?.trim()?.takeIf { part -> part.isNotBlank() } }
                .joinToString(" ").ifBlank { null }
        }.joinToString("; ").ifBlank { "Unknown" }
        val language = child(titleInfo, "lang")?.textContent?.trim().orEmpty()
            .lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z]{2,8}(-[a-z0-9]{1,8})*")) } ?: "en"

        var coverBytes: ByteArray? = null
        var coverMedia: String? = null
        var coverExt: String? = null
        val coverHref = child(child(titleInfo, "coverpage"), "image")?.let { attrIgnoreNs(it, "href") }?.trim()
        if (!coverHref.isNullOrBlank() && coverHref.startsWith("#")) {
            val id = coverHref.removePrefix("#")
            val binary = childElements(root, "binary").firstOrNull { it.getAttribute("id") == id }
            val decoded = binary?.let { decodeBase64(it.textContent.orEmpty()) }
            if (binary != null && decoded != null && decoded.isNotEmpty()) {
                coverBytes = decoded
                coverMedia = binary.getAttribute("content-type").trim().ifBlank { "image/jpeg" }
                coverExt = extensionForMime(coverMedia)
            }
        }

        val chapters = ArrayList<TextChapter>()
        for (body in childElements(root, "body")) {
            val name = body.getAttribute("name").trim()
            val sections = childElements(body, "section")
            if (sections.isEmpty()) {
                val html = renderBlocks(body)
                if (html.isNotBlank()) {
                    val chapterTitle = when {
                        name.equals("notes", true) -> "Notes"
                        chapters.isEmpty() -> title
                        else -> "Part ${chapters.size + 1}"
                    }
                    chapters += TextChapter(chapterTitle, html)
                }
            } else {
                for (section in sections) {
                    val heading = child(section, "title")?.textContent?.trim().orEmpty()
                    val html = renderSectionContent(section)
                    if (html.isBlank()) continue
                    val chapterTitle = heading.take(120).ifBlank {
                        if (name.equals("notes", true)) "Notes" else "Chapter ${chapters.size + 1}"
                    }
                    chapters += TextChapter(chapterTitle, html)
                }
            }
        }
        if (chapters.isEmpty()) throw IllegalStateException("No readable chapters were found in this FB2 file.")
        return buildEpub(TextBook(title, authors, language, chapters, coverBytes, coverMedia, coverExt))
    }

    private fun renderBlocks(container: Node): String {
        val out = StringBuilder()
        val children = container.childNodes
        for (i in 0 until children.length) renderNode(children.item(i), out)
        return out.toString()
    }

    private fun renderSectionContent(section: Element): String {
        val heading = child(section, "title")
        val out = StringBuilder()
        val children = section.childNodes
        for (i in 0 until children.length) renderNode(children.item(i), out, skip = heading)
        return out.toString()
    }

    private fun renderNode(node: Node, out: StringBuilder, skip: Node? = null) {
        if (node === skip) return
        if (node.nodeType == Node.TEXT_NODE) {
            val text = node.textContent.orEmpty().trim()
            if (text.isNotEmpty()) out.append("<p>").append(xmlEscape(cleanXml(text))).append("</p>")
            return
        }
        if (node !is Element) return
        when (local(node).lowercase(Locale.ROOT)) {
            "title" -> out.append("<h2>").append(renderInline(node)).append("</h2>")
            "subtitle" -> out.append("<h2>").append(renderInline(node)).append("</h2>")
            "p" -> out.append("<p>").append(renderInline(node)).append("</p>")
            "v" -> out.append("<p>").append(renderInline(node)).append("</p>")
            "text-author" -> out.append("<p><em>").append(renderInline(node)).append("</em></p>")
            "empty-line" -> out.append("<p>&#160;</p>")
            "cite", "epigraph", "annotation" -> out.append("<blockquote>").append(renderBlocks(node)).append("</blockquote>")
            "poem", "stanza" -> out.append("<div>").append(renderBlocks(node)).append("</div>")
            "section" -> {
                val heading = child(node, "title")
                if (heading != null) out.append("<h2>").append(renderInline(heading)).append("</h2>")
                val kids = node.childNodes
                for (j in 0 until kids.length) renderNode(kids.item(j), out, skip = heading)
            }
            "table" -> out.append("<table>").append(renderTable(node)).append("</table>")
            "image" -> Unit
            else -> {
                val kids = node.childNodes
                for (j in 0 until kids.length) renderNode(kids.item(j), out)
            }
        }
    }

    private fun renderTable(table: Element): String {
        val out = StringBuilder()
        for (row in childElements(table, "tr")) {
            out.append("<tr>")
            for (cell in row.childNodes.let { nodes ->
                (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
                    .filter { local(it).lowercase(Locale.ROOT) in setOf("td", "th") }
            }) {
                val tag = if (local(cell).equals("th", true)) "th" else "td"
                out.append("<").append(tag).append(">").append(renderInline(cell)).append("</").append(tag).append(">")
            }
            out.append("</tr>")
        }
        return out.toString()
    }

    private fun renderInline(node: Node): String {
        val out = StringBuilder()
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType == Node.TEXT_NODE) {
                out.append(xmlEscape(cleanXml(child.textContent.orEmpty().replace(Regex("\\s+"), " "))))
            } else if (child is Element) {
                when (local(child).lowercase(Locale.ROOT)) {
                    "emphasis" -> out.append("<em>").append(renderInline(child)).append("</em>")
                    "strong" -> out.append("<strong>").append(renderInline(child)).append("</strong>")
                    "strikethrough" -> out.append("<del>").append(renderInline(child)).append("</del>")
                    "sub" -> out.append("<sub>").append(renderInline(child)).append("</sub>")
                    "sup" -> out.append("<sup>").append(renderInline(child)).append("</sup>")
                    "code" -> out.append("<code>").append(renderInline(child)).append("</code>")
                    "image" -> Unit
                    else -> out.append(renderInline(child))
                }
            }
        }
        return out.toString().trim()
    }

    private fun local(node: Node): String = node.localName ?: node.nodeName.substringAfter(':')

    private fun child(parent: Node?, name: String): Element? {
        if (parent == null) return null
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            if (local(node).equals(name, true)) return node
        }
        return null
    }

    private fun childElements(parent: Node?, name: String? = null): List<Element> {
        if (parent == null) return emptyList()
        val result = ArrayList<Element>()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            if (name == null || local(node).equals(name, true)) result += node
        }
        return result
    }

    private fun attrIgnoreNs(element: Element, name: String): String? {
        val direct = element.getAttribute(name)
        if (direct.isNotBlank()) return direct
        val attrs = element.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            if (attr.nodeName.substringAfter(':').equals(name, true)) return attr.nodeValue
        }
        return null
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private fun decodeBase64(raw: String): ByteArray? {
        val cleaned = raw.filter { !it.isWhitespace() }
        if (cleaned.isEmpty()) return null
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (ch in cleaned) {
            if (ch == '=') break
            val value = B64.indexOf(ch)
            if (value < 0) return null
            buffer = (buffer shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    private fun extensionForMime(mime: String?): String = when (mime?.lowercase(Locale.ROOT)?.trim()) {
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/svg+xml" -> "svg"
        else -> "jpg"
    }

    // ---------- EPUB package ----------

    internal fun buildEpub(book: TextBook): ByteArray {
        require(book.chapters.isNotEmpty()) { "A book needs at least one chapter." }
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            val mime = "application/epub+zip".toByteArray()
            zip.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mime.size.toLong()
                compressedSize = mime.size.toLong()
                crc = CRC32().apply { update(mime) }.value
            })
            zip.write(mime)
            zip.closeEntry()
            writeEntry(zip, "META-INF/container.xml", containerXml().toByteArray(Charsets.UTF_8))
            writeEntry(zip, "OEBPS/style.css", (book.stylesheet?.takeIf { it.isNotBlank() } ?: STYLE_CSS).toByteArray(Charsets.UTF_8))
            val title = book.title.trim().ifBlank { "Untitled" }
            val author = book.author.trim()
            val language = book.language.trim().lowercase(Locale.ROOT)
                .takeIf { it.matches(Regex("[a-z]{2,8}(-[a-z0-9]{1,8})*")) } ?: "en"
            val uid = "urn:uuid:${UUID.randomUUID()}"
            val modified = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
            val manifest = StringBuilder()
            val spine = StringBuilder()
            val navList = StringBuilder()
            val navPoints = StringBuilder()
            manifest.append("""<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
            manifest.append("""<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""")
            manifest.append("""<item id="style" href="style.css" media-type="text/css"/>""")
            val cover = book.coverBytes
            val coverName = if (cover != null) {
                val ext = book.coverExtension?.takeIf { it.isNotBlank() } ?: extensionForMime(book.coverMediaType)
                val name = "cover.$ext"
                val media = book.coverMediaType?.takeIf { it.isNotBlank() } ?: when (ext) {
                    "png" -> "image/png"
                    "gif" -> "image/gif"
                    "webp" -> "image/webp"
                    "svg" -> "image/svg+xml"
                    else -> "image/jpeg"
                }
                manifest.append("""<item id="cover" href="$name" media-type="$media" properties="cover-image"/>""")
                writeEntry(zip, "OEBPS/$name", cover)
                name
            } else null
            book.resources.forEachIndexed { index, resource ->
                val href = resource.href.trimStart('/')
                manifest.append("""<item id="res${index + 1}" href="${xmlEscape(href)}" media-type="${xmlEscape(resource.mediaType)}"/>""")
                writeEntry(zip, "OEBPS/$href", resource.bytes)
            }
            book.chapters.forEachIndexed { index, chapter ->
                val id = "ch${index + 1}"
                val name = "chapter${index + 1}.xhtml"
                manifest.append("""<item id="$id" href="$name" media-type="application/xhtml+xml"/>""")
                spine.append("""<itemref idref="$id"/>""")
                val chapterTitle = chapter.title.trim().ifBlank { "Chapter ${index + 1}" }
                navList.append("""<li><a href="$name">${xmlEscape(cleanXml(chapterTitle))}</a></li>""")
                navPoints.append("""<navPoint id="np${index + 1}" playOrder="${index + 1}"><navLabel><text>${xmlEscape(cleanXml(chapterTitle))}</text></navLabel><content src="$name"/></navPoint>""")
                val page = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="$language" lang="$language">
<head><title>${xmlEscape(cleanXml(chapterTitle))}</title><link rel="stylesheet" type="text/css" href="style.css"/></head>
<body>
<h1>${xmlEscape(cleanXml(chapterTitle))}</h1>
${chapter.bodyHtml}
</body>
</html>
"""
                writeEntry(zip, "OEBPS/$name", page.toByteArray(Charsets.UTF_8))
            }
            val authorMeta = if (author.isNotBlank() && !author.equals("Unknown", true)) {
                author.split(';').map { it.trim() }.filter { it.isNotBlank() }.joinToString("") { "<dc:creator>${xmlEscape(cleanXml(it))}</dc:creator>" }
            } else ""
            val coverMeta = if (coverName != null) """<meta name="cover" content="cover"/>""" else ""
            val opf = """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="bookid">$uid</dc:identifier>
    <dc:title>${xmlEscape(cleanXml(title))}</dc:title>
    $authorMeta
    <dc:language>$language</dc:language>
    <meta property="dcterms:modified">$modified</meta>$coverMeta
  </metadata>
  <manifest>$manifest</manifest>
  <spine toc="ncx">$spine</spine>
</package>
"""
            writeEntry(zip, "OEBPS/content.opf", opf.toByteArray(Charsets.UTF_8))
            val nav = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>Contents</title></head>
<body><nav epub:type="toc" id="toc"><h1>Contents</h1><ol>$navList</ol></nav></body>
</html>
"""
            writeEntry(zip, "OEBPS/nav.xhtml", nav.toByteArray(Charsets.UTF_8))
            val ncx = """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
<head>
  <meta name="dtb:uid" content="${xmlEscape(uid)}"/>
  <meta name="dtb:depth" content="1"/>
  <meta name="dtb:totalPageCount" content="0"/>
  <meta name="dtb:maxPageNumber" content="0"/>
</head>
<docTitle><text>${xmlEscape(cleanXml(title))}</text></docTitle>
<navMap>$navPoints</navMap>
</ncx>
"""
            writeEntry(zip, "OEBPS/toc.ncx", ncx.toByteArray(Charsets.UTF_8))
        }
        return bytes.toByteArray()
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, data: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(data)
        zip.closeEntry()
    }

    private fun containerXml(): String = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>
"""

    private fun cleanXml(text: String): String = CONTROL_CHARS.replace(text, "")

    private fun xmlEscape(value: String): String = cleanXml(value)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private const val STYLE_CSS = """body { line-height: 1.5; margin: 0 5%; }
h1 { text-align: center; margin: 1.2em 0 1em; font-size: 1.5em; }
h2 { margin: 1em 0 0.5em; }
p { margin: 0 0 0.8em; text-align: justify; }
p.line { margin: 0; text-align: start; }
p.line.end { margin-bottom: 0.8em; }
blockquote { margin: 0.8em 1.5em; font-style: italic; }
table { border-collapse: collapse; margin: 0.8em 0; }
td, th { border: 1px solid #999; padding: 4px 6px; }
img { max-width: 100%; height: auto; }
figure { margin: 0.8em 0; }
figcaption { font-size: 0.85em; text-align: center; }
"""
}
