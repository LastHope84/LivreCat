package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.zip.ZipFile

class BookCreatorTest {
    private fun withEpub(bytes: ByteArray, block: (ZipFile) -> Unit) {
        val file = Files.createTempFile("created", ".epub").toFile()
        try {
            file.writeBytes(bytes)
            ZipFile(file).use(block)
        } finally {
            file.delete()
        }
    }

    @Test fun validationNeedsATitleAndText() {
        val base = BookCreator.DraftBook("Title", "Ada", "en", listOf(BookCreator.DraftChapter("One", "Hello")))
        assertNull(BookCreator.validate(base))
        assertNotNull(BookCreator.validate(base.copy(title = "  ")))
        assertNotNull(BookCreator.validate(base.copy(chapters = emptyList())))
        assertNotNull(BookCreator.validate(base.copy(chapters = listOf(BookCreator.DraftChapter("One", "   ")))))
        assertNotNull(BookCreator.validate(base.copy(stylesheet = "p { color: red")))
    }

    @Test fun markdownBecomesSafeFormattedHtml() {
        val body = """
            # Heading

            A **bold** word and an *italic* one with <script>alert(1)</script>.

            > A quoted line

            - one
            - two

            1. first
            2. second
        """.trimIndent()
        val html = BookCreator.markdownToHtml(body)
        assertTrue(html.contains("<h2>Heading</h2>"))
        assertTrue(html.contains("<strong>bold</strong>"))
        assertTrue(html.contains("<em>italic</em>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertTrue(!html.contains("<script>"))
        assertTrue(html.contains("<blockquote><p>A quoted line</p></blockquote>"))
        assertTrue(html.contains("<ul>"))
        assertTrue(html.contains("<li>one</li>"))
        assertTrue(html.contains("<ol>"))
        assertTrue(html.contains("<li>second</li>"))
        assertTrue(!html.contains("<br"))
    }

    @Test fun buildCreatesRealEpubWithChaptersCoverAndCss() {
        val cover = byteArrayOf(1, 2, 3, 4)
        val css = "p { margin: 0 0 1em; }\n"
        val draft = BookCreator.DraftBook(
            title = "My New Book",
            author = "Rhea",
            language = "it",
            chapters = listOf(
                BookCreator.DraftChapter("First", "Hello **world**."),
                BookCreator.DraftChapter("Second", "Goodbye.")
            ),
            coverBytes = cover,
            coverMediaType = "image/jpeg",
            coverExtension = "jpg",
            stylesheet = css
        )
        val bytes = BookCreator.buildEpub(draft)
        withEpub(bytes) { zip ->
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).readBytes().toString(Charsets.UTF_8)
            assertTrue(opf.contains("<dc:title>My New Book</dc:title>"))
            assertTrue(opf.contains("<dc:creator>Rhea</dc:creator>"))
            assertTrue(opf.contains("<dc:language>it</dc:language>"))
            assertEquals(2, opf.split("<itemref").size - 1)
            val ch1 = zip.getInputStream(zip.getEntry("OEBPS/chapter1.xhtml")).readBytes().toString(Charsets.UTF_8)
            assertTrue(ch1.contains("<h1>First</h1>"))
            assertTrue(ch1.contains("<p>Hello <strong>world</strong>.</p>"))
            assertNotNull(zip.getEntry("OEBPS/cover.jpg"))
            assertEquals(cover.toList(), zip.getInputStream(zip.getEntry("OEBPS/cover.jpg")).readBytes().toList())
            val style = zip.getInputStream(zip.getEntry("OEBPS/style.css")).readBytes().toString(Charsets.UTF_8)
            assertEquals(css, style)
            assertNotNull(zip.getEntry("OEBPS/nav.xhtml"))
        }
    }

    @Test fun defaultCssIsUsedWhenNoStylesheetIsGiven() {
        val draft = BookCreator.DraftBook("Book", "", "en", listOf(BookCreator.DraftChapter("One", "Text")))
        withEpub(BookCreator.buildEpub(draft)) { zip ->
            val style = zip.getInputStream(zip.getEntry("OEBPS/style.css")).readBytes().toString(Charsets.UTF_8)
            assertEquals(BookCreator.DEFAULT_CSS, style)
        }
    }

    @Test fun createdBooksUseTheCreatedShelfAndDownloadsFolder() {
        assertEquals("CREATED", BookCreator.SOURCE_FORMAT)
        assertEquals("Created", BookCreator.DOWNLOADS_FOLDER)
    }
}
