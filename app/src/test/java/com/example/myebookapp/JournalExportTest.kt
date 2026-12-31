package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalExportTest {
    private fun book(
        id: Long,
        title: String,
        author: String,
        rating: Int = 0,
        notes: String? = null,
        opinion: String? = null,
        status: String = "NEW",
        progress: Double = 0.0
    ) = BookEntity(
        id = id,
        uriString = "content://test/$id",
        fileName = "$title.epub",
        format = "EPUB",
        fileSize = 1L,
        lastModified = 1L,
        title = title,
        author = author,
        publishingDate = "",
        publisher = "",
        language = "",
        coverPath = null,
        lastLocatorJson = null,
        progressPercent = progress,
        lastOpenedAt = 0L,
        metadataExtracted = true,
        readingStatus = status,
        rating = rating,
        journalNotes = notes,
        journalOpinion = opinion
    )

    @Test
    fun csvStartsWithHeaderAndCarriesRatingNotesAndQuotes() {
        val b = book(
            id = 1,
            title = "A, \"B\"",
            author = "Jane",
            rating = 4,
            notes = "First line\nSecond line",
            opinion = "A thoughtful opinion",
            status = "READING",
            progress = 0.5
        )
        val quotes = mapOf(
            1L to listOf(
                QuoteEntity(bookId = 1, text = "Hello, world", note = "my thought"),
                QuoteEntity(bookId = 1, text = "He said \"shh\"")
            )
        )
        val csv = JournalExport.journalCsv(listOf(b), quotes)
        val lines = csv.split("\r\n")
        assertEquals("Title,Author,Rating,Status,Progress %,Notes,Thoughts & opinions,Favorite quotes", lines[0])
        assertTrue(csv.contains("\"A, \"\"B\"\"\""))
        assertTrue(csv.contains("Jane,4,Reading · 50%,50,\"First line\nSecond line\",A thoughtful opinion,"))
        assertTrue(csv.contains("\"\u201CHello, world\u201D — note: my thought | \u201CHe said 'shh'\u201D\""))
    }

    @Test
    fun unratedBookLeavesRatingBlankAndQuotesEmpty() {
        val csv = JournalExport.journalCsv(listOf(book(id = 2, title = "Plain", author = "Ada")), emptyMap())
        assertTrue(csv.contains("Plain,Ada,,Unclassified,0,,," + "\r\n"))
    }
}