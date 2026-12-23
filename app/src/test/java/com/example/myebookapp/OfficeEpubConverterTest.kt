package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

class OfficeEpubConverterTest {
    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun withEpub(bytes: ByteArray, block: (ZipFile) -> Unit) {
        val file = Files.createTempFile("office-converted", ".epub").toFile()
        try {
            file.writeBytes(bytes)
            ZipFile(file).use(block)
        } finally {
            file.delete()
        }
    }

    private fun parse(zip: ZipFile, name: String) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(zip.getInputStream(zip.getEntry(name)).readBytes().inputStream())

    private fun raw(zip: ZipFile, name: String): String =
        zip.getInputStream(zip.getEntry(name)).readBytes().toString(Charsets.UTF_8)

    @Test fun docxKeepsMetadataHeadingsFormattingTableAndImage() {
        val document = """<?xml version="1.0" encoding="UTF-8"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
 xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
 xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
 xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing">
<w:body>
<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>First Chapter</w:t></w:r></w:p>
<w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Bold</w:t></w:r><w:r><w:t> plain</w:t></w:r>
<w:r><w:drawing><wp:inline><a:graphic><a:graphicData><pic:pic xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:blipFill><a:blip r:embed="rId1"/></pic:blipFill></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>
<w:tbl><w:tr><w:tc><w:p><w:r><w:t>Cell</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Second Chapter</w:t></w:r></w:p>
<w:p><w:r><w:t>End</w:t></w:r></w:p>
</w:body></w:document>"""
        val styles = """<?xml version="1.0" encoding="UTF-8"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/></w:style>
</w:styles>"""
        val rels = """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/pic.png"/>
</Relationships>"""
        val core = """<?xml version="1.0" encoding="UTF-8"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
 xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:title>Test DOCX</dc:title><dc:creator>Jane Doe</dc:creator><dc:language>it-IT</dc:language>
</cp:coreProperties>"""
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val bytes = zipOf(
            "word/document.xml" to document.toByteArray(),
            "word/styles.xml" to styles.toByteArray(),
            "word/_rels/document.xml.rels" to rels.toByteArray(),
            "word/media/pic.png" to png,
            "docProps/core.xml" to core.toByteArray()
        )
        val epub = TextEpubConverter.convertBytes("docx", bytes, "my book.docx")
        withEpub(epub) { zip ->
            val opf = parse(zip, "OEBPS/content.opf")
            assertEquals("Test DOCX", opf.getElementsByTagNameNS("*", "title").item(0).textContent)
            assertEquals("Jane Doe", opf.getElementsByTagNameNS("*", "creator").item(0).textContent)
            assertEquals("it", opf.getElementsByTagNameNS("*", "language").item(0).textContent)
            assertEquals(2, opf.getElementsByTagNameNS("*", "itemref").length)
            val nav = parse(zip, "OEBPS/nav.xhtml").getElementsByTagNameNS("*", "a")
            assertEquals("First Chapter", (nav.item(0) as Element).textContent)
            assertEquals("Second Chapter", (nav.item(1) as Element).textContent)
            val ch1 = raw(zip, "OEBPS/chapter1.xhtml")
            assertTrue(ch1.contains("<strong>Bold</strong>"))
            assertTrue(ch1.contains("<img src=\"images/docx-1.png\""))
            assertTrue(ch1.contains("<table>"))
            assertTrue(ch1.contains("Cell"))
            assertTrue(raw(zip, "OEBPS/chapter2.xhtml").contains("End"))
            val image = zip.getEntry("OEBPS/images/docx-1.png")
            assertNotNull(image)
            assertEquals(png.toList(), zip.getInputStream(image).readBytes().toList())
        }
    }

