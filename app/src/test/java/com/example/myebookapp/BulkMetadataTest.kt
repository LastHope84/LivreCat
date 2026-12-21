package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BulkMetadataTest {
    private fun book() = BookEntity(
        uriString = "content://test/book", fileName = "book.epub", format = "EPUB",
        fileSize = 10, lastModified = 0, title = "Old Title", author = "Old Author",
        publishingDate = "2020", publisher = "Publisher", language = "en",
        coverPath = null, lastLocatorJson = null, progressPercent = 0.0, lastOpenedAt = 0,
        metadataExtracted = true, series = "Old Series", seriesIndex = 1.0, tags = "old; tag"
    )

    @Test fun nothingTickedLeavesTheBookAlone() {
        val original = book()
        assertEquals(original, BulkMetadataChanges().apply(original))
        assertEquals(false, BulkMetadataChanges().hasAnyChange)
    }

    @Test fun onlyTickedFieldsChange() {
        val changes = BulkMetadataChanges(
            changeSeries = true, series = "  New Series  ",
            changeSeriesIndex = true, seriesIndex = "2.5"
        )
        val out = changes.apply(book())
        assertEquals("New Series", out.series)
        assertEquals(2.5, out.seriesIndex ?: -1.0, 0.0)
        assertEquals("Old Title", out.title)
        assertEquals("Old Author", out.author)
        assertEquals("old; tag", out.tags)
        assertEquals("en", out.language)
    }

    @Test fun blanksClearOptionalFields() {
        val changes = BulkMetadataChanges(
            changeSeries = true, series = "   ",
            changeSeriesIndex = true, seriesIndex = "",
            changeTags = true, tags = ""
        )
        val out = changes.apply(book())
        assertNull(out.series)
        assertNull(out.seriesIndex)
        assertNull(out.tags)
    }

    @Test fun titleAndAuthorAreTrimmedAndLanguageChanges() {
        val changes = BulkMetadataChanges(
            changeTitle = true, title = "  New Title ",
            changeAuthor = true, author = " New Author ",
            changeLanguage = true, language = " it "
        )
        val out = changes.apply(book())
        assertEquals("New Title", out.title)
        assertEquals("New Author", out.author)
        assertEquals("it", out.language)
    }
}
