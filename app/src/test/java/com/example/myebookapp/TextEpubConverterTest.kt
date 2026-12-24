package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

class TextEpubConverterTest {
    private fun withEpub(bytes: ByteArray, block: (ZipFile) -> Unit) {
        val file = Files.createTempFile("converted", ".epub").toFile()
        try {
            file.writeBytes(bytes)
            ZipFile(file).use(block)
        } finally { file.delete() }
    }

    private fun parse(zip: ZipFile, name: String) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(zip.getInputStream(zip.getEntry(name)).readBytes().inputStream())

    private fun texts(zip: ZipFile, name: String): String =
        parse(zip, name).documentElement.textContent

    @Test fun txtBecomesEpubWithChaptersAndEscapedText() {
        val text = "CHAPTER 1\n\nHello & <world>\n\nSecond paragraph.\n\nCHAPTER 2\n\nGoodbye."
        val epub = TextEpubConverter.convertTxt(text.toByteArray(Charsets.UTF_8), "my story.txt")
        withEpub(epub) { zip ->
            val mime = zip.getEntry("mimetype")
            assertNotNull(mime)
            assertEquals(ZipEntry.STORED, mime!!.method)
            val opf = parse(zip, "OEBPS/content.opf")
            val refs = opf.getElementsByTagNameNS("*", "itemref")
            assertEquals(2, refs.length)
            assertEquals("my story", opf.getElementsByTagNameNS("*", "title").item(0).textContent)
            val nav = parse(zip, "OEBPS/nav.xhtml")
            val anchors = nav.getElementsByTagNameNS("*", "a")
            assertEquals(2, anchors.length)
            assertEquals("CHAPTER 1", (anchors.item(0) as Element).textContent)
            val ch1 = texts(zip, "OEBPS/chapter1.xhtml")
            assertTrue(ch1.contains("Hello & <world>"))
            assertTrue(texts(zip, "OEBPS/chapter2.xhtml").contains("Goodbye."))
        }
    }

    @Test fun txtLineBreaksUseParagraphBlocksNotBrElements() {
        // WebView selection glitches across <br>; converted TXT keeps each line
        // as its own block so selecting text stays steady.
        val text = "CHAPTER 1\n\nFirst line here.\nSecond line here.\n\nSecond paragraph."
        val epub = TextEpubConverter.convertTxt(text.toByteArray(Charsets.UTF_8), "lines.txt")
        withEpub(epub) { zip ->
            val raw = zip.getInputStream(zip.getEntry("OEBPS/chapter1.xhtml")).readBytes().toString(Charsets.UTF_8)
            assertTrue(!raw.contains("<br"))
            assertTrue(raw.contains("<p class=\"line\">First line here.</p>"))
            assertTrue(raw.contains("<p class=\"line end\">Second line here.</p>"))
            assertTrue(raw.contains("<p>Second paragraph.</p>"))
            val all = texts(zip, "OEBPS/chapter1.xhtml")
            assertTrue(all.contains("First line here."))
            assertTrue(all.contains("Second line here."))
            assertTrue(all.contains("Second paragraph."))
        }
    }

    @Test fun htmlIsCleanedAndSplitIntoChapters() {
        val html = """<html lang="it"><head><title>My Page</title><meta name="author" content="Jane Doe"></head>
<body><h1>One</h1><p>Hello <b>bold</b><br>line &nbsp; end</p><script>bad()</script><img src="x.png">
<h1>Two</h1><p>More text</p></body></html>"""
        val epub = TextEpubConverter.convertHtml(html.toByteArray(Charsets.UTF_8), "page.html")
        withEpub(epub) { zip ->
            val opf = parse(zip, "OEBPS/content.opf")
            assertEquals("My Page", opf.getElementsByTagNameNS("*", "title").item(0).textContent)
            assertEquals("Jane Doe", opf.getElementsByTagNameNS("*", "creator").item(0).textContent)
            assertEquals("it", opf.getElementsByTagNameNS("*", "language").item(0).textContent)
            assertEquals(2, opf.getElementsByTagNameNS("*", "itemref").length)
            val ch1 = parse(zip, "OEBPS/chapter1.xhtml")
            assertTrue(ch1.documentElement.textContent.contains("Hello bold"))
            val raw = zip.getInputStream(zip.getEntry("OEBPS/chapter1.xhtml")).readBytes().toString(Charsets.UTF_8)
            assertTrue(raw.contains("<b>bold</b>") || raw.contains("<b>") && raw.contains("</b>"))
            assertTrue(!raw.contains("bad()") && !raw.contains("<img"))
            assertEquals("Two", (parse(zip, "OEBPS/nav.xhtml").getElementsByTagNameNS("*", "a").item(1) as Element).textContent)
        }
    }

    @Test fun fb2CarriesMetadataChaptersAndCover() {
        val fb2 = """<?xml version="1.0" encoding="UTF-8"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
<description><title-info>
<book-title>Test FB2</book-title>
<author><first-name>Ivan</first-name><last-name>Petrov</last-name></author>
<lang>ru</lang>
<coverpage><image l:href="#cover.jpg"/></coverpage>
</title-info></description>
<body>
<section><title><p>First</p></title><p>Hello <emphasis>world</emphasis></p><empty-line/></section>
<section><title><p>Second</p></title><p>Bye</p></section>
</body>
<binary id="cover.jpg" content-type="image/jpeg">AQIDBA==</binary>
</FictionBook>"""
        val epub = TextEpubConverter.convertFb2(fb2.toByteArray(Charsets.UTF_8), "book.fb2")
        withEpub(epub) { zip ->
            val opf = parse(zip, "OEBPS/content.opf")
            assertEquals("Test FB2", opf.getElementsByTagNameNS("*", "title").item(0).textContent)
            assertEquals("Ivan Petrov", opf.getElementsByTagNameNS("*", "creator").item(0).textContent)
            assertEquals("ru", opf.getElementsByTagNameNS("*", "language").item(0).textContent)
            assertEquals(2, opf.getElementsByTagNameNS("*", "itemref").length)
            val cover = zip.getEntry("OEBPS/cover.jpg")
            assertNotNull(cover)
            assertEquals(listOf<Byte>(1, 2, 3, 4), zip.getInputStream(cover).readBytes().toList())
            val ch1 = texts(zip, "OEBPS/chapter1.xhtml")
            assertTrue(ch1.contains("Hello world"))
            val raw = zip.getInputStream(zip.getEntry("OEBPS/chapter1.xhtml")).readBytes().toString(Charsets.UTF_8)
            assertTrue(raw.contains("<em>world</em>"))
            assertEquals("Second", (parse(zip, "OEBPS/nav.xhtml").getElementsByTagNameNS("*", "a").item(1) as Element).textContent)
        }
    }

    @Test fun supportsTheTextFormats() {
        for (ext in listOf("txt", "TXT", "text", "html", "htm", "xhtml", "fb2",
            "docx", "DOCX", "doc", "rtf", "RTF", "odt", "ODT")) {
            assertTrue(ext, TextEpubConverter.supports(ext))
        }
        assertTrue(!TextEpubConverter.supports("epub") && !TextEpubConverter.supports("xls"))
    }
}
