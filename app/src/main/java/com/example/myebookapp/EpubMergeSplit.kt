package com.example.myebookapp

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.TimeZone
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * Joining books into an omnibus or cutting one book into parts.
 *
 * The archive work is kept separate from the library database work so it can be
 * tested on plain files. A split copies the whole package (styles, images, cover)
 * into each part and keeps only that part's chapters in the reading order and
 * contents list. A merge puts every source under its own folder inside the new
 * EPUB (so relative links keep working unchanged), builds one package and one
 * contents list, and takes the cover from the first book that has one.
 */
// Shared path helpers are top-level so the nested SourceMap can use them too.
private fun decodeHref(href: String): String =
    runCatching { URLDecoder.decode(href.replace("+", "%2B"), "UTF-8") }.getOrDefault(href)

private fun normPath(path: String): String = path.removePrefix("./").trimStart('/')

private fun resolvePath(base: String, href: String): String {
    val decoded = decodeHref(href)
    if (decoded.startsWith("/")) return normPath(decoded)
    val parts = (if (base.isBlank()) emptyList() else base.split('/')) + decoded.split('/')
    val stack = ArrayList<String>()
    for (part in parts) {
        when (part) {
            "", "." -> Unit
            ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
            else -> stack.add(part)
        }
    }
    return stack.joinToString("/")
}

private fun isRemote(href: String): Boolean =
    href.startsWith("http://", true) || href.startsWith("https://", true) || href.startsWith("data:", true)

internal object EpubMergeSplit {
    // ---------- Shared helpers ----------

    private fun nowIso(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

    private fun localName(node: Node): String =
        node.localName ?: node.nodeName.substringAfter(':')

    private fun firstElement(doc: Document, name: String): Element? =
        doc.getElementsByTagNameNS("*", name).item(0) as? Element

    private fun parse(bytes: ByteArray): Document? = EpubArchive.parse(bytes)

    private fun serialize(doc: Document): ByteArray = EpubArchive.serialize(doc)

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun safeBaseName(name: String): String {
        val cleaned = name.map { ch -> if (ch.isLetterOrDigit() || ch in " -_.()[]'&,") ch else '_' }.joinToString("").trim()
        return cleaned.ifBlank { "book" }.take(80)
    }

    private data class Item(
        val id: String,
        val hrefRaw: String,
        val path: String?,
        val mediaType: String,
        val properties: String
    )

    private fun isNavDocument(item: Item): Boolean =
        item.mediaType.equals("application/xhtml+xml", true) &&
            (item.properties.split(' ', '\t').any { it == "nav" } ||
                item.path?.endsWith("nav.xhtml", true) == true || item.path?.endsWith("nav.html", true) == true)

    private fun isNcxDocument(item: Item): Boolean =
        item.mediaType.equals("application/x-dtbncx+xml", true) || item.path?.endsWith(".ncx", true) == true

    private fun manifestItems(opf: Document, opfBase: String): List<Item> {
        val result = ArrayList<Item>()
        val nodes = opf.getElementsByTagNameNS("*", "item")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val id = el.getAttribute("id").orEmpty()
            val href = el.getAttribute("href").orEmpty()
            if (href.isBlank()) continue
            val rawPath = href.substringBefore('#')
            val path = if (rawPath.isBlank() || isRemote(rawPath)) null else resolvePath(opfBase, rawPath)
            result += Item(id, href, path, el.getAttribute("media-type").orEmpty(), el.getAttribute("properties").orEmpty())
        }
        return result
    }

