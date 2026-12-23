package com.example.myebookapp

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.ArrayDeque
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Turning Word (DOC, DOCX), RTF and OpenDocument Text (ODT) files into ordinary
 * EPUBs on import. Everything here is plain Kotlin over bytes so the parsers can
 * be unit tested without Android; TextEpubConverter.convert() only reads the file
 * and stores the result.
 */
internal object DocumentEpubConverter {
    fun convert(extension: String, bytes: ByteArray, fileName: String): ByteArray =
        when (extension.lowercase(Locale.ROOT)) {
            "docx" -> convertDocx(bytes, fileName)
            "odt" -> convertOdt(bytes, fileName)
            "rtf" -> convertRtf(bytes, fileName)
            "doc" -> convertDoc(bytes, fileName)
            else -> throw IllegalArgumentException("This file type cannot be converted to EPUB.")
        }
}

private data class DocBlock(val level: Int, val html: String, val text: String)
private data class PlainBlock(val html: String, val plain: String)

private val DOC_CONTROL_CHARS = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")

private fun docCleanXml(text: String): String = DOC_CONTROL_CHARS.replace(text, "")

private fun docEscape(value: String): String = docCleanXml(value)
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")

private fun docXmlEscapeAttr(value: String): String = docEscape(value).replace("'", "&#39;")

private fun normalizeLanguage(raw: String?): String {
    val cleaned = raw.orEmpty().trim().lowercase(Locale.ROOT)
        .replace('_', '-').substringBefore('-')
    return if (cleaned.matches(Regex("[a-z]{2,8}"))) cleaned else "en"
}

private fun mediaTypeForName(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
    "png" -> "image/png"
    "jpg", "jpeg", "jpe" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "bmp" -> "image/bmp"
    "svg" -> "image/svg+xml"
    else -> "application/octet-stream"
}

private fun imageExtension(ext: String): String = when (ext.lowercase(Locale.ROOT)) {
    "jpeg", "jpe" -> "jpg"
    else -> ext.lowercase(Locale.ROOT)
}

private fun renderBlock(block: DocBlock): String =
    if (block.level <= 0) {
        if (block.html.startsWith("<table") || block.html.startsWith("<img")) block.html else "<p>${block.html}</p>"
    } else {
        val tag = if (block.level <= 2) "h2" else "h3"
        "<$tag>${block.html.ifBlank { docEscape(block.text) }}</$tag>"
    }

/**
 * The same chapter rule the TXT and HTML importers use: two or more level-1/2
 * headings become chapter boundaries; otherwise the whole document is one chapter
 * with any headings kept as subheadings inside it.
 */
private fun blocksToChapters(blocks: List<DocBlock>, fallbackTitle: String): List<TextChapter> {
    val cleaned = blocks.filter { it.html.isNotBlank() || (it.level in 1..2 && it.text.isNotBlank()) }
    if (cleaned.isEmpty()) throw IllegalStateException("No readable text was found in this file.")
    val breaks = cleaned.indices.filter { cleaned[it].level in 1..2 && cleaned[it].text.isNotBlank() }
    val chapters = ArrayList<TextChapter>()
    if (breaks.size >= 2) {
        if (breaks.first() > 0) {
            val opening = cleaned.subList(0, breaks.first()).joinToString("\n") { renderBlock(it) }
            if (opening.isNotBlank()) chapters += TextChapter(fallbackTitle, opening)
        }
        for ((position, start) in breaks.withIndex()) {
            val end = if (position + 1 < breaks.size) breaks[position + 1] else cleaned.size
            val heading = cleaned[start]
            val title = heading.text.trim().replace(Regex("\\s+"), " ").take(120)
                .ifBlank { "Chapter ${chapters.size + 1}" }
            val body = cleaned.subList(start + 1, end).joinToString("\n") { renderBlock(it) }
            val content = if (body.isBlank()) "<p>${docEscape(title)}</p>" else body
            chapters += TextChapter(title, content)
        }
    } else {
        val body = cleaned.joinToString("\n") { renderBlock(it) }
        if (body.isBlank()) throw IllegalStateException("No readable text was found in this file.")
        chapters += TextChapter(fallbackTitle, body)
    }
    if (chapters.isEmpty()) throw IllegalStateException("No readable text was found in this file.")
    return chapters
}

// ---------- shared XML / ZIP helpers ----------

private fun parseXml(bytes: ByteArray?): Document? {
    if (bytes == null || bytes.isEmpty()) return null
    return runCatching {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isExpandEntityReferences = false
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }.getOrNull()
}

private fun readZipEntries(bytes: ByteArray): Map<String, ByteArray> {
    val out = LinkedHashMap<String, ByteArray>()
    var total = 0L
    try {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    var entrySize = 0L
                    while (true) {
                        val read = zip.read(chunk)
                        if (read <= 0) break
                        entrySize += read
                        total += read
                        if (entrySize > 96L * 1024 * 1024 || total > 160L * 1024 * 1024) {
                            throw IllegalStateException("This document is too large to convert.")
                        }
                        buffer.write(chunk, 0, read)
                    }
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (name.isNotEmpty()) out[name] = buffer.toByteArray()
                }
                entry = zip.nextEntry
            }
        }
    } catch (e: IllegalStateException) {
        throw e
    } catch (e: Exception) {
        throw IllegalStateException("This file is not a readable Office document (it may be damaged or password-protected).", e)
    }
    if (out.isEmpty()) throw IllegalStateException("This file is not a readable Office document.")
    return out
}

private fun resolveZipPath(baseDir: String, target: String): String {
    val cleaned = target.replace('\\', '/')
    if (cleaned.startsWith("/")) return cleaned.trimStart('/')
    val parts = if (baseDir.isBlank()) cleaned.split('/') else (baseDir.trimEnd('/') + "/" + cleaned).split('/')
    val out = ArrayList<String>()
    for (part in parts) {
        when (part) {
            "", "." -> {}
            ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
            else -> out.add(part)
        }
    }
    return out.joinToString("/")
}

private fun local(node: Node): String = node.localName ?: node.nodeName.substringAfter(':')

private fun attr(element: Element, name: String): String? {
    val attrs = element.attributes ?: return null
    for (i in 0 until attrs.length) {
        val item = attrs.item(i)
        val localName = item.localName ?: item.nodeName.substringAfter(':')
        if (localName.equals(name, true) || item.nodeName.equals(name, true)) return item.nodeValue
    }
    return null
}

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
    val out = ArrayList<Element>()
    val nodes = parent.childNodes
    for (i in 0 until nodes.length) {
        val node = nodes.item(i) as? Element ?: continue
        if (name == null || local(node).equals(name, true)) out += node
    }
    return out
}

private fun findDescendant(element: Element, name: String): Element? {
    val nodes = element.getElementsByTagName("*")
    for (i in 0 until nodes.length) {
        val node = nodes.item(i) as? Element ?: continue
        if (local(node).equals(name, true)) return node
    }
    return null
}

// ---------- DOCX ----------

