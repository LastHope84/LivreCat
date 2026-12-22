package com.example.myebookapp

import org.junit.Assert.assertTrue
import org.junit.Test

class NotesFormatTest {
    private val book = BookEntity(
        id = 7, uriString = "content://book", fileName = "book.epub", format = "EPUB",
        fileSize = 1, lastModified = 0, title = "My Book", author = "Alice",
        publishingDate = "Unknown", publisher = "Unknown", language = "en",
        coverPath = null, lastLocatorJson = null, progressPercent = 0.0, lastOpenedAt = 0,
        metadataExtracted = true
    )

    private val quote = QuoteEntity(
        id = 1, bookId = 7, text = "First line\nsecond line", label = "Chapter 1",
        note = "A thought", highlightColor = "GREEN", createdAt = 1_700_000_000_000
    )
    private val quote2 = QuoteEntity(
        id = 2, bookId = 7, text = "Other passage", label = "Chapter 1", createdAt = 1_700_100_000_000
    )
    private val mark1 = BookmarkEntity(id = 1, bookId = 7, label = "Chapter 1", createdAt = 1_700_000_000_000)
    private val mark2 = BookmarkEntity(id = 2, bookId = 7, label = null, createdAt = 1_700_100_000_000)

    @Test fun bookHighlightsIncludeNotesAndDates() {
        val md = NotesFormat.highlightsForBook("My Book", "Alice", listOf(quote, quote2), "2026-12-22")
        assertTrue(md.startsWith("# Highlights and notes — My Book"))
        assertTrue(md.contains("*by Alice*"))
        assertTrue(md.contains("### Chapter 1"))
        assertTrue(md.contains("> First line\n> second line"))
        assertTrue(md.contains("**Note:**\n> A thought"))
        assertTrue(md.contains("> Other passage"))
        assertTrue(md.contains("_Exported 2026-12-22_"))
        assertTrue(md.contains("2023-11-14"))
    }

    @Test fun emptyHighlightsSaySo() {
        val md = NotesFormat.highlightsForBook("My Book", "Unknown", emptyList(), "2026-12-22")
        assertTrue(md.contains("No saved highlights for this book."))
    }

    @Test fun allHighlightsGroupByBook() {
        val md = NotesFormat.allHighlights(listOf(book to listOf(quote)), "2026-12-22")
        assertTrue(md.startsWith("# Highlights and notes"))
        assertTrue(md.contains("## My Book"))
        assertTrue(md.contains("*by Alice*"))
        assertTrue(md.contains("### Chapter 1"))
    }

    @Test fun bookmarksMarkdown() {
        val md = NotesFormat.bookmarksForBook(book, listOf(mark1, mark2), "2026-12-22")
        assertTrue(md.startsWith("# Bookmarks — My Book"))
        assertTrue(md.contains("- **Chapter 1** — 2023-11-14"))
        assertTrue(md.contains("- **Bookmark** — "))
        val all = NotesFormat.allBookmarks(listOf(book to listOf(mark1)), "2026-12-22")
        assertTrue(all.contains("## My Book"))
    }

    @Test fun bookmarksFromRowsGroupByBookId() {
        val rows = listOf(
            BookmarkWithBook(1, 7, "My Book", null, null, "Chapter 1", 1_700_000_000_000),
            BookmarkWithBook(2, 7, "My Book", null, null, "Chapter 2", 1_700_100_000_000),
            BookmarkWithBook(3, 8, "Other", null, null, null, 1_700_200_000_000)
        )
        val md = NotesFormat.bookmarksFromRows(rows, "2026-12-22")
        assertTrue(md.contains("## My Book"))
        assertTrue(md.contains("- **Chapter 1** — "))
        assertTrue(md.contains("- **Chapter 2** — "))
        assertTrue(md.contains("## Other"))
    }
}
