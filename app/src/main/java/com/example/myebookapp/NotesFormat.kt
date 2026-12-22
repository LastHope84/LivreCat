package com.example.myebookapp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Turns saved highlights, notes and bookmarks into Markdown documents.
 * Pure formatting so the exported text can be tested without Android.
 */
internal object NotesFormat {
    fun isoDate(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))

    fun todayIso(): String = isoDate(System.currentTimeMillis())

    private fun authorLine(author: String?): String {
        val clean = author?.trim().orEmpty()
        return if (clean.isNotBlank() && !clean.equals("Unknown", true)) "*by $clean*\n\n" else ""
    }

    private fun quoteGroups(quotes: List<QuoteEntity>): String {
        val groups = LinkedHashMap<String, MutableList<QuoteEntity>>()
        for (quote in quotes) {
            val label = quote.label?.trim()?.takeIf { it.isNotBlank() } ?: "Highlights"
            groups.getOrPut(label) { ArrayList() } += quote
        }
        val out = StringBuilder()
        for ((label, list) in groups) {
            out.append("### ").append(label).append("\n\n")
            for (quote in list) {
                val lines = quote.text.trim().lines()
                out.append(lines.joinToString("\n") { line -> "> ${line.trim()}" }).append("\n")
                quote.note?.trim()?.takeIf { it.isNotBlank() }?.let { note ->
                    val noteLines = note.lines().joinToString("\n") { line -> "> $line".trimEnd() }
                    out.append("\n**Note:**\n").append(noteLines).append("\n")
                }
                out.append("\n_").append(isoDate(quote.createdAt)).append("_\n\n")
            }
        }
        return out.toString().trimEnd() + "\n"
    }

    fun highlightsForBook(title: String, author: String, quotes: List<QuoteEntity>, exportedAt: String): String {
        val out = StringBuilder()
        out.append("# Highlights and notes — ").append(title.trim().ifBlank { "Untitled" }).append("\n\n")
        out.append(authorLine(author))
        out.append("_Exported ").append(exportedAt).append("_\n\n")
        if (quotes.isEmpty()) out.append("No saved highlights for this book.\n")
        else out.append(quoteGroups(quotes))
        return out.toString()
    }

    fun allHighlights(entries: List<Pair<BookEntity, List<QuoteEntity>>>, exportedAt: String): String {
        val out = StringBuilder("# Highlights and notes\n\n")
        out.append("_Exported ").append(exportedAt).append("_\n\n")
        val nonEmpty = entries.filter { it.second.isNotEmpty() }
        if (nonEmpty.isEmpty()) {
            out.append("No saved highlights yet.\n")
            return out.toString()
        }
        for ((book, quotes) in nonEmpty) {
            out.append("## ").append(book.title.trim().ifBlank { "Untitled" }).append("\n\n")
            out.append(authorLine(book.author))
            out.append(quoteGroups(quotes)).append("\n")
        }
        return out.toString().trimEnd() + "\n"
    }

    private fun bookmarkList(marks: List<BookmarkEntity>): String {
        if (marks.isEmpty()) return "No bookmarks for this book.\n"
        val out = StringBuilder()
        for (mark in marks) {
            val label = mark.label?.trim()?.takeIf { it.isNotBlank() } ?: "Bookmark"
            out.append("- **").append(label).append("** — ").append(isoDate(mark.createdAt)).append("\n")
        }
        return out.toString()
    }

    fun bookmarksForBook(book: BookEntity, bookmarks: List<BookmarkEntity>, exportedAt: String): String {
        val out = StringBuilder()
        out.append("# Bookmarks — ").append(book.title.trim().ifBlank { "Untitled" }).append("\n\n")
        out.append(authorLine(book.author))
        out.append("_Exported ").append(exportedAt).append("_\n\n")
        out.append(bookmarkList(bookmarks))
        return out.toString()
    }

    fun allBookmarks(entries: List<Pair<BookEntity, List<BookmarkEntity>>>, exportedAt: String): String {
        val out = StringBuilder("# Bookmarks\n\n")
        out.append("_Exported ").append(exportedAt).append("_\n\n")
        val nonEmpty = entries.filter { it.second.isNotEmpty() }
        if (nonEmpty.isEmpty()) {
            out.append("No bookmarks yet.\n")
            return out.toString()
        }
        for ((book, marks) in nonEmpty) {
            out.append("## ").append(book.title.trim().ifBlank { "Untitled" }).append("\n\n")
            out.append(authorLine(book.author))
            out.append(bookmarkList(marks)).append("\n")
        }
        return out.toString().trimEnd() + "\n"
    }

    /** All-bookmarks export from the joined rows that the global bookmarks sheet shows. */
    fun bookmarksFromRows(rows: List<BookmarkWithBook>, exportedAt: String): String {
        val out = StringBuilder("# Bookmarks\n\n")
        out.append("_Exported ").append(exportedAt).append("_\n\n")
        if (rows.isEmpty()) {
            out.append("No bookmarks yet.\n")
            return out.toString()
        }
        val grouped = LinkedHashMap<Long, Pair<String, MutableList<BookmarkWithBook>>>()
        for (row in rows) {
            val id = row.bookId
            val existing = grouped[id]
            if (existing == null) grouped[id] = row.bookTitle to mutableListOf(row)
            else existing.second += row
        }
        for ((_, pair) in grouped) {
            val (title, marks) = pair
            out.append("## ").append(title.trim().ifBlank { "Untitled" }).append("\n\n")
            for (mark in marks) {
                val label = mark.label?.trim()?.takeIf { it.isNotBlank() } ?: "Bookmark"
                out.append("- **").append(label).append("** — ").append(isoDate(mark.createdAt)).append("\n")
            }
            out.append("\n")
        }
        return out.toString().trimEnd() + "\n"
    }
}