private data class DocxStyle(val name: String, val basedOn: String?, val outline: Int?)

private fun convertDocx(bytes: ByteArray, fileName: String): ByteArray {
    val entries = readZipEntries(bytes)
    val documentXml = entries["word/document.xml"]
        ?: throw IllegalStateException("This DOCX file has no document text.")
    val document = parseXml(documentXml)
        ?: throw IllegalStateException("This DOCX file is not valid XML.")
    val root = document.documentElement ?: throw IllegalStateException("This DOCX file has no content.")
    val body = child(root, "body") ?: root
    val fallback = fileName.substringBeforeLast('.').trim().ifBlank { "Untitled" }
    val core = parseXml(entries["docProps/core.xml"])?.documentElement
    val title = child(core, "title")?.textContent?.trim().orEmpty().ifBlank { fallback }
    val author = child(core, "creator")?.textContent?.trim().orEmpty().ifBlank { "Unknown" }
    val language = normalizeLanguage(child(core, "language")?.textContent)
    val styles = parseDocxStyles(entries["word/styles.xml"])
    val rels = parseRelationships(entries["word/_rels/document.xml.rels"])
    val resources = ArrayList<TextResource>()
    val byPath = HashMap<String, String>()
    fun addImage(target: String): String? {
        val resolved = resolveZipPath("word", target)
        byPath[resolved]?.let { return it }
        val data = entries[resolved] ?: return null
        val ext = resolved.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext !in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg")) return null
        val href = "images/docx-${resources.size + 1}.${imageExtension(ext)}"
        resources += TextResource(href, mediaTypeForName(resolved), data)
        byPath[resolved] = href
        return href
    }
    val blocks = ArrayList<DocBlock>()
    collectDocxBlocks(body, styles, rels, ::addImage, blocks)
    if (blocks.isEmpty()) throw IllegalStateException("No readable text was found in this DOCX file.")
    val chapters = blocksToChapters(blocks, title)
    return TextEpubConverter.buildEpub(
        TextBook(title, author, language, chapters, resources = resources)
    )
}

private fun parseDocxStyles(bytes: ByteArray?): Map<String, DocxStyle> {
    val doc = parseXml(bytes) ?: return emptyMap()
    val root = doc.documentElement ?: return emptyMap()
    val out = HashMap<String, DocxStyle>()
    for (el in childElements(root, "style")) {
        val id = attr(el, "styleId") ?: continue
        val name = child(el, "name")?.let { attr(it, "val") }.orEmpty()
        val basedOn = child(el, "basedOn")?.let { attr(it, "val") }
        val outline = child(el, "pPr")?.let { child(it, "outlineLvl") }?.let { attr(it, "val")?.toIntOrNull() }
        out[id] = DocxStyle(name, basedOn, outline)
    }
    return out
}

private fun parseRelationships(bytes: ByteArray?): Map<String, String> {
    val doc = parseXml(bytes) ?: return emptyMap()
    val root = doc.documentElement ?: return emptyMap()
    val out = HashMap<String, String>()
    val nodes = root.getElementsByTagName("*")
    for (i in 0 until nodes.length) {
        val el = nodes.item(i) as? Element ?: continue
        if (!local(el).equals("Relationship", true)) continue
        val id = attr(el, "Id") ?: continue
        val target = attr(el, "Target") ?: continue
        if (attr(el, "TargetMode")?.equals("External", true) == true) continue
        out[id] = target
    }
    return out
}

private fun normalizeStyleKey(value: String): String =
    value.trim().lowercase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "")

private fun docxHeadingLevel(styleId: String?, styles: Map<String, DocxStyle>, directOutline: Int?): Int {
    if (directOutline != null && directOutline in 0..5) return directOutline + 1
    var current = styleId
    var guard = 0
    while (!current.isNullOrBlank() && guard++ < 8) {
        val style = styles[current]
        val candidates = listOf(normalizeStyleKey(style?.name.orEmpty()), normalizeStyleKey(current))
        for (key in candidates) {
            if (key == "title" || key == "titolo" || key == "titulo" || key == "título" || key == "titel") return 1
            if (key == "subtitle" || key == "sottotitolo" || key == "subtitulo" || key == "untertitel") return 2
            val match = Regex("^(?:heading|titolo|titulo|título|titre|berschrift|ueberschrift|rubrik|overskrift|otsikko|naglowek|nagłówek|заголовок)([1-6])$").find(key)
            if (match != null) return match.groupValues[1].toInt()
        }
        if (style?.outline != null && style.outline in 0..5) return style.outline + 1
        current = style?.basedOn
    }
    return 0
}

private fun collectDocxBlocks(
    container: Node,
    styles: Map<String, DocxStyle>,
    rels: Map<String, String>,
    addImage: (String) -> String?,
    blocks: MutableList<DocBlock>
) {
    for (node in childElements(container)) {
        when (local(node).lowercase(Locale.ROOT)) {
            "p" -> renderDocxParagraph(node, styles, rels, addImage)?.let { blocks += it }
            "tbl" -> renderDocxTable(node, styles, rels, addImage).takeIf { it.isNotBlank() }
                ?.let { blocks += DocBlock(0, it, "") }
            "sdt" -> child(node, "sdtContent")?.let { collectDocxBlocks(it, styles, rels, addImage, blocks) }
            "customxml", "ins", "smarttag", "moveTo" -> collectDocxBlocks(node, styles, rels, addImage, blocks)
            else -> {}
        }
    }
}

private fun renderDocxParagraph(
    p: Element,
    styles: Map<String, DocxStyle>,
    rels: Map<String, String>,
    addImage: (String) -> String?
): DocBlock? {
    val pPr = child(p, "pPr")
    val styleId = child(pPr, "pStyle")?.let { attr(it, "val") }
    val directOutline = child(pPr, "outlineLvl")?.let { attr(it, "val")?.toIntOrNull() }
    val level = docxHeadingLevel(styleId, styles, directOutline)
    val numbered = child(pPr, "numPr") != null
    var html = renderDocxInline(p, styles, rels, addImage).trim()
    if (html.isBlank()) return null
    if (numbered) html = "•&#160;$html"
    return DocBlock(level, html, docxPlainText(p))
}

private fun docxPlainText(node: Node): String {
    val out = StringBuilder()
    fun walk(current: Node) {
        val children = current.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                when (local(child).lowercase(Locale.ROOT)) {
                    "t" -> out.append(child.textContent.orEmpty())
                    "tab" -> out.append(' ')
                    "br", "cr" -> out.append('\n')
                    else -> walk(child)
                }
            }
        }
    }
    walk(node)
    return out.toString().trim()
}

private fun docxOnOff(parent: Element?, name: String): Boolean {
    val el = parent?.let { child(it, name) } ?: return false
    val value = attr(el, "val")?.trim()?.lowercase(Locale.ROOT)
    return value == null || value.isEmpty() || (value != "0" && value != "false" && value != "off" && value != "none")
}