    private fun spineElements(opf: Document): List<Element> {
        val spine = firstElement(opf, "spine") ?: return emptyList()
        val result = ArrayList<Element>()
        val children = spine.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if (localName(child).lowercase() == "itemref") result += child
        }
        return result
    }

    private fun setDcText(doc: Document, metadata: Element, name: String, value: String) {
        val existing = firstElement(doc, name)
        if (existing != null) {
            existing.textContent = value
        } else {
            val created = doc.createElementNS("http://purl.org/dc/elements/1.1/", "dc:$name")
            created.textContent = value
            metadata.appendChild(created)
        }
    }

    private fun touchModified(doc: Document) {
        val metas = doc.getElementsByTagNameNS("*", "meta")
        for (i in 0 until metas.length) {
            val meta = metas.item(i) as? Element ?: continue
            if (meta.getAttribute("property") == "dcterms:modified") {
                meta.textContent = nowIso()
                return
            }
        }
    }

    // ---------- Splitting ----------

    internal data class SplitPartFile(
        val file: File,
        val title: String,
        val fromChapter: Int,
        val toChapter: Int
    )

    /**
     * Cuts [source] before every position in [startsBefore] (0-based chapter
     * positions in the original reading order; the first chapter is always 0).
     * Returns one new EPUB per part in [outDir], named part-1.epub, part-2.epub…
     */
    internal fun splitArchive(
        source: File,
        outDir: File,
        baseTitle: String,
        startsBefore: List<Int>,
        modifiedIso: String? = null
    ): List<SplitPartFile> {
        check(outDir.isDirectory || outDir.mkdirs()) { "Could not create the split working folder." }
        ZipFile(source).use { zip ->
            val opfPath = EpubArchive.opfPath(zip) ?: error("This book has no package file.")
            val opfEntry = zip.getEntry(opfPath) ?: error("This book has no package file.")
            val opfBytes = zip.getInputStream(opfEntry).readBytes()
            val opfDoc = parse(opfBytes) ?: error("The package file could not be read.")
            val opfBase = opfPath.substringBeforeLast('/', "")
            val manifest = manifestItems(opfDoc, opfBase)
            val byId = manifest.associateBy { it.id }
            val valid = ArrayList<Item>()
            for (ref in spineElements(opfDoc)) {
                val item = byId[ref.getAttribute("idref")] ?: continue
                if (item.hrefRaw.isBlank()) continue
                valid += item
            }
            val chapterPaths = valid.map { it.path.orEmpty() }
            val allSpinePaths = chapterPaths.filter { it.isNotBlank() }.toSet()
            val count = valid.size
            if (count < 2) error("This book has only one document, so it cannot be split.")
            val points = startsBefore.filter { it in 1 until count }.distinct().sorted()
            if (points.isEmpty()) error("Choose at least one place to split.")
            val bounds = listOf(0) + points + listOf(count)
            val partCount = bounds.size - 1
            val originalTitle = firstElement(opfDoc, "title")?.textContent?.trim().orEmpty()
            val cleanBase = baseTitle.takeUnless { it.isBlank() || it.equals("Unknown", true) }
                ?: originalTitle.ifBlank { "Book" }
            val navItems = manifest.filter { isNavDocument(it) || isNcxDocument(it) }
            val parts = ArrayList<SplitPartFile>()
            for (p in 0 until partCount) {
                val from = bounds[p]
                val toExclusive = bounds[p + 1]
                val partTitle = "$cleanBase (Part ${p + 1} of $partCount)"
                val doc = parse(opfBytes) ?: error("The package file could not be read.")
                val freshById = manifestItems(doc, opfBase).associateBy { it.id }
                val spine = firstElement(doc, "spine") ?: error("This book has no reading order.")
                var index = 0
                val refs = spineElements(doc)
                for (ref in refs) {
                    val item = freshById[ref.getAttribute("idref")]
                    if (item == null || item.hrefRaw.isBlank()) {
                        spine.removeChild(ref)
                        continue
                    }
                    if (index < from || index >= toExclusive) {
                        spine.removeChild(ref)
                    }
                    index++
                }
                val metadata = firstElement(doc, "metadata") ?: error("This book has no metadata.")
                setDcText(doc, metadata, "title", partTitle)
                val identifier = firstElement(doc, "identifier")
                val newId = "urn:uuid:${UUID.randomUUID()}"
                val uniqueIdName = doc.documentElement?.getAttribute("unique-identifier").orEmpty()
                if (identifier != null) identifier.textContent = newId else {
                    val created = doc.createElementNS("http://purl.org/dc/elements/1.1/", "dc:identifier")
                    if (uniqueIdName.isNotBlank()) created.setAttribute("id", uniqueIdName)
                    created.textContent = newId
                    metadata.appendChild(created)
                }
                if (modifiedIso != null) {
                    val metas = doc.getElementsByTagNameNS("*", "meta")
                    for (i in 0 until metas.length) {
                        val meta = metas.item(i) as? Element ?: continue
                        if (meta.getAttribute("property") == "dcterms:modified") meta.textContent = modifiedIso
                    }
                } else touchModified(doc)

                val changed = HashMap<String, ByteArray>()
                changed[opfPath] = serialize(doc)
                val allowed = chapterPaths.subList(from, toExclusive).toSet()
                for (nav in navItems) {
                    val navPath = nav.path ?: continue
                    val entry = zip.getEntry(navPath) ?: continue
                    val navDoc = parse(zip.getInputStream(entry).readBytes()) ?: continue
                    val base = navPath.substringBeforeLast('/')
                    val removed = if (isNcxDocument(nav)) filterNcx(navDoc, base, allSpinePaths, allowed)
                    else filterNav(navDoc, base, allSpinePaths, allowed)
                    if (removed > 0) changed[navPath] = serialize(navDoc)
                }
                val out = File(outDir, "part-${p + 1}.epub")
                if (out.exists()) out.delete()
                EpubArchive.repack(zip, out, changed)
                parts += SplitPartFile(out, partTitle, from, toExclusive - 1)
            }
            return parts
        }
    }

    private fun filterNav(document: Document, base: String, allSpinePaths: Set<String>, allowed: Set<String>): Int {
        var removed = 0
        val anchors = document.getElementsByTagNameNS("*", "a")
        val doomed = ArrayList<Node>()
        for (i in 0 until anchors.length) {
            val anchor = anchors.item(i) as? Element ?: continue
            val href = anchor.getAttribute("href").substringBefore('#')
            if (href.isBlank()) continue
            val path = resolvePath(base, href)
            if (path in allSpinePaths && path !in allowed) doomed += anchor
        }
        for (anchor in doomed) {
            val parent = anchor.parentNode
            val victim = if (parent != null && localName(parent).lowercase() == "li") parent else anchor
            victim.parentNode?.removeChild(victim)
            removed++
        }
        return removed
    }

    private fun filterNcx(document: Document, base: String, allSpinePaths: Set<String>, allowed: Set<String>): Int {
        var removed = 0
        val points = document.getElementsByTagNameNS("*", "navPoint")
        val doomed = ArrayList<Node>()
        for (i in 0 until points.length) {
            val point = points.item(i) as? Element ?: continue
            val content = point.getElementsByTagNameNS("*", "content").item(0) as? Element ?: continue
            val src = content.getAttribute("src").substringBefore('#')
            if (src.isBlank()) continue
            val path = resolvePath(base, src)
            if (path in allSpinePaths && path !in allowed) doomed += point
        }
        for (point in doomed) {
            point.parentNode?.removeChild(point)
            removed++
        }
        return removed
    }

    // ---------- Merging ----------

    internal data class MergeInput(
        val file: File,
        val title: String,
        val author: String,
        val language: String
    )

    internal data class SourceMap(
        val hrefMap: Map<String, String>,
        val chapterTitles: List<Pair<String, String>> // merged href to chapter title
    ) {
        fun mergedHref(locatorHref: String): String? {
            val cut = locatorHref.indexOf('#')
            val rawPath = if (cut >= 0) locatorHref.substring(0, cut) else locatorHref
            val fragment = if (cut >= 0) locatorHref.substring(cut) else ""
            val candidates = listOf(rawPath, decodeHref(rawPath), normPath(rawPath), normPath(decodeHref(rawPath)))
            for (candidate in candidates) {
                hrefMap[candidate]?.let { return it + fragment }
            }
            return null
        }
    }

    internal data class MergeArchiveResult(
        val file: File,
        val maps: List<SourceMap>,
        val title: String
    )

    private data class ManifestOut(val id: String, val href: String, val mediaType: String, val properties: String?)
    private data class SpineOut(val idref: String, val linear: String?)
    private data class CoverBytes(val name: String, val mediaType: String, val bytes: ByteArray)

    private class Ids {
        private val used = HashSet<String>()
        fun make(prefix: String, raw: String): String {
            val cleaned = raw.map { if (it.isLetterOrDigit() || it in "_-.") it else '_' }.joinToString("")
            val base = "${prefix}-${cleaned.ifBlank { "item" }}"
            var candidate = base
            var n = 2
            while (!used.add(candidate)) { candidate = "$base-$n"; n++ }
            return candidate
        }
        fun claim(id: String): String {
            var candidate = id
            var n = 2
            while (!used.add(candidate)) { candidate = "$id-$n"; n++ }
            return candidate
        }
    }

    private fun cleanProperties(raw: String): String? {
        val kept = raw.split(' ', '\t').filter { it.isNotBlank() && it != "nav" && it != "cover-image" }
        return kept.joinToString(" ").ifBlank { null }
    }

    private fun readContentsTitles(zip: ZipFile, items: List<Item>): Map<String, String> {
        val titles = HashMap<String, String>()
        for (item in items) {
            val path = item.path ?: continue
            val nav = isNavDocument(item)
            val ncx = isNcxDocument(item)
            if (!nav && !ncx) continue
            val entry = zip.getEntry(path) ?: continue
            val doc = EpubArchive.parse(zip, entry) ?: continue
            val base = path.substringBeforeLast('/')
            if (ncx) {
                val points = doc.getElementsByTagNameNS("*", "navPoint")
                for (i in 0 until points.length) {
                    val point = points.item(i) as? Element ?: continue
                    val content = point.getElementsByTagNameNS("*", "content").item(0) as? Element ?: continue
                    val label = point.getElementsByTagNameNS("*", "text").item(0)?.textContent?.trim().orEmpty()
                    val src = content.getAttribute("src").substringBefore('#')
                    if (src.isBlank() || label.isBlank()) continue
                    titles.putIfAbsent(resolvePath(base, src), label)
                }
            } else {
                val anchors = doc.getElementsByTagNameNS("*", "a")
                for (i in 0 until anchors.length) {
                    val anchor = anchors.item(i) as? Element ?: continue
                    val href = anchor.getAttribute("href").substringBefore('#')
                    val label = anchor.textContent?.trim().orEmpty()
                    if (href.isBlank() || label.isBlank()) continue
                    titles.putIfAbsent(resolvePath(base, href), label)
                }
            }
        }
        return titles
    }

    private fun coverOf(zip: ZipFile, opf: Document, items: List<Item>): CoverBytes? {
        val metaCoverId = opf.getElementsByTagNameNS("*", "meta").let { metas ->
            var found: String? = null
            for (i in 0 until metas.length) {
                val meta = metas.item(i) as? Element ?: continue
                if (meta.getAttribute("name").equals("cover", true)) { found = meta.getAttribute("content"); break }
            }
            found
        }.orEmpty()
        val candidate = items.firstOrNull { item ->
            item.properties.split(' ', '\t').any { it == "cover-image" } ||
                (metaCoverId.isNotBlank() && item.id == metaCoverId)
        } ?: return null
        val path = candidate.path ?: return null
        val entry = zip.getEntry(path) ?: return null
        val bytes = runCatching { zip.getInputStream(entry).readBytes() }.getOrNull() ?: return null
        val ext = path.substringAfterLast('.', "").lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "gif", "webp", "svg") }
            ?: when (candidate.mediaType.lowercase()) {
                "image/png" -> "png"
                "image/gif" -> "gif"
                "image/webp" -> "webp"
                "image/svg+xml" -> "svg"
                else -> "jpg"
            }
        val media = candidate.mediaType.ifBlank {
            when (ext) { "png" -> "image/png"; "gif" -> "image/gif"; "webp" -> "image/webp"; "svg" -> "image/svg+xml"; else -> "image/jpeg" }
        }
        return CoverBytes("cover.$ext", media, bytes)
    }

    /**
     * Joins [inputs] in order into one EPUB at [outFile]. [title] and [author]
     * become the omnibus metadata; [language] is used when no source has one.
     */
    internal fun mergeArchives(
        inputs: List<MergeInput>,
        outFile: File,
        title: String,
        author: String,
        language: String,
        modifiedIso: String? = null
    ): MergeArchiveResult {
        require(inputs.isNotEmpty()) { "Choose at least two EPUB books to merge." }
        outFile.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
        val ids = Ids()
        val manifest = ArrayList<ManifestOut>()
        val spine = ArrayList<SpineOut>()
        val groups = ArrayList<Pair<String, List<Pair<String, String>>>>()
        val maps = ArrayList<SourceMap>()
        var cover: CoverBytes? = null
        val finalTitle = title.trim().ifBlank { "Omnibus" }
        val finalAuthor = author.trim().ifBlank { "Unknown" }
        val authors = finalAuthor.split(';').map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf("Unknown") }
        val uid = "urn:uuid:${UUID.randomUUID()}"
        val modified = modifiedIso ?: nowIso()

        ZipOutputStream(outFile.outputStream().buffered()).use { out ->
            val mime = "application/epub+zip".toByteArray()
            out.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mime.size.toLong()
                compressedSize = mime.size.toLong()
                crc = CRC32().apply { update(mime) }.value
            })
            out.write(mime)
            out.closeEntry()
            writeEntry(out, "META-INF/container.xml", containerXml().toByteArray(Charsets.UTF_8))

            inputs.forEachIndexed { index, input ->
                val prefix = "b${index + 1}"
                val folder = "book-${index + 1}"
                ZipFile(input.file).use { zip ->
                    val opfPath = EpubArchive.opfPath(zip) ?: error("\"${input.title}\" is not a readable EPUB.")
                    val opfEntry = zip.getEntry(opfPath) ?: error("\"${input.title}\" has no package file.")
                    val opf = parse(zip.getInputStream(opfEntry).readBytes()) ?: error("The package file of \"${input.title}\" could not be read.")
                    val opfBase = opfPath.substringBeforeLast('/', "")
                    val items = manifestItems(opf, opfBase)
                    val byId = items.associateBy { it.id }
                    val sourceSpinePaths = spineElements(opf).mapNotNull { ref -> byId[ref.getAttribute("idref")]?.path }.toSet()
                    val navPaths = items.filter { isNavDocument(it) || isNcxDocument(it) }.mapNotNull { it.path }.toSet()
                    val titles = readContentsTitles(zip, items)
                    if (cover == null) cover = coverOf(zip, opf, items)

                    val idMap = HashMap<String, String>()
                    val mergedHrefById = HashMap<String, String>()
                    val hrefMap = HashMap<String, String>()
                    val skipCopy = HashSet<String>()
                    skipCopy += listOf("mimetype", "META-INF/container.xml", opfPath)
                    for (item in items) {
                        val rawPath = item.hrefRaw.substringBefore('#')
                        if (rawPath.isBlank()) continue
                        val newId = ids.make(prefix, item.id)
                        if (isRemote(rawPath)) {
                            manifest += ManifestOut(newId, item.hrefRaw, item.mediaType.ifBlank { "application/octet-stream" }, cleanProperties(item.properties))
                            continue
                        }
                        val path = item.path ?: continue
                        val special = isNavDocument(item) || isNcxDocument(item)
                        if (special && path !in sourceSpinePaths) {
                            skipCopy += path
                            continue
                        }
                        if (zip.getEntry(path) == null) continue
                        val merged = "$folder/$path"
                        manifest += ManifestOut(newId, merged, item.mediaType.ifBlank { "application/octet-stream" }, cleanProperties(item.properties))
                        idMap[item.id] = newId
                        mergedHrefById[item.id] = merged
                        hrefMap[rawPath] = merged
                        hrefMap[decodeHref(rawPath)] = merged
                        hrefMap[path] = merged
                        hrefMap[normPath(path)] = merged
                    }
                    // Unique basenames help old locators that were stored relative to the OPF folder.
                    val baseCounts = HashMap<String, Int>()
                    for (path in hrefMap.values.distinct()) {
                        val base = path.substringAfterLast('/')
                        baseCounts[base] = (baseCounts[base] ?: 0) + 1
                    }
                    for (path in hrefMap.values.distinct()) {
                        val base = path.substringAfterLast('/')
                        if (baseCounts[base] == 1 && base !in hrefMap) hrefMap[base] = path
                    }

                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        val name = entry.name
                        if (name in skipCopy) continue
                        if (name in navPaths && name !in sourceSpinePaths) continue
                        val target = "$folder/$name"
                        out.putNextEntry(ZipEntry(target))
                        zip.getInputStream(entry).use { it.copyTo(out) }
                        out.closeEntry()
                    }

                    val chapters = ArrayList<Pair<String, String>>()
                    for (ref in spineElements(opf)) {
                        val item = byId[ref.getAttribute("idref")] ?: continue
                        val newId = idMap[item.id] ?: continue
                        val merged = mergedHrefById[item.id] ?: continue
                        val linear = if (ref.hasAttribute("linear")) ref.getAttribute("linear") else null
                        spine += SpineOut(newId, linear)
                        val chapterTitle = titles[item.path] ?: item.path?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Chapter"
                        chapters += merged to chapterTitle
                    }
                    if (chapters.isNotEmpty()) groups += (input.title.ifBlank { "Book ${index + 1}" } to chapters)
                    maps += SourceMap(hrefMap, chapters)
                }
            }

            if (spine.isEmpty()) error("These books have no readable chapters to join.")

            manifest += ManifestOut("nav", "nav.xhtml", "application/xhtml+xml", "nav")
            manifest += ManifestOut("ncx", "toc.ncx", "application/x-dtbncx+xml", null)
            val coverBytes = cover
            if (coverBytes != null) {
                manifest += ManifestOut("cover-image", coverBytes.name, coverBytes.mediaType, "cover-image")
                writeEntry(out, coverBytes.name, coverBytes.bytes)
            }
            writeEntry(out, "nav.xhtml", navXhtml(groups, finalTitle).toByteArray(Charsets.UTF_8))
            writeEntry(out, "toc.ncx", ncx(groups, finalTitle, uid).toByteArray(Charsets.UTF_8))
            val opfBytes = mergedOpf(uid, finalTitle, authors, language.ifBlank { "en" }, modified, manifest, spine, coverBytes != null)
            writeEntry(out, "content.opf", opfBytes)
        }
        return MergeArchiveResult(outFile, maps, finalTitle)
    }

    private fun writeEntry(out: ZipOutputStream, name: String, bytes: ByteArray) {
        out.putNextEntry(ZipEntry(name))
        out.write(bytes)
        out.closeEntry()
    }

    private fun containerXml(): String = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>
