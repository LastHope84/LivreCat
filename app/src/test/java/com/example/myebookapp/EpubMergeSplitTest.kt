package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

class EpubMergeSplitTest {
    private fun tempDir(): File = Files.createTempDirectory("epub_merge_split_test").toFile()

    private fun writeStored(out: ZipOutputStream, name: String, bytes: ByteArray) {
        out.putNextEntry(ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            crc = CRC32().apply { update(bytes) }.value
        })
        out.write(bytes)
        out.closeEntry()
    }

    private fun writeEntry(out: ZipOutputStream, name: String, text: String) {
        out.putNextEntry(ZipEntry(name))
        out.write(text.toByteArray(Charsets.UTF_8))
        out.closeEntry()
    }

    private fun chapter(title: String, body: String) = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>$title</title></head><body><h1>$title</h1><p>$body</p></body></html>
"""

    private fun makeEpub(dir: File, name: String, title: String, author: String, chapters: List<Pair<String, String>>, withCover: Boolean = false): File {
        val file = File(dir, name)
        ZipOutputStream(file.outputStream()).use { out ->
            writeStored(out, "mimetype", "application/epub+zip".toByteArray())
            writeEntry(out, "META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            val manifest = StringBuilder()
            val spine = StringBuilder()
            val navLinks = StringBuilder()
            val navPoints = StringBuilder()
            chapters.forEachIndexed { i, (href, label) ->
                manifest.append("""<item id="ch${i + 1}" href="${href.substringAfter("OEBPS/")}" media-type="application/xhtml+xml"/>""")
                spine.append("""<itemref idref="ch${i + 1}"/>""")
                val rel = href.substringAfter("OEBPS/")
                navLinks.append("""<li><a href="$rel">$label</a></li>""")
                navPoints.append("""<navPoint id="n${i + 1}" playOrder="${i + 1}"><navLabel><text>$label</text></navLabel><content src="$rel"/></navPoint>""")
                writeEntry(out, href, chapter(label, "Text of $label."))
            }
            manifest.append("""<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
            manifest.append("""<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""")
            manifest.append("""<item id="img" href="images/pic.png" media-type="image/png"/>""")
            if (withCover) {
                manifest.append("""<item id="cov" href="images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>""")
                writeEntry(out, "OEBPS/images/cover.jpg", "fake-cover-bytes")
            }
            writeEntry(out, "OEBPS/images/pic.png", "fake-png")
            writeEntry(out, "OEBPS/nav.xhtml", """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head><body><nav epub:type="toc"><ol>$navLinks</ol></nav></body></html>""")
            writeEntry(out, "OEBPS/toc.ncx", """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>$navPoints</navMap></ncx>""")
            val coverMeta = if (withCover) """<meta name="cover" content="cov"/>""" else ""
            writeEntry(out, "OEBPS/content.opf", """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="bookid">urn:uuid:test-$name</dc:identifier>
    <dc:title>$title</dc:title><dc:creator>$author</dc:creator><dc:language>en</dc:language>$coverMeta
  </metadata>
  <manifest>$manifest</manifest>
  <spine toc="ncx">$spine</spine>
</package>""")
        }
        return file
    }

    private fun parseEntry(zip: ZipFile, name: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        .parse(zip.getInputStream(zip.getEntry(name)).readBytes().inputStream())

    private fun textOf(file: File, entry: String, tag: String): String {
        ZipFile(file).use { zip ->
            val doc = parseEntry(zip, entry)
            val nodes = doc.getElementsByTagNameNS("*", tag)
            return nodes.item(0)?.textContent?.trim().orEmpty()
        }
    }

    private fun elementCount(file: File, entry: String, tag: String): Int {
        ZipFile(file).use { zip ->
            val doc = parseEntry(zip, entry)
            return doc.getElementsByTagNameNS("*", tag).length
        }
    }

    @Test fun splitCutsSpineAndContentsAndKeepsResources() {
        val dir = tempDir()
        try {
            val src = makeEpub(dir, "src.epub", "Big Story", "Author", listOf(
                "OEBPS/text/ch1.xhtml" to "One",
                "OEBPS/text/ch2.xhtml" to "Two",
                "OEBPS/text/ch3.xhtml" to "Three"
            ))
            val outDir = File(dir, "parts")
            val parts = EpubMergeSplit.splitArchive(src, outDir, "Big Story", listOf(1, 2), "2020-01-01T00:00:00Z")
            assertEquals(3, parts.size)
            assertEquals("Big Story (Part 1 of 3)", parts[0].title)
            assertEquals("Big Story (Part 2 of 3)", parts[1].title)
            assertEquals("Big Story (Part 3 of 3)", parts[2].title)
            parts.forEachIndexed { i, part ->
                assertTrue(part.file.exists())
                ZipFile(part.file).use { zip ->
                    val mime = zip.getEntry("mimetype")
                    assertNotNull(mime)
                    assertEquals(ZipEntry.STORED, mime!!.method)
                    assertNotNull(zip.getEntry("OEBPS/images/pic.png"))
                    val doc = parseEntry(zip, "OEBPS/content.opf")
                    val refs = doc.getElementsByTagNameNS("*", "itemref")
                    assertEquals(1, refs.length)
                    assertEquals("ch${i + 1}", (refs.item(0) as Element).getAttribute("idref"))
                    assertEquals("Big Story (Part ${i + 1} of 3)", doc.getElementsByTagNameNS("*", "title").item(0).textContent)
                    val nav = parseEntry(zip, "OEBPS/nav.xhtml")
                    assertEquals(1, nav.getElementsByTagNameNS("*", "a").length)
                    val ncx = parseEntry(zip, "OEBPS/toc.ncx")
                    assertEquals(1, ncx.getElementsByTagNameNS("*", "navPoint").length)
                }
            }
            // Each part has a new identifier.
            val ids = parts.map { textOf(it.file, "OEBPS/content.opf", "identifier") }.toSet()
            assertEquals(3, ids.size)
        } finally { dir.deleteRecursively() }
    }

    @Test fun mergeCreatesOneBookWithBothSpinesAndNestedContents() {
        val dir = tempDir()
        try {
            val one = makeEpub(dir, "one.epub", "First Book", "Alice", listOf(
                "OEBPS/text/a1.xhtml" to "A one",
                "OEBPS/text/a2.xhtml" to "A two"
            ), withCover = true)
            val two = makeEpub(dir, "two.epub", "Second Book", "Bob", listOf(
                "OEBPS/text/b1.xhtml" to "B one",
                "OEBPS/text/b2.xhtml" to "B two"
            ))
            val out = File(dir, "merged.epub")
            val result = EpubMergeSplit.mergeArchives(
                listOf(
                    EpubMergeSplit.MergeInput(one, "First Book", "Alice", "en"),
                    EpubMergeSplit.MergeInput(two, "Second Book", "Bob", "en")
                ), out, "The Omnibus", "Alice; Bob", "en", "2020-01-01T00:00:00Z"
            )
            assertTrue(out.exists())
            assertEquals("The Omnibus", result.title)
            ZipFile(out).use { zip ->
                val mime = zip.getEntry("mimetype")
                assertNotNull(mime)
                assertEquals(ZipEntry.STORED, mime!!.method)
                assertNotNull(zip.getEntry("book-1/OEBPS/text/a1.xhtml"))
                assertNotNull(zip.getEntry("book-2/OEBPS/text/b2.xhtml"))
                assertNotNull(zip.getEntry("cover.jpg"))
                val doc = parseEntry(zip, "content.opf")
                assertEquals("The Omnibus", doc.getElementsByTagNameNS("*", "title").item(0).textContent)
                assertEquals(2, doc.getElementsByTagNameNS("*", "creator").length)
                val refs = doc.getElementsByTagNameNS("*", "itemref")
                assertEquals(4, refs.length)
                val items = doc.getElementsByTagNameNS("*", "item")
                val hrefs = (0 until items.length).map { (items.item(it) as Element).getAttribute("href") }.toSet()
                assertTrue(hrefs.contains("book-1/OEBPS/text/a1.xhtml"))
                assertTrue(hrefs.contains("book-2/OEBPS/text/b2.xhtml"))
                assertTrue(hrefs.contains("nav.xhtml"))
                assertTrue(hrefs.contains("toc.ncx"))
                assertTrue(hrefs.contains("cover.jpg"))
                val nav = parseEntry(zip, "nav.xhtml")
                assertEquals(4, nav.getElementsByTagNameNS("*", "a").length)
                val ncx = parseEntry(zip, "toc.ncx")
                assertEquals(4, ncx.getElementsByTagNameNS("*", "navPoint").length)
            }
            assertEquals("book-1/OEBPS/text/a1.xhtml", result.maps[0].mergedHref("text/a1.xhtml"))
            assertEquals("book-1/OEBPS/text/a1.xhtml", result.maps[0].mergedHref("OEBPS/text/a1.xhtml"))
            assertEquals("book-1/OEBPS/text/a1.xhtml#frag", result.maps[0].mergedHref("text/a1.xhtml#frag"))
            assertEquals("book-2/OEBPS/text/b2.xhtml", result.maps[1].mergedHref("text/b2.xhtml"))
            assertEquals(listOf("A one", "A two"), result.maps[0].chapterTitles.map { it.second })
            assertEquals(2, result.maps[0].chapterTitles.size)
        } finally { dir.deleteRecursively() }
    }
}
