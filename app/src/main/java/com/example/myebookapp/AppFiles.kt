package com.example.myebookapp

import android.content.Context
import android.net.Uri
import java.io.File

/** Files the app owns can be deleted; files in the user's folders are never touched. */
object AppFiles {
    fun isAppOwned(context: Context, uriString: String): Boolean {
        val uri = Uri.parse(uriString)
        if (uri.scheme != "file") return false
        val path = uri.path ?: return false
        return ownedRoots(context).any { root ->
            path.startsWith(root.absolutePath + File.separator)
        }
    }

    /**
     * Copies a book's cover to a journal-specific file before the book leaves
     * the library, so the journal page keeps its cover independently.
     */
    fun preserveJournalCover(context: Context, book: BookEntity): String? {
        val src = book.coverPath?.takeIf { it.isNotBlank() }?.let(::File) ?: return null
        if (!src.exists()) return null
        val dir = File(context.filesDir, "covers").apply { mkdirs() }
        val ext = src.extension.ifBlank { "jpg" }
        val dst = File(dir, "journal-${book.id}.$ext")
        if (src.absolutePath == dst.absolutePath) return dst.absolutePath
        return runCatching {
            src.copyTo(dst, overwrite = true)
            dst.absolutePath
        }.getOrNull()
    }

    fun delete(context: Context, book: BookEntity, keepCover: Boolean = false): Boolean {
        if (!isAppOwned(context, book.uriString)) return false
        val path = Uri.parse(book.uriString).path ?: return false
        val file = File(path)
        if (file.exists() && !file.delete()) return false
        if (!keepCover) book.coverPath?.let { runCatching { File(it).delete() } }
        book.exportCoverPath?.let { runCatching { File(it).delete() } }
        return true
    }

    private fun ownedRoots(context: Context) = listOf(
        File(context.filesDir, "imports"),
        File(context.filesDir, "converted_epubs"),
        File(context.filesDir, "created_epubs")
    )
}