private fun renderDocxRun(
    r: Element,
    rels: Map<String, String>,
    addImage: (String) -> String?
): String {
    val rPr = child(r, "rPr")
    var bold = docxOnOff(rPr, "b")
    var italic = docxOnOff(rPr, "i")
    val underline = docxOnOff(rPr, "u")
    val strike = docxOnOff(rPr, "strike") || docxOnOff(rPr, "dstrike")
    val vertAlign = child(rPr, "vertAlign")?.let { attr(it, "val")?.lowercase(Locale.ROOT) }
    val sup = vertAlign == "superscript"
    val sub = vertAlign == "subscript"
    val rStyle = child(rPr, "rStyle")?.let { attr(it, "val")?.lowercase(Locale.ROOT) }.orEmpty()
    if (rStyle.contains("strong")) bold = true
    if (rStyle.contains("emphasis") || rStyle.contains("italic")) italic = true
    val inner = StringBuilder()
    for (child in childElements(r)) {
        when (local(child).lowercase(Locale.ROOT)) {
            "t" -> inner.append(docEscape(cleanXmlText(child.textContent.orEmpty())))
            "tab" -> inner.append("&#160;&#160;&#160;&#160;")
            "br", "cr" -> inner.append("<br/>")
            "nobreakhyphen" -> inner.append("&#8209;")
            "softhyphen" -> {}
            "drawing", "pict", "object" -> {
                val href = findDocxImage(child, rels, addImage)
                if (href != null) inner.append("<img src=\"").append(docXmlEscapeAttr(href)).append("\" alt=\"\"/>")
            }
            "deltext", "instrtext", "fldchar" -> {}
            else -> {}
        }
    }
    var html = inner.toString()
    if (html.isBlank()) return ""
    val tags = ArrayList<String>()
    if (bold) tags += "strong"
    if (italic) tags += "em"
    if (underline) tags += "u"
    if (strike) tags += "del"
    if (sup) tags += "sup"
    if (sub) tags += "sub"
    if (tags.isNotEmpty()) {
        html = tags.joinToString("") { "<$it>" } + html + tags.asReversed().joinToString("") { "</$it>" }
    }
    return html
}

private fun cleanXmlText(text: String): String = DOC_CONTROL_CHARS.replace(text, "")

private fun renderDocxInline(
    node: Node,
    styles: Map<String, DocxStyle>,
    rels: Map<String, String>,
    addImage: (String) -> String?
): String {
    val out = StringBuilder()
    val nodes = node.childNodes
    for (i in 0 until nodes.length) {
        val child = nodes.item(i)
        if (child.nodeType == Node.TEXT_NODE) {
            out.append(docEscape(cleanXmlText(child.textContent.orEmpty())))
        } else if (child is Element) {
            when (local(child).lowercase(Locale.ROOT)) {
                "r" -> out.append(renderDocxRun(child, rels, addImage))
                "hyperlink" -> {
                    val inner = renderDocxInline(child, styles, rels, addImage)
                    val id = attr(child, "id")
                    val target = id?.let { rels[it] }?.takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("mailto:") }
                    if (target != null) out.append("<a href=\"").append(docXmlEscapeAttr(target)).append("\">").append(inner).append("</a>")
                    else out.append(inner)
                }
                "sdt" -> child(child, "sdtContent")?.let { out.append(renderDocxInline(it, styles, rels, addImage)) }
                "ins", "smarttag", "customxml", "moveto", "fldsimple" ->
                    out.append(renderDocxInline(child, styles, rels, addImage))
                "del", "movefrom", "ppr", "rpr", "instrtext", "fldchar" -> {}
                else -> {}
            }
        }
    }
    return out.toString()
}

private fun findDocxImage(
    element: Element,
    rels: Map<String, String>,
    addImage: (String) -> String?
): String? {
    val nodes = element.getElementsByTagName("*")
    for (i in 0 until nodes.length) {
        val el = nodes.item(i) as? Element ?: continue
        val name = local(el).lowercase(Locale.ROOT)
        if (name == "blip") {
            val id = attr(el, "embed") ?: attr(el, "link")
            val target = id?.let { rels[it] }
            if (target != null) addImage(target)?.let { return it }
        } else if (name == "imagedata") {
            val id = attr(el, "relid") ?: attr(el, "id")
            val target = id?.let { rels[it] }
            if (target != null) addImage(target)?.let { return it }
        }
    }
    return null
}

private fun renderDocxTable(
    table: Element,
    styles: Map<String, DocxStyle>,
    rels: Map<String, String>,
    addImage: (String) -> String?
): String {
    val out = StringBuilder("<table>")
    for (row in childElements(table)) {
        if (!local(row).equals("tr", true)) continue
        out.append("<tr>")
        for (cell in childElements(row)) {
            if (!local(cell).equals("tc", true)) continue
            out.append("<td>")
            val cellBlocks = ArrayList<DocBlock>()
            collectDocxBlocks(cell, styles, rels, addImage, cellBlocks)
            for (block in cellBlocks) out.append(renderBlock(block))
            out.append("</td>")
        }
        out.append("</tr>")
    }
    out.append("</table>")
    return out.toString()
}

// ---------- ODT ----------

private data class OdtProps(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val sup: Boolean = false,
    val sub: Boolean = false
)

private data class OdtPartial(
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strike: Boolean? = null
)

private data class OdtStyleDef(val parent: String?, val own: OdtPartial)

private val ODT_DEFAULT = OdtProps()

private fun parseOdtStylesDoc(doc: Document?, into: MutableMap<String, OdtStyleDef>) {
    if (doc == null) return
    val nodes = doc.getElementsByTagNameNS("*", "style")
    for (i in 0 until nodes.length) {
        val el = nodes.item(i) as? Element ?: continue
        val name = attr(el, "name") ?: continue
        val family = attr(el, "family")
        if (family != null && family != "paragraph" && family != "text") continue
        val parent = attr(el, "parent-style-name")
        val tp = child(el, "text-properties")
        val own = if (tp != null) OdtPartial(
            bold = attr(tp, "font-weight")?.let { v ->
                v.equals("bold", true) || (v.toIntOrNull()?.let { it >= 600 } ?: false)
            },
            italic = attr(tp, "font-style")?.let { v -> v.equals("italic", true) || v.equals("oblique", true) },
            underline = attr(tp, "text-underline-style")?.let { v -> v.isNotBlank() && !v.equals("none", true) },
            strike = attr(tp, "text-line-through-style")?.let { v -> v.isNotBlank() && !v.equals("none", true) }
        ) else OdtPartial()
        into[name] = OdtStyleDef(parent, own)
    }
}

private fun resolveOdtStyle(name: String?, styles: Map<String, OdtStyleDef>, depth: Int = 0): OdtProps {
    if (name == null || depth > 8) return ODT_DEFAULT
    val def = styles[name] ?: return ODT_DEFAULT
    val base = resolveOdtStyle(def.parent, styles, depth + 1)
    val own = def.own
    return OdtProps(
        bold = own.bold ?: base.bold,
        italic = own.italic ?: base.italic,
        underline = own.underline ?: base.underline,
        strike = own.strike ?: base.strike,
        sup = base.sup,
        sub = base.sub
    )
}