"""

    private fun navXhtml(groups: List<Pair<String, List<Pair<String, String>>>>, bookTitle: String): String {
        val body = StringBuilder()
        for ((groupTitle, chapters) in groups) {
            body.append("<li><span>").append(xmlEscape(groupTitle)).append("</span><ol>\n")
            for ((href, chapterTitle) in chapters) {
                body.append("<li><a href=\"").append(xmlEscape(href)).append("\">")
                    .append(xmlEscape(chapterTitle)).append("</a></li>\n")
            }
            body.append("</ol></li>\n")
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>Contents</title></head>
<body>
<nav epub:type="toc" id="toc">
<h1>Contents</h1>
<ol>
$body</ol>
</nav>
</body>
</html>
"""
    }

    private fun ncx(groups: List<Pair<String, List<Pair<String, String>>>>, bookTitle: String, uid: String): String {
        val points = StringBuilder()
        var order = 1
        val multiple = groups.size > 1
        for ((groupTitle, chapters) in groups) {
            for ((href, chapterTitle) in chapters) {
                val label = if (multiple) "$groupTitle: $chapterTitle" else chapterTitle
                points.append("  <navPoint id=\"np$order\" playOrder=\"$order\">\n")
                points.append("    <navLabel><text>").append(xmlEscape(label)).append("</text></navLabel>\n")
                points.append("    <content src=\"").append(xmlEscape(href)).append("\"/>\n")
                points.append("  </navPoint>\n")
                order++
            }
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
<head>
  <meta name="dtb:uid" content="${xmlEscape(uid)}"/>
  <meta name="dtb:depth" content="1"/>
  <meta name="dtb:totalPageCount" content="0"/>
  <meta name="dtb:maxPageNumber" content="0"/>
</head>
<docTitle><text>${xmlEscape(bookTitle)}</text></docTitle>
<navMap>
$points</navMap>
</ncx>
"""
    }

    private fun mergedOpf(
        uid: String,
        title: String,
        authors: List<String>,
        language: String,
        modified: String,
        manifest: List<ManifestOut>,
        spine: List<SpineOut>,
        hasCover: Boolean
    ): ByteArray {
        val doc = EpubArchive.builder().newDocument()
        val opfNs = "http://www.idpf.org/2007/opf"
        val dcNs = "http://purl.org/dc/elements/1.1/"
        val pkg = doc.createElementNS(opfNs, "package")
        pkg.setAttribute("version", "3.0")
        pkg.setAttribute("unique-identifier", "bookid")
        doc.appendChild(pkg)
        val metadata = doc.createElementNS(opfNs, "metadata")
        pkg.appendChild(metadata)
        fun dc(name: String, value: String, id: String?) {
            val el = doc.createElementNS(dcNs, "dc:$name")
            if (id != null) el.setAttribute("id", id)
            el.textContent = value
            metadata.appendChild(el)
        }
        dc("identifier", uid, "bookid")
        dc("title", title, null)
        for (creator in authors) dc("creator", creator, null)
        dc("language", language, null)
        val mod = doc.createElementNS(opfNs, "meta")
        mod.setAttribute("property", "dcterms:modified")
        mod.textContent = modified
        metadata.appendChild(mod)
        if (hasCover) {
            val legacy = doc.createElementNS(opfNs, "meta")
            legacy.setAttribute("name", "cover")
            legacy.setAttribute("content", "cover-image")
            metadata.appendChild(legacy)
        }
        val mf = doc.createElementNS(opfNs, "manifest")
        pkg.appendChild(mf)
        for (item in manifest) {
            val el = doc.createElementNS(opfNs, "item")
            el.setAttribute("id", item.id)
            el.setAttribute("href", item.href)
            el.setAttribute("media-type", item.mediaType)
            if (!item.properties.isNullOrBlank()) el.setAttribute("properties", item.properties)
            mf.appendChild(el)
        }
        val sp = doc.createElementNS(opfNs, "spine")
        sp.setAttribute("toc", "ncx")
        pkg.appendChild(sp)
        for (ref in spine) {
            val el = doc.createElementNS(opfNs, "itemref")
            el.setAttribute("idref", ref.idref)
            if (!ref.linear.isNullOrBlank()) el.setAttribute("linear", ref.linear)
            sp.appendChild(el)
        }
        return serialize(doc)
    }

    // ---------- Library operations (Android side) ----------

    data class SplitOutcome(
        val message: String,
        val succeeded: Boolean,
        val created: List<BookEntity> = emptyList()
    )

    data class MergeOutcome(
        val message: String,
        val succeeded: Boolean,
        val book: BookEntity? = null
    )

    private fun copyBookTo(context: Context, book: BookEntity, dest: File) {
        val uri = Uri.parse(book.uriString)
        val input = if (uri.scheme == "file") File(uri.path ?: error("Missing file path")).inputStream()
        else context.contentResolver.openInputStream(uri) ?: error("Could not read \"${book.title}\".")
        input.use { src -> dest.outputStream().use { src.copyTo(it) } }
    }

    private fun locatorHref(json: String?): String? = runCatching {
        json?.let { JSONObject(it).optString("href", "").takeIf { href -> href.isNotBlank() } }
    }.getOrNull()

    private fun chapterIndexForPath(path: String, chapters: List<EpubChapters.Chapter>): Int? {
        val needle = normPath(decodeHref(path))
        if (needle.isBlank()) return null
        return chapters.indexOfFirst { chapter ->
            val full = normPath(decodeHref(chapter.href))
            full == needle || full.endsWith("/$needle") || needle.endsWith("/$full")
        }.takeIf { it >= 0 }
    }

    private fun chapterIndexOfLocator(json: String?, chapters: List<EpubChapters.Chapter>): Int? {
        val href = locatorHref(json) ?: return null
        return chapterIndexForPath(href, chapters)
    }

    private fun remapLocator(json: String?, map: SourceMap): String? {
        val href = locatorHref(json) ?: return null
        val mapped = map.mergedHref(href) ?: return null
        return runCatching {
            val obj = JSONObject(json!!)
            obj.put("href", mapped)
            obj.toString()
        }.getOrNull()
    }

    private fun uniqueStorageFile(context: Context, subdir: String, token: String): File {
        val dir = File(context.filesDir, subdir)
        check(dir.isDirectory || dir.mkdirs()) { "Could not create book storage." }
        return File(dir, "$token.epub")
    }

    private fun prettyFileName(title: String): String {
        val cleaned = safeBaseName(title)
        return if (cleaned.endsWith(".epub", true)) cleaned else "$cleaned.epub"
    }

    /**
     * Splits [book] before the chapters in [startsBefore]. The original stays in
     * the library; each part is a new library entry carrying the matches for its
     * highlights, bookmarks, progress position and custom shelves.
     */
    suspend fun split(context: Context, book: BookEntity, startsBefore: List<Int>): SplitOutcome {
        val app = context.applicationContext
        val dao = AppDatabase.getInstance(app).bookDao()
        val work = File(app.cacheDir, "epub_split_${System.currentTimeMillis()}").apply { mkdirs() }
        val createdIds = ArrayList<Long>()
        val createdFiles = ArrayList<File>()
        val createdCovers = ArrayList<String>()
        return try {
            require(book.format.equals("EPUB", true)) { "Only EPUB books can be split." }
            val source = File(work, "src.epub")
            copyBookTo(app, book, source)
            val chapters = ZipFile(source).use { zip -> EpubChapters.read(zip) }
            require(chapters.size >= 2) { "This book has only one chapter, so it cannot be split." }
            val parts = splitArchive(source, work, book.title, startsBefore)
            val quotes = dao.getQuotesForBookOnce(book.id)
            val bookmarks = dao.getBookmarksForBookOnce(book.id)
            val currentChapter = chapterIndexOfLocator(book.lastLocatorJson, chapters)
                ?: if (book.progressPercent > 0.0) ((book.progressPercent.coerceIn(0.0, 1.0) * chapters.size).toInt().coerceIn(0, chapters.size - 1)) else null
            val created = ArrayList<BookEntity>()
            var partNumber = 0
            for (part in parts) {
                partNumber++
                val token = "split-${UUID.randomUUID()}"
                val finalFile = uniqueStorageFile(app, "split_epubs", token)
                part.file.copyTo(finalFile, overwrite = true)
                createdFiles += finalFile
                val uri = Uri.fromFile(finalFile).toString()
                val fileName = prettyFileName(part.title)
                val meta = runCatching { EpubParser.parseEpub(app, Uri.fromFile(finalFile), fileName) }.getOrNull()
                val cover = LibraryScanner.saveWebpThumbnail(app, "$uri|split|$token", meta?.coverBitmap)
                if (cover != null) createdCovers += cover
                val holdsCurrent = currentChapter != null && currentChapter in part.fromChapter..part.toChapter
                val entry = BookEntity(
                    uriString = uri,
                    fileName = fileName,
                    format = "EPUB",
                    fileSize = finalFile.length(),
                    lastModified = finalFile.lastModified(),
                    title = meta?.title?.takeUnless { it.isBlank() || it.equals("Unknown", true) } ?: part.title,
                    author = meta?.author?.takeUnless { it.isBlank() || it.equals("Unknown", true) } ?: book.author,
                    publishingDate = meta?.publishingDate?.takeUnless { it.isBlank() || it.equals("Unknown", true) } ?: book.publishingDate,
                    publisher = meta?.publisher?.takeUnless { it.isBlank() || it.equals("Unknown", true) } ?: book.publisher,
                    language = meta?.language?.takeUnless { it.isBlank() || it.equals("Unknown", true) } ?: book.language,
                    coverPath = cover,
                    lastLocatorJson = if (holdsCurrent) book.lastLocatorJson else null,
                    progressPercent = if (holdsCurrent) book.progressPercent else 0.0,
                    lastOpenedAt = if (holdsCurrent) book.lastOpenedAt else 0L,
                    metadataExtracted = true,
                    series = meta?.series ?: book.series,
                    seriesIndex = meta?.seriesIndex ?: book.seriesIndex,
                    tags = meta?.tags ?: book.tags,
                    readingStatus = if (holdsCurrent) book.readingStatus else "NEW",
                    sourceFormat = book.sourceFormat?.takeUnless { it == BookCreator.SOURCE_FORMAT }
                )
                val id = dao.insertIgnore(entry)
                check(id != -1L) { "Could not add \"${part.title}\" to the library." }
                createdIds += id
                val saved = entry.copy(id = id)
                created += saved
                dao.copyCustomShelfMemberships(book.id, id)
                val partQuotes = quotes.filter { quote ->
                    val index = chapterIndexOfLocator(quote.locatorJson, chapters) ?: return@filter false
                    index in part.fromChapter..part.toChapter
                }.map { it.copy(id = 0, bookId = id) }
                if (partQuotes.isNotEmpty()) dao.insertQuotes(partQuotes)
                val partBookmarks = bookmarks.filter { mark ->
                    val index = chapterIndexOfLocator(mark.locatorJson, chapters) ?: return@filter false
                    index in part.fromChapter..part.toChapter
                }.map { it.copy(id = 0, bookId = id) }
                if (partBookmarks.isNotEmpty()) dao.insertBookmarks(partBookmarks)
            }
            val names = created.joinToString(", ") { "\"${it.title}\"" }
            SplitOutcome("Split into ${created.size} parts: $names. The original book is still in your library.", true, created)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (createdIds.isNotEmpty()) runCatching { dao.deleteByIds(createdIds) }
            createdFiles.forEach { runCatching { it.delete() } }
            createdCovers.forEach { runCatching { File(it).delete() } }
            SplitOutcome(e.localizedMessage ?: "The book could not be split.", false)
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * Joins [books] in the given order into one EPUB library entry, carrying over
     * their highlights, bookmarks and the last reading position of the most
     * recently read book. The source books stay untouched in the library.
     */
    suspend fun merge(context: Context, books: List<BookEntity>, title: String, author: String): MergeOutcome {
        val app = context.applicationContext
        val dao = AppDatabase.getInstance(app).bookDao()
        val work = File(app.cacheDir, "epub_merge_${System.currentTimeMillis()}").apply { mkdirs() }
        var createdId: Long? = null
        var finalFile: File? = null
        var coverFile: String? = null
        return try {
            require(books.size >= 2) { "Choose at least two EPUB books to merge." }
            require(books.all { it.format.equals("EPUB", true) }) { "Only EPUB books can be merged." }
            val cleanTitle = title.trim()
            require(cleanTitle.isNotBlank()) { "Give the merged book a title." }
            val cleanAuthor = author.trim().ifBlank { "Unknown" }
            val inputs = books.mapIndexed { i, b ->
                val file = File(work, "src-${i + 1}.epub")
                copyBookTo(app, b, file)
                MergeInput(file, b.title, b.author, b.language.takeUnless { it.isBlank() || it.equals("Unknown", true) }.orEmpty())
            }
            val language = inputs.mapNotNull { input -> input.language.takeIf { it.isNotBlank() } }.firstOrNull() ?: "en"
            val mergedFile = File(work, "merged.epub")
            val result = mergeArchives(inputs, mergedFile, cleanTitle, cleanAuthor, language)
            val token = "merged-${UUID.randomUUID()}"
            finalFile = uniqueStorageFile(app, "merged_epubs", token)
            mergedFile.copyTo(finalFile, overwrite = true)
            val uri = Uri.fromFile(finalFile).toString()
            val fileName = prettyFileName(cleanTitle)
            val meta = runCatching { EpubParser.parseEpub(app, Uri.fromFile(finalFile), fileName) }.getOrNull()
            val cover = LibraryScanner.saveWebpThumbnail(app, "$uri|merge|$token", meta?.coverBitmap)
            coverFile = cover
            val newestIndex = books.indices.maxByOrNull { books[it].lastOpenedAt }?.takeIf { books[it].lastOpenedAt > 0L }
            val progressBook = newestIndex?.let { books[it] } 
            val locator = newestIndex?.let { i ->
                val source = books[i]
                remapLocator(source.lastLocatorJson, result.maps.getOrNull(i) ?: return@let null)
            }
            val progress = if (newestIndex != null && progressBook != null) {
                ((newestIndex + progressBook.progressPercent.coerceIn(0.0, 1.0)) / books.size).coerceIn(0.0, 1.0)
            } else 0.0
            val tags = books.flatMap { b -> b.tags.orEmpty().split(';').map { it.trim() } }.filter { it.isNotBlank() }.distinct().joinToString("; ").ifBlank { null }
            val entry = BookEntity(
                uriString = uri,
                fileName = fileName,
                format = "EPUB",
                fileSize = finalFile.length(),
                lastModified = finalFile.lastModified(),
                title = meta?.title?.takeUnless { it.isBlank() || it.equals("Unknown", true) } ?: cleanTitle,
                author = meta?.author?.takeUnless { it.isBlank() || it.equals("Unknown", true) } ?: cleanAuthor,
                publishingDate = "",
                publisher = "",
                language = language,
                coverPath = cover,
                lastLocatorJson = locator,
                progressPercent = progress,
                lastOpenedAt = progressBook?.lastOpenedAt ?: 0L,
                metadataExtracted = true,
                series = null,
                seriesIndex = null,
                tags = tags
            )
            val id = dao.insertIgnore(entry)
            check(id != -1L) { "Could not add the merged book to the library." }
            createdId = id
            val saved = entry.copy(id = id)
            for (source in books) dao.copyCustomShelfMemberships(source.id, id)
            for ((i, source) in books.withIndex()) {
                val map = result.maps.getOrNull(i) ?: continue
                val quotes = dao.getQuotesForBookOnce(source.id).mapNotNull { quote ->
                    val locatorJson = remapLocator(quote.locatorJson, map) ?: return@mapNotNull null
                    quote.copy(id = 0, bookId = id, locatorJson = locatorJson)
                }
                if (quotes.isNotEmpty()) dao.insertQuotes(quotes)
                val marks = dao.getBookmarksForBookOnce(source.id).mapNotNull { mark ->
                    val locatorJson = remapLocator(mark.locatorJson, map) ?: return@mapNotNull null
                    mark.copy(id = 0, bookId = id, locatorJson = locatorJson)
                }
                if (marks.isNotEmpty()) dao.insertBookmarks(marks)
            }
            MergeOutcome(
                "Merged ${books.size} books into \"${saved.title}\". The original books are still in your library.",
                true,
                saved
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            createdId?.let { runCatching { dao.deleteById(it) } }
            finalFile?.let { runCatching { it.delete() } }
            coverFile?.let { runCatching { File(it).delete() } }
            MergeOutcome(e.localizedMessage ?: "The books could not be merged.", false)
        } finally {
            work.deleteRecursively()
        }
    }
}