    @Test fun odtKeepsMetadataHeadingsSpansListsTablesAndImage() {
        val content = """<?xml version="1.0" encoding="UTF-8"?>
<office:document-content
 xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
 xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
 xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
 xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0"
 xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
 xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
 xmlns:xlink="http://www.w3.org/1999/xlink">
<office:automatic-styles>
<style:style style:name="Strong" style:family="text"><style:text-properties fo:font-weight="bold"/></style:style>
</office:automatic-styles>
<office:body><office:text>
<text:h text:outline-level="1">One</text:h>
<text:p>Hello <text:span text:style-name="Strong">bold</text:span><text:s text:c="2"/>end</text:p>
<text:list><text:list-item><text:p>Item</text:p></text:list-item></text:list>
<table:table><table:table-row><table:table-cell><text:p>Cell</text:p></table:table-cell></table:table-row></table:table>
<text:p><draw:frame><draw:image xlink:href="Pictures/odt.png"/></draw:frame></text:p>
<text:h text:outline-level="1">Two</text:h>
<text:p>Bye</text:p>
</office:text></office:body></office:document-content>"""
        val meta = """<?xml version="1.0" encoding="UTF-8"?>
<office:document-meta xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
 xmlns:dc="http://purl.org/dc/elements/1.1/"
 xmlns:meta="urn:oasis:names:tc:opendocument:xmlns:meta:1.0">
<office:meta><dc:title>Test ODT</dc:title><meta:initial-creator>Marco</meta:initial-creator><dc:language>it</dc:language></office:meta>
</office:document-meta>"""
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 5, 6, 7, 8)
        val bytes = zipOf(
            "mimetype" to "application/vnd.oasis.opendocument.text".toByteArray(),
            "content.xml" to content.toByteArray(),
            "meta.xml" to meta.toByteArray(),
            "Pictures/odt.png" to png
        )
        val epub = TextEpubConverter.convertBytes("odt", bytes, "open doc.odt")
        withEpub(epub) { zip ->
            val opf = parse(zip, "OEBPS/content.opf")
            assertEquals("Test ODT", opf.getElementsByTagNameNS("*", "title").item(0).textContent)
            assertEquals("Marco", opf.getElementsByTagNameNS("*", "creator").item(0).textContent)
            assertEquals("it", opf.getElementsByTagNameNS("*", "language").item(0).textContent)
            assertEquals(2, opf.getElementsByTagNameNS("*", "itemref").length)
            val nav = parse(zip, "OEBPS/nav.xhtml").getElementsByTagNameNS("*", "a")
            assertEquals("One", (nav.item(0) as Element).textContent)
            assertEquals("Two", (nav.item(1) as Element).textContent)
            val ch1 = raw(zip, "OEBPS/chapter1.xhtml")
            assertTrue(ch1.contains("<strong>bold</strong>"))
            assertTrue(ch1.contains("•&#160;Item"))
            assertTrue(ch1.contains("<table>") && ch1.contains("Cell"))
            assertTrue(ch1.contains("<img src=\"images/odt-1.png\""))
            assertTrue(raw(zip, "OEBPS/chapter2.xhtml").contains("Bye"))
            assertNotNull(zip.getEntry("OEBPS/images/odt-1.png"))
        }
    }

    @Test fun rtfKeepsInfoHeadingsFormattingAndAccents() {
        val rtf = """{\rtf1\ansi\ansicpg1252\deff0{\info{\title RTF Story}{\author Rita}}
{\fonttbl{\f0 Arial;}}
{\stylesheet{\s1\outlinelevel0 Heading 1;}}
\pard\s1 First RTF\par
\pard Hello \b bold\b0 \i italic\i0 and caf\'e9, \u8364?20.\par
\pard\s1 Second RTF\par
\pard End.\par
}"""
        val epub = TextEpubConverter.convertBytes("rtf", rtf.toByteArray(Charsets.ISO_8859_1), "story.rtf")
        withEpub(epub) { zip ->
            val opf = parse(zip, "OEBPS/content.opf")
            assertEquals("RTF Story", opf.getElementsByTagNameNS("*", "title").item(0).textContent)
            assertEquals("Rita", opf.getElementsByTagNameNS("*", "creator").item(0).textContent)
            assertEquals(2, opf.getElementsByTagNameNS("*", "itemref").length)
            val nav = parse(zip, "OEBPS/nav.xhtml").getElementsByTagNameNS("*", "a")
            assertEquals("First RTF", (nav.item(0) as Element).textContent)
            assertEquals("Second RTF", (nav.item(1) as Element).textContent)
            val ch1 = raw(zip, "OEBPS/chapter1.xhtml")
            assertTrue(ch1.contains("<strong>bold</strong>"))
            assertTrue(ch1.contains("<em>italic</em>"))
            assertTrue(ch1.contains("café"))
            assertTrue(ch1.contains("€20"))
            assertTrue(raw(zip, "OEBPS/chapter2.xhtml").contains("End."))
        }
    }

    @Test fun docReadsWord97CompoundFileText() {
        val text = "Hello DOC\rWorld\r"
        val word = ByteArray(4096)
        val table = ByteArray(4096)
        fun put16(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = (value and 0xFF).toByte()
            buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        }
        fun put32(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = (value and 0xFF).toByte()
            buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
            buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
            buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
        }
        // WordDocument FIB: Word 97 magic, flags selecting 1Table, CLX pointer.
        put16(word, 0, 0xA5EC)
        put16(word, 2, 0x00C1)
        put16(word, 10, 0x0200)
        put32(word, 418, 16)
        put32(word, 422, 21)
        val textBytes = text.toByteArray(Charsets.UTF_16LE)
        System.arraycopy(textBytes, 0, word, 1024, textBytes.size)
        // CLX at table offset 16: Pcdt (0x02), lcb = 4*(1+1) + 8*1 = 16, CPs [0, 16], PCD fc=1024.
        table[16] = 0x02
        put32(table, 17, 16)
        put32(table, 21, 0)
        put32(table, 25, text.length)
        put32(table, 31, 1024)
        put16(table, 33, 0)
        put16(table, 35, 0)

        val cf = ByteArray(512 + 18 * 512)
        // Header
        val signature = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        System.arraycopy(signature, 0, cf, 0, 8)
        put16(cf, 28, 0xFFFE)
        put16(cf, 30, 9)
        put16(cf, 32, 6)
        put32(cf, 44, 1)
        put32(cf, 48, 1)
        put32(cf, 56, 4096)
        put32(cf, 60, -2)
        put32(cf, 64, 0)
        put32(cf, 68, -2)
        put32(cf, 72, 0)
        put32(cf, 76, 0)
        for (i in 1 until 109) put32(cf, 76 + i * 4, -1)
        // FAT sector 0
        val fatOffset = 512
        for (i in 0 until 128) put32(cf, fatOffset + i * 4, -1)
        put32(cf, fatOffset + 0 * 4, -3)
        put32(cf, fatOffset + 1 * 4, -2)
        for (s in 2..8) put32(cf, fatOffset + s * 4, s + 1)
        put32(cf, fatOffset + 9 * 4, -2)
        for (s in 10..16) put32(cf, fatOffset + s * 4, s + 1)
        put32(cf, fatOffset + 17 * 4, -2)
        // Directory sector 1
        fun putDirEntry(index: Int, name: String, type: Int, start: Int, size: Int) {
            val base = 512 + 512 /* sector 1 */ + index * 128
            val nameBytes = (name + "\u0000").toByteArray(Charsets.UTF_16LE)
            System.arraycopy(nameBytes, 0, cf, base, nameBytes.size)
            put16(cf, base + 64, nameBytes.size)
            cf[base + 66] = type.toByte()
            put32(cf, base + 116, start)
            put32(cf, base + 120, size)
        }
        putDirEntry(0, "Root Entry", 5, -2, 0)
        putDirEntry(1, "WordDocument", 2, 2, 4096)
        putDirEntry(2, "1Table", 2, 10, 4096)
        System.arraycopy(word, 0, cf, 512 + 2 * 512, word.size)
        System.arraycopy(table, 0, cf, 512 + 10 * 512, table.size)

        val epub = TextEpubConverter.convertBytes("doc", cf, "old doc.doc")
        withEpub(epub) { zip ->
            val opf = parse(zip, "OEBPS/content.opf")
            assertEquals("old doc", opf.getElementsByTagNameNS("*", "title").item(0).textContent)
            assertEquals(1, opf.getElementsByTagNameNS("*", "itemref").length)
            val ch1 = raw(zip, "OEBPS/chapter1.xhtml")
            assertTrue(ch1.contains("Hello DOC"))
            assertTrue(ch1.contains("World"))
        }
    }
}