private fun mergeOdtProps(base: OdtProps, style: OdtProps): OdtProps = OdtProps(
    bold = base.bold || style.bold,
    italic = base.italic || style.italic,
    underline = base.underline || style.underline,
    strike = base.strike || style.strike,
    sup = base.sup || style.sup,
    sub = base.sub || style.sub
)

private fun wrapOdtDelta(inner: String, from: OdtProps, to: OdtProps): String {
    if (inner.isBlank()) return inner
    val tags = ArrayList<String>()
    if (to.bold && !from.bold) tags += "strong"
    if (to.italic && !from.italic) tags += "em"
    if (to.underline && !from.underline) tags += "u"
    if (to.strike && !from.strike) tags += "del"
    if (to.sup && !from.sup) tags += "sup"
    if (to.sub && !from.sub) tags += "sub"
    if (tags.isEmpty()) return inner
    return tags.joinToString("") { "<$it>" } + inner + tags.asReversed().joinToString("") { "</$it>" }
}

private fun convertOdt(bytes: ByteArray, fileName: String): ByteArray {
    val entries = readZipEntries(bytes)
    val contentBytes = entries["content.xml"]
        ?: throw IllegalStateException("This ODT file has no readable text.")
    val document = parseXml(contentBytes)
        ?: throw IllegalStateException("This ODT file is not valid XML.")
    val root = document.documentElement ?: throw IllegalStateException("This ODT file has no content.")
    val fallback = fileName.substringBeforeLast('.').trim().ifBlank { "Untitled" }
    val meta = parseXml(entries["meta.xml"])?.documentElement
    val metaEl = meta?.let { child(it, "meta") ?: it }
    val title = child(metaEl, "title")?.textContent?.trim().orEmpty().ifBlank { fallback }
    val author = (child(metaEl, "initial-creator")?.textContent?.trim()
        ?: child(metaEl, "creator")?.textContent?.trim()).orEmpty().ifBlank { "Unknown" }
    val language = normalizeLanguage(child(metaEl, "language")?.textContent)
    val styles = HashMap<String, OdtStyleDef>()
    parseOdtStylesDoc(parseXml(entries["styles.xml"]), styles)
    parseOdtStylesDoc(document, styles)
    val body = child(root, "body")
    val textEl = child(body, "text") ?: root
    val resources = ArrayList<TextResource>()
    val byPath = HashMap<String, String>()
    fun addImage(target: String): String? {
        val resolved = resolveZipPath("", target)
        byPath[resolved]?.let { return it }
        val data = entries[resolved] ?: return null
        val ext = resolved.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext !in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg")) return null
        val href = "images/odt-${resources.size + 1}.${imageExtension(ext)}"
        resources += TextResource(href, mediaTypeForName(resolved), data)
        byPath[resolved] = href
        return href
    }
    val blocks = ArrayList<DocBlock>()
    collectOdtBlocks(textEl, styles, ::addImage, blocks, inList = false)
    if (blocks.isEmpty()) throw IllegalStateException("No readable text was found in this ODT file.")
    val chapters = blocksToChapters(blocks, title)
    return TextEpubConverter.buildEpub(
        TextBook(title, author, language, chapters, resources = resources)
    )
}

private fun renderOdtInline(
    node: Node,
    props: OdtProps,
    styles: Map<String, OdtStyleDef>,
    addImage: (String) -> String?
): String {
    val out = StringBuilder()
    val nodes = node.childNodes
    for (i in 0 until nodes.length) {
        val child = nodes.item(i)
        if (child.nodeType == Node.TEXT_NODE) {
            val text = child.textContent.orEmpty().replace(Regex("[\\r\\n\\t]+"), " ")
            if (text.isNotEmpty()) out.append(docEscape(cleanXmlText(text)))
        } else if (child is Element) {
            when (local(child).lowercase(Locale.ROOT)) {
                "s" -> {
                    val count = attr(child, "c")?.toIntOrNull()?.coerceIn(1, 80) ?: 1
                    out.append("&#160;".repeat(count))
                }
                "tab" -> out.append("&#160;&#160;&#160;&#160;")
                "line-break" -> out.append("<br/>")
                "span" -> {
                    val spanProps = mergeOdtProps(props, resolveOdtStyle(attr(child, "style-name"), styles))
                    val inner = renderOdtInline(child, spanProps, styles, addImage)
                    out.append(wrapOdtDelta(inner, props, spanProps))
                }
                "a" -> {
                    val href = attr(child, "href")?.takeIf {
                        it.startsWith("http://") || it.startsWith("https://") || it.startsWith("mailto:")
                    }
                    val inner = renderOdtInline(child, props, styles, addImage)
                    if (href != null) out.append("<a href=\"").append(docXmlEscapeAttr(href)).append("\">").append(inner).append("</a>")
                    else out.append(inner)
                }
                "frame" -> {
                    val image = findDescendant(child, "image")
                    val href = image?.let { attr(it, "href") }?.let { addImage(it) }
                    if (href != null) out.append("<img src=\"").append(docXmlEscapeAttr(href)).append("\" alt=\"\"/>")
                    else out.append(renderOdtInline(child, props, styles, addImage))
                }
                "image" -> {
                    val href = attr(child, "href")?.let { addImage(it) }
                    if (href != null) out.append("<img src=\"").append(docXmlEscapeAttr(href)).append("\" alt=\"\"/>")
                }
                "note", "annotation", "bookmark", "bookmark-start", "bookmark-end",
                "soft-page-break", "change", "change-start", "change-end" -> {}
                else -> out.append(renderOdtInline(child, props, styles, addImage))
            }
        }
    }
    return out.toString()
}

private fun renderOdtParagraph(
    p: Element,
    styles: Map<String, OdtStyleDef>,
    addImage: (String) -> String?
): DocBlock? {
    val props = resolveOdtStyle(attr(p, "style-name"), styles)
    val inner = renderOdtInline(p, props, styles, addImage)
    val html = wrapOdtDelta(inner, ODT_DEFAULT, props).trim()
    if (html.isBlank()) return null
    return DocBlock(0, html, p.textContent?.trim().orEmpty())
}

private fun renderOdtHeading(
    h: Element,
    styles: Map<String, OdtStyleDef>,
    addImage: (String) -> String?
): DocBlock? {
    val level = attr(h, "outline-level")?.toIntOrNull()?.coerceIn(1, 6) ?: 1
    val props = resolveOdtStyle(attr(h, "style-name"), styles)
    val inner = renderOdtInline(h, props, styles, addImage)
    val html = wrapOdtDelta(inner, ODT_DEFAULT, props).trim()
    if (html.isBlank()) return null
    return DocBlock(level, html, h.textContent?.trim().orEmpty())
}

