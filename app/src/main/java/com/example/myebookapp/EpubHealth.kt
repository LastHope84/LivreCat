package com.example.myebookapp

import android.content.Context
import android.net.Uri
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.zip.ZipFile

/**
 * A practical health check for one EPUB: the things that commonly stop a book
 * from opening well, listed clearly and without rewriting anything unless the
 * reader asks for a safe fix. It is not a full EPUB validator — it checks that
 * the package points at files that exist, the spine is not broken, links
 * resolve, and the basic metadata and cover are present.
 */
object EpubHealth {
    enum class Severity { ERROR, WARNING, NOTE }

    data class Issue(
        val severity: Severity,
        val code: String,
        val title: String,
        val detail: String? = null
    )

    data class Report(
        val issues: List<Issue>,
        val spineItems: Int = 0,
        val manifestItems: Int = 0,
        val fileEntries: Int = 0,
        val deadSpineRefs: Int = 0,
        val missingResources: Int = 0,
        val orphanFiles: Int = 0
    ) {
        val errors: Int get() = issues.count { it.severity == Severity.ERROR }
        val warnings: Int get() = issues.count { it.severity == Severity.WARNING }
        val notes: Int get() = issues.count { it.severity == Severity.NOTE }
    }

    data class RepairResult(
        val message: String,
        val changed: Int = 0,
        val succeeded: Boolean = false
    )

