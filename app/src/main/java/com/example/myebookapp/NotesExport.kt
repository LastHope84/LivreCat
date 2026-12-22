package com.example.myebookapp

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Writing highlights, notes and bookmarks as Markdown files, keeping a visible
 * copy in Downloads/MyEbookApp and handing the file to Android's share sheet.
 */
internal object NotesExport {
    private fun safeName(raw: String): String {
        val cleaned = raw.map { ch -> if (ch.isLetterOrDigit() || ch in " -_.,()[]") ch else '_' }.joinToString("").trim()
        return cleaned.ifBlank { "notes" }.take(70)
    }

    private suspend fun writeExport(context: Context, suggestedName: String, content: String): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, suggestedName)
        file.writeText(content, Charsets.UTF_8)
        runCatching { ImportCopies.save(context, file) }
        file
    }

    private fun startShare(context: Context, file: File, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }

    suspend fun shareBookHighlights(context: Context, book: BookEntity, quotes: List<QuoteEntity>) {
        val content = NotesFormat.highlightsForBook(book.title, book.author, quotes, NotesFormat.todayIso())
        val file = writeExport(context, safeName("${book.title} - highlights") + ".md", content)
        withContext(Dispatchers.Main) { startShare(context, file, "Share highlights") }
    }

    suspend fun shareBookBookmarks(context: Context, book: BookEntity, bookmarks: List<BookmarkEntity>) {
        val content = NotesFormat.bookmarksForBook(book, bookmarks, NotesFormat.todayIso())
        val file = writeExport(context, safeName("${book.title} - bookmarks") + ".md", content)
        withContext(Dispatchers.Main) { startShare(context, file, "Share bookmarks") }
    }

    suspend fun shareAllHighlights(context: Context) {
        val content = withContext(Dispatchers.IO) {
            val dao = AppDatabase.getInstance(context).bookDao()
            val books = dao.getAllBooksOnce().sortedBy { it.title.lowercase(Locale.ROOT) }
            val quotesByBook = dao.getAllQuotesOnce().groupBy { it.bookId }
            val entries = books.mapNotNull { book ->
                quotesByBook[book.id]?.takeIf { it.isNotEmpty() }?.let { book to it }
            }
            NotesFormat.allHighlights(entries, NotesFormat.todayIso())
        }
        val file = writeExport(context, "all-highlights.md", content)
        withContext(Dispatchers.Main) { startShare(context, file, "Share highlights") }
    }

    suspend fun shareAllBookmarks(context: Context) {
        val content = withContext(Dispatchers.IO) {
            val dao = AppDatabase.getInstance(context).bookDao()
            val books = dao.getAllBooksOnce().sortedBy { it.title.lowercase(Locale.ROOT) }
            val marksByBook = dao.getAllBookmarksOnce().groupBy { it.bookId }
            val entries = books.mapNotNull { book ->
                marksByBook[book.id]?.takeIf { it.isNotEmpty() }?.let { book to it }
            }
            NotesFormat.allBookmarks(entries, NotesFormat.todayIso())
        }
        val file = writeExport(context, "all-bookmarks.md", content)
        withContext(Dispatchers.Main) { startShare(context, file, "Share bookmarks") }
    }

    suspend fun shareAllBookmarksFromRows(context: Context, rows: List<BookmarkWithBook>) {
        val content = NotesFormat.bookmarksFromRows(rows, NotesFormat.todayIso())
        val file = writeExport(context, "all-bookmarks.md", content)
        withContext(Dispatchers.Main) { startShare(context, file, "Share bookmarks") }
    }
}