private fun collectOdtBlocks(
    container: Node,
    styles: Map<String, OdtStyleDef>,
    addImage: (String) -> String?,
    blocks: MutableList<DocBlock>,
    inList: Boolean
) {
    for (node in childElements(container)) {
        when (local(node).lowercase(Locale.ROOT)) {
            "p" -> renderOdtParagraph(node, styles, addImage)?.let { block ->
                blocks += if (inList) block.copy(html = "•&#160;" + block.html) else block
            }
            "h" -> renderOdtHeading(node, styles, addImage)?.let { blocks += it }
            "list" -> for (item in childElements(node)) {
                val name = local(item).lowercase(Locale.ROOT)
                if (name == "list-item" || name == "list-header") {
                    collectOdtBlocks(item, styles, addImage, blocks, inList = true)
                }
            }
            "section", "list-item", "list-header" -> collectOdtBlocks(node, styles, addImage, blocks, inList)
            "table" -> renderOdtTable(node, styles, addImage).takeIf { it.isNotBlank() }
                ?.let { blocks += DocBlock(0, it, "") }
            "frame" -> {
                val inline = renderOdtInline(node, ODT_DEFAULT, styles, addImage).trim()
                if (inline.isNotBlank()) blocks += DocBlock(0, "<p>$inline</p>", "")
            }
            "sequence-decls", "variable-decls", "user-field-decls", "tracked-changes",
            "forms", "annotation" -> {}
            else -> collectOdtBlocks(node, styles, addImage, blocks, inList)
        }
    }
}

private fun renderOdtTable(
    table: Element,
    styles: Map<String, OdtStyleDef>,
    addImage: (String) -> String?
): String {
    val out = StringBuilder("<table>")
    for (row in childElements(table)) {
        val rowName = local(row).lowercase(Locale.ROOT)
        if (rowName == "table-header-rows" || rowName == "table-rows" || rowName == "table-row-group") {
            out.append(renderOdtTable(row, styles, addImage).removePrefix("<table>").removeSuffix("</table>"))
            continue
        }
        if (rowName != "table-row") continue
        out.append("<tr>")
        for (cell in childElements(row)) {
            val cellName = local(cell).lowercase(Locale.ROOT)
            if (cellName != "table-cell" && cellName != "covered-table-cell") continue
            val cellBlocks = ArrayList<DocBlock>()
            collectOdtBlocks(cell, styles, addImage, cellBlocks, inList = false)
            out.append("<td>")
            for (block in cellBlocks) out.append(renderBlock(block))
            out.append("</td>")
        }
        out.append("</tr>")
    }
    out.append("</table>")
    return out.toString()
}

// ---------- RTF ----------

private data class RtfState(
    var destination: String? = null,
    var skip: Boolean = false,
    var inInfo: Boolean = false,
    var inStylesheet: Boolean = false,
    var currentStyleDef: Int? = null,
    var bold: Boolean = false,
    var italic: Boolean = false,
    var underline: Boolean = false,
    var strike: Boolean = false,
    var sup: Boolean = false,
    var sub: Boolean = false,
    var hidden: Boolean = false,
    var uc: Int = 1
)

private data class RtfResult(val blocks: List<DocBlock>, val title: String, val author: String)

private val RTF_SKIP_DESTINATIONS = setOf(
    "fonttbl", "colortbl", "pict", "object", "header", "footer", "headerl", "headerr",
    "footerl", "footerr", "listtable", "listoverridetable", "revtbl", "rsidtbl",
    "generator", "xmlnstbl", "themedata", "colorschememapping", "latentstyles",
    "datastore", "mmathpr", "fldinst", "filetbl", "pgdsctbl", "shppict", "nonshppict",
    "bkmkstart", "bkmkend", "xe", "tc", "txe", "rxe", "atnauthor", "atndate",
    "atnid", "atnref", "atntime", "atnical", "annotation", "oldcprops",
    "oldpprops", "oldsprops", "oldtprops", "panose", "falt", "listpicture",
    "fldtype", "file", "private", "revdttm", "listlevel"
)

private val RTF_INFO_FIELDS = setOf("title", "author", "subject", "keywords", "operator", "company", "comment")

private fun isAsciiLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'

private fun rtfCharsetFor(codepage: Int): Charset = try {
    when (codepage) {
        1250 -> Charset.forName("windows-1250")
        1251 -> Charset.forName("windows-1251")
        1252 -> Charset.forName("windows-1252")
        1253 -> Charset.forName("windows-1253")
        1254 -> Charset.forName("windows-1254")
        1255 -> Charset.forName("windows-1255")
        1256 -> Charset.forName("windows-1256")
        1257 -> Charset.forName("windows-1257")
        1258 -> Charset.forName("windows-1258")
        874 -> Charset.forName("windows-874")
        437 -> Charset.forName("IBM437")
        932 -> Charset.forName("Shift_JIS")
        936 -> Charset.forName("GBK")
        949 -> Charset.forName("EUC-KR")
        950 -> Charset.forName("Big5")
        65001 -> Charsets.UTF_8
        else -> Charset.forName("windows-1252")
    }
} catch (e: Exception) {
    Charset.forName("windows-1252")
}

private fun convertRtf(bytes: ByteArray, fileName: String): ByteArray {
    val fallback = fileName.substringBeforeLast('.').trim().ifBlank { "Untitled" }
    val result = parseRtf(bytes)
    val title = result.title.trim().ifBlank { fallback }
    val author = result.author.trim().ifBlank { "Unknown" }
    if (result.blocks.isEmpty()) throw IllegalStateException("No readable text was found in this RTF file.")
    val chapters = blocksToChapters(result.blocks, title)
    return TextEpubConverter.buildEpub(TextBook(title, author, "en", chapters))
}