    private data class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String,
        val path: String?
    )

    private fun norm(name: String): String = name.removePrefix("./").trimStart('/')

    private fun elements(doc: org.w3c.dom.Document, localName: String): List<Element> {
        val list = doc.getElementsByTagNameNS("*", localName)
        val result = ArrayList<Element>(list.length)
        for (i in 0 until list.length) {
            val element = list.item(i) as? Element ?: continue
            result += element
        }
        return result
    }

    private fun firstText(doc: org.w3c.dom.Document, localName: String): String =
        elements(doc, localName).firstOrNull()?.textContent?.trim().orEmpty()

    fun check(context: Context, uri: Uri): Report {
        val work = File(context.cacheDir, "epub_check_${System.currentTimeMillis()}").apply { mkdirs() }
        return try {
            val source = File(work, "src.epub")
            context.contentResolver.openInputStream(uri)?.use { input ->
                source.outputStream().use { input.copyTo(it) }
            } ?: return Report(
                listOf(Issue(Severity.ERROR, "unreadable", "The book could not be opened"))
            )
            ZipFile(source).use { zip -> inspect(zip) }
        } catch (e: Exception) {
            Report(
                listOf(
                    Issue(
                        Severity.ERROR, "unreadable", "The book could not be checked",
                        e.localizedMessage ?: "The file could not be read."
                    )
                )
            )
        } finally {
            work.deleteRecursively()
        }
    }

    private fun inspect(zip: ZipFile): Report {
        val issues = ArrayList<Issue>()
        val entries = HashMap<String, java.util.zip.ZipEntry>()
        for (entry in zip.entries()) {
            if (!entry.isDirectory) entries[norm(entry.name)] = entry
        }

        if ("mimetype" !in entries) {
            issues += Issue(
                Severity.WARNING, "missing-mimetype", "Missing mimetype file",
                "EPUB readers look for a file named mimetype at the root; most open the book anyway."
            )
        }

        val containerEntry = entries["META-INF/container.xml"]
        if (containerEntry == null) {
            issues += Issue(
                Severity.ERROR, "no-container", "Missing META-INF/container.xml",
                "The book does not say where its package file is, so readers may refuse it."
            )
            return Report(issues, fileEntries = entries.size)
        }
        val container = EpubArchive.parse(zip, containerEntry)
        val rootFile = container?.getElementsByTagNameNS("*", "rootfile")?.item(0) as? Element
        val opfRaw = rootFile?.getAttribute("full-path").orEmpty()
        if (opfRaw.isBlank()) {
            issues += Issue(
                Severity.ERROR, "no-opf", "The package file is not named",
                "container.xml does not point to an OPF package document."
            )
            return Report(issues, fileEntries = entries.size)
        }
        val opfPath = norm(opfRaw)
        val opfEntry = entries[opfPath]
        if (opfEntry == null) {
            issues += Issue(
                Severity.ERROR, "no-opf", "Missing package file",
                "The OPF document ($opfPath) is not inside the book."
            )
            return Report(issues, fileEntries = entries.size)
        }
        val opf = EpubArchive.parse(zip, opfEntry)
        if (opf == null) {
            issues += Issue(
                Severity.ERROR, "bad-opf", "The package file cannot be read",
                "The OPF document is not valid XML."
            )
            return Report(issues, fileEntries = entries.size)
        }

        // ---- Metadata ----
        if (firstText(opf, "title").isBlank()) {
            issues += Issue(Severity.WARNING, "missing-title", "No title in the book's metadata")
        }
        if (firstText(opf, "creator").isBlank()) {
            issues += Issue(Severity.WARNING, "missing-author", "No author in the book's metadata")
        }
        if (firstText(opf, "language").isBlank()) {
            issues += Issue(
                Severity.WARNING, "missing-language", "No language in the book's metadata",
                "Some readers guess; translation and spell-check features work better with it set."
            )
        }
        if (firstText(opf, "identifier").isBlank()) {
            issues += Issue(Severity.NOTE, "missing-identifier", "No identifier in the book's metadata")
        }

        // ---- Manifest ----
        val opfDir = opfPath.substringBeforeLast('/', "")
        val manifestById = LinkedHashMap<String, ManifestItem>()
        val manifestPaths = HashSet<String>()
        val missing = ArrayList<String>()
        for (element in elements(opf, "item")) {
            val id = element.getAttribute("id").orEmpty()
            val href = element.getAttribute("href").orEmpty()
            val mediaType = element.getAttribute("media-type").orEmpty()
            val properties = element.getAttribute("properties").orEmpty()
            val raw = href.substringBefore('#')
            val remote = raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("data:")
            val path = if (raw.isBlank() || remote) null
            else EpubTextEditor.resolve(opfDir, Uri.decode(raw))
            if (id.isNotBlank()) {
                manifestById[id] = ManifestItem(id, href, mediaType, properties, path)
            }
            if (path != null) {
                manifestPaths += path
                if (path !in entries) missing += href.ifBlank { path }
            }
        }
        for (href in missing.take(8)) {
            issues += Issue(
                Severity.ERROR, "missing-resource", "A file listed in the manifest is missing",
                href
            )
        }
        if (missing.size > 8) {
            issues += Issue(
                Severity.ERROR, "missing-resource-more",
                "${missing.size - 8} more manifest files are missing"
            )
        }

        // ---- Cover ----
        val metaCoverId = elements(opf, "meta")
            .firstOrNull { it.getAttribute("name").equals("cover", ignoreCase = true) }
            ?.getAttribute("content").orEmpty()
        val hasCover = manifestById.values.any { item ->
            item.properties.split(' ', '\t').any { it == "cover-image" } ||
                (metaCoverId.isNotBlank() && item.id == metaCoverId)
        }
        if (!hasCover) {
            issues += Issue(
                Severity.WARNING, "missing-cover", "No cover image is declared",
                "The library will show a plain placeholder until a cover is added."
            )
        }

        // ---- Spine ----
        val spine = opf.getElementsByTagNameNS("*", "spine").item(0) as? Element
        val spineItems = ArrayList<ManifestItem>()
        var deadSpineRefs = 0
        if (spine != null) {
            val children = spine.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child !is Element) continue
                if (child.nodeName.substringAfter(':').lowercase() != "itemref") continue
                val idref = child.getAttribute("idref").orEmpty()
                val item = manifestById[idref]
                if (item == null) {
                    deadSpineRefs++
                    if (deadSpineRefs <= 8) {
                        issues += Issue(
                            Severity.ERROR, "spine-dead-ref",
                            "The reading order points to an item that is not in the manifest",
                            "idref: $idref"
                        )
                    }
                } else {
                    spineItems += item
                }
            }
        }
        if (deadSpineRefs > 8) {
            issues += Issue(
                Severity.ERROR, "spine-dead-ref-more",
                "${deadSpineRefs - 8} more dead reading-order entries"
            )
        }
        if (spineItems.isEmpty() && deadSpineRefs == 0) {
            issues += Issue(
                Severity.ERROR, "empty-spine", "The reading order is empty",
                "The book has no chapters in its spine."
            )
        }

        // ---- Internal links and sources in the spine documents ----
        val linkPattern = Regex("(?i)(?:href|src)\\s*=\\s*[\"']([^\"']+)[\"']")
        val broken = LinkedHashSet<String>()
        for (item in spineItems) {
            val path = item.path ?: continue
            if (!item.mediaType.equals("application/xhtml+xml", true) &&
                !path.endsWith(".xhtml", true) && !path.endsWith(".html", true)
            ) continue
            val entry = entries[path] ?: continue
            val text = runCatching { zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8) }
                .getOrNull() ?: continue
            val base = path.substringBeforeLast('/', "")
            for (match in linkPattern.findAll(text)) {
                val raw = match.groupValues[1].trim()
                if (raw.isEmpty() || raw.startsWith("#")) continue
                val lower = raw.lowercase()
                if (lower.startsWith("http://") || lower.startsWith("https://") ||
                    lower.startsWith("mailto:") || lower.startsWith("tel:") ||
                    lower.startsWith("data:") || lower.startsWith("javascript:") ||
                    lower.startsWith("//")
                ) continue
                val withoutFragment = raw.substringBefore('#').substringBefore('?')
                if (withoutFragment.isBlank()) continue
                val target = EpubTextEditor.resolve(base, Uri.decode(withoutFragment))
                if (target !in entries && !target.endsWith("/")) {
                    broken += "${path.substringAfterLast('/')} → $raw"
                }
            }
        }
        if (broken.isNotEmpty()) {
            val preview = broken.take(6).joinToString("; ")
            val more = if (broken.size > 6) "; and ${broken.size - 6} more" else ""
            issues += Issue(
                Severity.WARNING, "broken-links",
                "${broken.size} internal ${if (broken.size == 1) "link points" else "links point"} to a missing file",
                preview + more
            )
        }

        // ---- Orphan files ----
        val allowed = HashSet<String>()
        allowed += "mimetype"
        allowed += opfPath
        for (name in entries.keys) {
            if (name.startsWith("META-INF/")) allowed += name
        }
        val orphans = entries.keys.filter { name ->
            name !in allowed && name !in manifestPaths
        }.sorted()
        if (orphans.isNotEmpty()) {
            val preview = orphans.take(6).joinToString(", ")
            val more = if (orphans.size > 6) ", and ${orphans.size - 6} more" else ""
            issues += Issue(
                Severity.WARNING, "orphan-files",
                "${orphans.size} ${if (orphans.size == 1) "file is" else "files are"} not listed in the manifest",
                preview + more
            )
        }

        val ordered = issues.sortedBy { it.severity.ordinal }
        return Report(
            issues = ordered,
            spineItems = spineItems.size,
            manifestItems = manifestById.size,
            fileEntries = entries.size,
            deadSpineRefs = deadSpineRefs,
            missingResources = missing.size,
            orphanFiles = orphans.size
        )
    }

    /** Removes spine itemrefs that point at manifest ids that do not exist. */
    fun removeDeadSpineRefs(context: Context, uri: Uri): RepairResult {
        val work = File(context.cacheDir, "epub_repair_${System.currentTimeMillis()}").apply { mkdirs() }
        return try {
            val source = File(work, "src.epub")
            context.contentResolver.openInputStream(uri)?.use { input ->
                source.outputStream().use { input.copyTo(it) }
            } ?: return RepairResult("The book could not be opened.")
            ZipFile(source).use { zip ->
                val opfPath = EpubArchive.opfPath(zip) ?: return RepairResult("This book is not a readable EPUB.")
                val entries = HashMap<String, java.util.zip.ZipEntry>()
                for (entry in zip.entries()) {
                    if (!entry.isDirectory) entries[norm(entry.name)] = entry
                }
                val opfEntry = entries[norm(opfPath)] ?: return RepairResult("The package file is missing.")
                val doc = EpubArchive.parse(zip, opfEntry) ?: return RepairResult("The package file cannot be read.")
                val manifestIds = HashSet<String>()
                for (element in elements(doc, "item")) {
                    val id = element.getAttribute("id").orEmpty()
                    if (id.isNotBlank()) manifestIds += id
                }
                val spine = doc.getElementsByTagNameNS("*", "spine").item(0) as? Element
                    ?: return RepairResult("The book has no reading order to repair.")
                val children = spine.childNodes
                val dead = ArrayList<Node>()
                for (i in 0 until children.length) {
                    val child = children.item(i)
                    if (child !is Element) continue
                    if (child.nodeName.substringAfter(':').lowercase() != "itemref") continue
                    val idref = child.getAttribute("idref").orEmpty()
                    if (idref !in manifestIds) dead += child
                }
                if (dead.isEmpty()) return RepairResult("There are no dead reading-order entries to remove.")
                for (node in dead) spine.removeChild(node)
                val out = File(work, "out.epub")
                EpubArchive.repack(zip, out, mapOf(opfEntry.name to EpubArchive.serialize(doc)))
                return when (EpubArchive.writeBack(context, uri, out)) {
                    is EpubWriteResult.WrittenToFile -> RepairResult(
                        "Removed ${dead.size} dead ${if (dead.size == 1) "entry" else "entries"} from the reading order.",
                        dead.size, true
                    )
                    is EpubWriteResult.ReadOnlyFallback -> RepairResult(
                        "Removed ${dead.size} dead ${if (dead.size == 1) "entry" else "entries"}, " +
                            "but the book is read-only, so it was not saved.",
                        dead.size, false
                    )
                }
            }
        } catch (e: Exception) {
            RepairResult(e.localizedMessage ?: "The book could not be repaired.")
        } finally {
            work.deleteRecursively()
        }
    }
}