private fun parseRtf(bytes: ByteArray): RtfResult {
    val s = String(bytes, Charsets.ISO_8859_1)
    val stack = ArrayDeque<RtfState>()
    var state = RtfState()
    var charset = Charset.forName("windows-1252")
    val styleOutline = HashMap<Int, Int>()
    val blocks = ArrayList<DocBlock>()
    val infoTitle = StringBuilder()
    val infoAuthor = StringBuilder()
    val paraHtml = StringBuilder()
    val paraPlain = StringBuilder()
    var paraStyle: Int? = null
    var paraOutline: Int? = null
    var activeTags = ArrayList<String>()
    val hexBuf = ByteArrayOutputStream()
    var skipChars = 0
    var pendingIgnorable = false
    var i = 0
    val n = s.length

    fun collectingText(): Boolean =
        (state.inInfo && (state.destination == "title" || state.destination == "author")) ||
            (!state.inInfo && !state.skip && state.destination == null && !state.hidden)

    fun currentTags(): List<String> {
        val tags = ArrayList<String>()
        if (state.bold) tags += "strong"
        if (state.italic) tags += "em"
        if (state.underline) tags += "u"
        if (state.strike) tags += "del"
        if (state.sup) tags += "sup"
        if (state.sub) tags += "sub"
        return tags
    }

    fun closeActiveRun() {
        if (activeTags.isNotEmpty()) {
            paraHtml.append(activeTags.asReversed().joinToString("") { "</$it>" })
            activeTags.clear()
        }
    }

    fun syncRun() {
        val want = currentTags()
        if (want == activeTags) return
        closeActiveRun()
        for (tag in want) {
            paraHtml.append("<").append(tag).append(">")
            activeTags.add(tag)
        }
    }

    fun emitText(text: String) {
        if (text.isEmpty()) return
        if (state.inInfo) {
            when (state.destination) {
                "title" -> infoTitle.append(text)
                "author" -> infoAuthor.append(text)
            }
            return
        }
        if (state.skip || state.destination != null || state.hidden) return
        syncRun()
        paraHtml.append(docEscape(cleanXmlText(text)))
        paraPlain.append(text)
    }

    fun flushHex() {
        if (hexBuf.size() == 0) return
        val data = hexBuf.toByteArray()
        hexBuf.reset()
        val decoded = runCatching { String(data, charset) }.getOrElse { String(data, Charsets.ISO_8859_1) }
        emitText(decoded)
    }

    fun endParagraph() {
        flushHex()
        closeActiveRun()
        val html = paraHtml.toString().trim()
        val plain = paraPlain.toString().trim()
        if (html.isNotBlank() && !state.skip && !state.inInfo && state.destination == null) {
            val level = paraOutline ?: paraStyle?.let { styleOutline[it] } ?: 0
            blocks += DocBlock(level, html, plain)
        }
        paraHtml.setLength(0)
        paraPlain.setLength(0)
        paraStyle = null
        paraOutline = null
    }

    fun appendBreak() {
        flushHex()
        if (!collectingText()) return
        closeActiveRun()
        if (state.inInfo) emitText("\n") else paraHtml.append("<br/>")
    }

    fun appendSymbol(unicode: String, plain: String = unicode) {
        if (!collectingText()) return
        if (state.inInfo) {
            emitText(plain)
        } else {
            flushHex()
            syncRun()
            if (unicode.startsWith("&#")) paraHtml.append(unicode)
            else paraHtml.append(docEscape(cleanXmlText(unicode)))
            paraPlain.append(plain)
        }
    }

    fun handleControlWord(wordRaw: String, param: Int?) {
        val word = wordRaw.lowercase(Locale.ROOT)
        if (pendingIgnorable) {
            pendingIgnorable = false
            state.skip = true
            state.destination = word
            if (word == "shppict" || word == "nonshppict") return
            return
        }
        when (word) {
            "info" -> { state.inInfo = true; state.skip = true; state.destination = "info"; return }
            "stylesheet" -> { state.inStylesheet = true; state.skip = true; state.destination = "stylesheet"; return }
            "ansicpg" -> { if (param != null) charset = rtfCharsetFor(param); return }
            "uc" -> { state.uc = (param ?: 1).coerceIn(0, 32); return }
            "bin" -> { if (param != null && param > 0) { flushHex(); i = (i + param).coerceAtMost(n) }; return }
            "u" -> {
                if (param == null) return
                flushHex()
                val value = if (param < 0) param + 65536 else param
                if (value in 0..65535) {
                    emitText(value.toChar().toString())
                    skipChars = state.uc
                }
                return
            }
        }
        if (state.inStylesheet) {
            when (word) {
                "s" -> state.currentStyleDef = param
                "outlinelevel" -> {
                    val def = state.currentStyleDef
                    if (def != null && param != null && param in 0..5) styleOutline[def] = param + 1
                }
            }
            return
        }
        if (state.inInfo) {
            if (word in RTF_INFO_FIELDS) {
                state.destination = word
                state.skip = true
            }
            return
        }
        if (state.skip || state.destination != null) {
            if (word in RTF_SKIP_DESTINATIONS) state.destination = word
            return
        }
        if (word in RTF_SKIP_DESTINATIONS) {
            state.skip = true
            state.destination = word
            return
        }
        when (word) {
            "pard" -> { paraStyle = null; paraOutline = null }
            "par", "sect", "page" -> endParagraph()
            "line" -> appendBreak()
            "tab" -> appendSymbol("&#160;&#160;&#160;&#160;", "    ")
            "plain" -> {
                state.bold = false; state.italic = false; state.underline = false
                state.strike = false; state.sup = false; state.sub = false
            }
            "b" -> state.bold = param != 0
            "i" -> state.italic = param != 0
            "ul" -> state.underline = param != 0
            "ulnone" -> state.underline = false
            "strike", "striked" -> state.strike = param != 0
            "super" -> { state.sup = true; state.sub = false }
            "sub" -> { state.sub = true; state.sup = false }
            "nosupersub" -> { state.sup = false; state.sub = false }
            "v" -> state.hidden = param != 0
            "outlinelevel" -> if (param != null && param in 0..5) paraOutline = param + 1
            "s" -> paraStyle = param
            "emdash" -> appendSymbol("\u2014")
            "endash" -> appendSymbol("\u2013")
            "lquote" -> appendSymbol("\u2018")
            "rquote" -> appendSymbol("\u2019")
            "ldblquote" -> appendSymbol("\u201C")
            "rdblquote" -> appendSymbol("\u201D")
            "bullet" -> appendSymbol("\u2022")
            "emspace" -> appendSymbol("&#160;&#160;&#160;", "   ")
            "enspace" -> appendSymbol("&#160;&#160;", "  ")
            "qmspace" -> appendSymbol("&#160;", " ")
            "~" -> appendSymbol("\u00A0")
            else -> {}
        }
    }

    fun handleSymbol(c: Char) {
        when (c) {
            '\\' -> emitText("\\")
            '{' -> emitText("{")
            '}' -> emitText("}")
            '~' -> appendSymbol("\u00A0")
            '-' -> {}
            '_' -> emitText("-")
            ':' -> {}
            '|' -> {}
            else -> {}
        }
    }

    while (i < n) {
        val c = s[i]
        when {
            c == '{' -> {
                flushHex()
                stack.addLast(state.copy())
                state = state.copy(destination = null, currentStyleDef = null)
                i++
            }
            c == '}' -> {
                flushHex()
                if (stack.isNotEmpty()) state = stack.removeLast()
                i++
            }
            c == '\\' -> {
                i++
                if (i >= n) break
                val next = s[i]
                if (next == '\'') {
                    if (i + 2 < n) {
                        val hi = Character.digit(s[i + 1], 16)
                        val lo = Character.digit(s[i + 2], 16)
                        if (hi >= 0 && lo >= 0) {
                            val byteValue = (hi shl 4) or lo
                            if (skipChars > 0) {
                                skipChars--
                            } else if (collectingText()) {
                                hexBuf.write(byteValue)
                            }
                        }
                        i += 3
                    } else {
                        i += 1
                    }
                    continue
                }
                flushHex()
                if (next == '*') {
                    pendingIgnorable = true
                    i++
                    continue
                }
                if (next == '\r' || next == '\n') { i++; continue }
                if (!isAsciiLetter(next)) {
                    i++
                    if (skipChars > 0) skipChars-- else handleSymbol(next)
                    continue
                }
                val start = i
                while (i < n && isAsciiLetter(s[i])) i++
                val word = s.substring(start, i)
                var param: Int? = null
                if (i < n && (s[i] == '-' || s[i].isDigit())) {
                    val pStart = i
                    if (s[i] == '-') i++
                    while (i < n && s[i].isDigit()) i++
                    param = s.substring(pStart, i).toIntOrNull()
                }
                if (i < n && s[i] == ' ') i++
                handleControlWord(word, param)
            }
            c == '\r' || c == '\n' -> i++
            else -> {
                if (skipChars > 0) {
                    skipChars--
                    i++
                    continue
                }
                flushHex()
                val code = c.code
                val text = if (code < 128) c.toString() else runCatching {
                    String(byteArrayOf(code.toByte()), charset)
                }.getOrDefault(c.toString())
                emitText(text)
                i++
            }
        }
    }
    flushHex()
    endParagraph()
    return RtfResult(blocks, infoTitle.toString().trim(), infoAuthor.toString().trim())
}

// ---------- DOC (Word 97-2003 compound file) ----------

private data class OleEntry(val name: String, val type: Int, val start: Int, val size: Long)

private fun le16(data: ByteArray, offset: Int): Int {
    if (offset < 0 || offset + 2 > data.size) return 0
    return (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
}

private fun le32(data: ByteArray, offset: Int): Long {
    if (offset < 0 || offset + 4 > data.size) return 0
    return (data[offset].toLong() and 0xFF) or
        ((data[offset + 1].toLong() and 0xFF) shl 8) or
        ((data[offset + 2].toLong() and 0xFF) shl 16) or
        ((data[offset + 3].toLong() and 0xFF) shl 24)
}

private class OleCompoundFile(private val data: ByteArray) {
    private val sectorSize: Int
    private val miniSectorSize: Int
    private val miniCutoff: Long
    private val fat: IntArray
    private val miniFat: IntArray
    private val directory: List<OleEntry>
    private val miniStream: ByteArray

    init {
        require(data.size >= 512) { "OLE header missing" }
        require((data[0].toInt() and 0xFF) == 0xD0 && (data[1].toInt() and 0xFF) == 0xCF &&
            (data[2].toInt() and 0xFF) == 0x11 && (data[3].toInt() and 0xFF) == 0xE0 &&
            (data[4].toInt() and 0xFF) == 0xA1 && (data[5].toInt() and 0xFF) == 0xB1 &&
            (data[6].toInt() and 0xFF) == 0x1A && (data[7].toInt() and 0xFF) == 0xE1) { "Not an OLE compound file" }
        sectorSize = 1 shl le16(data, 30).coerceIn(7, 16)
        miniSectorSize = 1 shl le16(data, 32).coerceIn(4, 12)
        val cutoff = le32(data, 56)
        miniCutoff = if (cutoff in 1L..data.size.toLong()) cutoff else 4096L
        val firstDir = le32(data, 48).toInt()
        val firstMiniFat = le32(data, 60).toInt()
        val numMiniFat = le32(data, 64).toInt()
        val firstDifat = le32(data, 68).toInt()
        val difat = ArrayList<Int>()
        for (i in 0 until 109) {
            val sid = le32(data, 76 + i * 4).toInt()
            if (sid >= 0) difat.add(sid)
        }
        var difatSid = firstDifat
        var guard = 0
        while (difatSid >= 0 && guard++ < 1024) {
            val sector = readSector(difatSid) ?: break
            val perSector = sectorSize / 4 - 1
            for (i in 0 until perSector) {
                val sid = le32(sector, i * 4).toInt()
                if (sid >= 0) difat.add(sid)
            }
            difatSid = le32(sector, perSector * 4).toInt()
        }
        val fatList = ArrayList<Int>()
        for (sid in difat) {
            val sector = readSector(sid) ?: continue
            for (i in 0 until sectorSize / 4) fatList.add(le32(sector, i * 4).toInt())
        }
        fat = fatList.toIntArray()
        directory = parseDirectory(readChain(firstDir, -1L))
        val root = directory.firstOrNull { it.type == 5 }
        miniStream = if (root != null && root.size > 0) readChain(root.start, root.size) else ByteArray(0)
        val miniFatList = ArrayList<Int>()
        if (firstMiniFat >= 0 && numMiniFat > 0) {
            val bytes = readChain(firstMiniFat, numMiniFat.toLong() * sectorSize)
            var pos = 0
            while (pos + 4 <= bytes.size) {
                miniFatList.add(le32(bytes, pos).toInt())
                pos += 4
            }
        }
        miniFat = miniFatList.toIntArray()
    }

    fun stream(name: String): ByteArray? {
        val entry = directory.firstOrNull { it.type == 2 && it.name.equals(name, ignoreCase = true) } ?: return null
        if (entry.size <= 0) return ByteArray(0)
        return if (entry.size < miniCutoff && miniStream.isNotEmpty()) readMiniChain(entry.start, entry.size)
        else readChain(entry.start, entry.size)
    }

    private fun readSector(sid: Int): ByteArray? {
        if (sid < 0) return null
        val offset = (sid.toLong() + 1L) * sectorSize
        if (offset < 0 || offset >= data.size) return null
        val end = minOf(data.size.toLong(), offset + sectorSize).toInt()
        return data.copyOfRange(offset.toInt(), end)
    }

    private fun readChain(start: Int, expectedSize: Long): ByteArray {
        if (start < 0) return ByteArray(0)
        val out = ByteArrayOutputStream()
        var sid = start
        var guard = 0
        while (sid >= 0 && guard++ < 1_000_000) {
            val offset = (sid.toLong() + 1L) * sectorSize
            if (offset < 0 || offset >= data.size) break
            val end = minOf(data.size.toLong(), offset + sectorSize).toInt()
            out.write(data, offset.toInt(), end - offset.toInt())
            if (expectedSize > 0 && out.size().toLong() >= expectedSize) break
            if (sid >= fat.size) break
            sid = fat[sid]
        }
        val bytes = out.toByteArray()
        return if (expectedSize in 1L..bytes.size.toLong()) bytes.copyOf(expectedSize.toInt()) else bytes
    }

    private fun readMiniChain(start: Int, expectedSize: Long): ByteArray {
        if (start < 0) return ByteArray(0)
        val out = ByteArrayOutputStream()
        var sid = start
        var guard = 0
        while (sid >= 0 && guard++ < 1_000_000) {
            val offset = sid.toLong() * miniSectorSize
            if (offset < 0 || offset >= miniStream.size) break
            val end = minOf(miniStream.size.toLong(), offset + miniSectorSize).toInt()
            out.write(miniStream, offset.toInt(), end - offset.toInt())
            if (expectedSize > 0 && out.size().toLong() >= expectedSize) break
            if (sid >= miniFat.size) break
            sid = miniFat[sid]
        }
        val bytes = out.toByteArray()
        return if (expectedSize in 1L..bytes.size.toLong()) bytes.copyOf(expectedSize.toInt()) else bytes
    }

    private fun parseDirectory(bytes: ByteArray): List<OleEntry> {
        val out = ArrayList<OleEntry>()
        var offset = 0
        while (offset + 128 <= bytes.size) {
            val nameLen = le16(bytes, offset + 64)
            val type = bytes[offset + 66].toInt() and 0xFF
            if (type != 0 && nameLen >= 2) {
                val chars = (((nameLen - 2).coerceAtLeast(0)) / 2).coerceAtMost(31)
                val name = String(bytes, offset, chars * 2, Charsets.UTF_16LE).trimEnd('\u0000')
                val start = le32(bytes, offset + 116).toInt()
                val size = le32(bytes, offset + 120)
                out += OleEntry(name, type, start, size)
            }
            offset += 128
        }
        return out
    }
}

private fun startsWithAscii(bytes: ByteArray, text: String): Boolean {
    if (bytes.size < text.length) return false
    for (i in text.indices) {
        if ((bytes[i].toInt() and 0xFF) != text[i].code) return false
    }
    return true
}

private fun convertDoc(bytes: ByteArray, fileName: String): ByteArray {
    if (startsWithAscii(bytes, "{\\rtf")) return convertRtf(bytes, fileName)
    if (bytes.size >= 4 && (bytes[0].toInt() and 0xFF) == 0x50 && (bytes[1].toInt() and 0xFF) == 0x4B) {
        return convertDocx(bytes, fileName)
    }
    val fallback = fileName.substringBeforeLast('.').trim().ifBlank { "Untitled" }
    val raw = extractDocText(bytes)
    val blocks = splitDocParagraphs(raw).map { DocBlock(0, it.html, it.plain) }
    if (blocks.isEmpty()) throw IllegalStateException("No readable text was found in this DOC file.")
    val chapters = blocksToChapters(blocks, fallback)
    return TextEpubConverter.buildEpub(TextBook(fallback, "Unknown", "en", chapters))
}

private fun extractDocText(bytes: ByteArray): String {
    val ole = try {
        OleCompoundFile(bytes)
    } catch (e: Exception) {
        throw IllegalStateException("This is not a readable Word 97-2003 (.doc) file.", e)
    }
    val word = ole.stream("WordDocument")
        ?: throw IllegalStateException("This DOC file has no Word text stream.")
    if (word.size < 32) throw IllegalStateException("This DOC file is too short to read.")
    if (le16(word, 0) != 0xA5EC) throw IllegalStateException("This DOC file uses an unsupported Word format.")
    val nFib = le16(word, 2)
    val flags = le16(word, 10)
    val preferred = if (flags and 0x0200 != 0) "1Table" else "0Table"
    val table = ole.stream(preferred) ?: ole.stream(if (preferred == "1Table") "0Table" else "1Table")
    if (table != null && word.size >= 426) {
        val fcClx = le32(word, 418)
        val lcbClx = le32(word, 422)
        if (fcClx > 0 && lcbClx > 0 && fcClx + lcbClx <= table.size.toLong()) {
            val text = pieceTableText(table, fcClx.toInt(), lcbClx.toInt(), word)
            if (!text.isNullOrEmpty()) return text
        }
    }
    val fcMin = le32(word, 0x18)
    val fcMac = le32(word, 0x1C)
    if (nFib < 0x00D9 && fcMin in 0L..word.size.toLong() && fcMac > fcMin && fcMac <= word.size.toLong()) {
        return String(word, fcMin.toInt(), (fcMac - fcMin).toInt(), Charset.forName("windows-1252"))
    }
    throw IllegalStateException("This DOC file has no readable text.")
}

private fun pieceTableText(table: ByteArray, fcClx: Int, lcbClx: Int, word: ByteArray): String? {
    val end = minOf(table.size.toLong(), fcClx.toLong() + lcbClx).toInt()
    var pos = fcClx
    var pieceStart = -1
    var pieceLen = -1
    while (pos < end) {
        when (table[pos].toInt() and 0xFF) {
            0x01 -> {
                if (pos + 3 > end) return null
                val cb = le16(table, pos + 1)
                pos += 3 + cb
            }
            0x02 -> {
                if (pos + 5 > end) return null
                pieceLen = le32(table, pos + 1).toInt()
                pieceStart = pos + 5
                break
            }
            else -> return null
        }
    }
    if (pieceStart < 0 || pieceLen < 4) return null
    val count = (pieceLen - 4) / 12
    if (count <= 0) return null
    val cpStart = pieceStart
    val pcdStart = pieceStart + 4 * (count + 1)
    if (pcdStart.toLong() + count.toLong() * 8L > table.size.toLong()) return null
    val out = StringBuilder()
    val ansi = Charset.forName("windows-1252")
    for (index in 0 until count) {
        val cpBegin = le32(table, cpStart + index * 4)
        val cpEnd = le32(table, cpStart + (index + 1) * 4)
        val charCount = (cpEnd - cpBegin).toInt()
        if (charCount <= 0) continue
        val pcd = pcdStart + index * 8
        var fc = le32(table, pcd + 2)
        val compressed = (fc and 0x40000000L) != 0L
        fc = fc and 0x3FFFFFFFL
        if (compressed) {
            val offset = (fc / 2L).toInt()
            if (offset < 0 || offset + charCount > word.size) continue
            out.append(String(word, offset, charCount, ansi))
        } else {
            val offset = fc.toInt()
            val byteCount = charCount * 2
            if (offset < 0 || offset + byteCount > word.size) continue
            out.append(String(word, offset, byteCount, Charsets.UTF_16LE))
        }
    }
    return out.toString()
}

private fun cleanDocRawText(raw: String): String {
    val out = StringBuilder()
    val visibility = ArrayDeque<Boolean>()
    var visible = true
    for (ch in raw) {
        when (ch) {
            '\u0013' -> {
                visibility.addLast(visible)
                visible = false
            }
            '\u0014' -> if (visibility.isNotEmpty()) visible = visibility.last()
            '\u0015' -> if (visibility.isNotEmpty()) visible = visibility.removeLast()
            '\r', '\u0007', '\u000C' -> if (visible) out.append('\n')
            '\n', '\u000B' -> if (visible) out.append('\uE000')
            '\u001E' -> if (visible) out.append('\u2011')
            '\u001F' -> {}
            else -> if (visible) {
                val code = ch.code
                if (code == '\t'.code) out.append(' ')
                else if (code >= 0x20) out.append(ch)
            }
        }
    }
    return out.toString()
}

private fun splitDocParagraphs(raw: String): List<PlainBlock> {
    val cleaned = cleanDocRawText(raw)
    val paragraphs = cleaned.split(Regex("\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
    return paragraphs.map { paragraph ->
        val lines = paragraph.split('\uE000').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return@map PlainBlock("", "")
        val plain = lines.joinToString(" ")
        val html = lines.joinToString("<br/>") { docEscape(cleanXmlText(it)) }
        PlainBlock(html, plain)
    }.filter { it.html.isNotBlank() }
}