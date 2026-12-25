package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookBundleTest {
    @Test fun findsEpubEntriesAndSkipsJunk() {
        val names = listOf(
            "book1.epub",
            "sub/Book2.EPUB",
            "__MACOSX/._book1.epub",
            ".hidden/book.epub",
            "notes.txt",
            "cover.jpg",
            "readme.epub.bak"
        )
        assertEquals(listOf("book1.epub", "sub/Book2.EPUB"), BookBundle.epubEntries(names))
    }

    @Test fun rejectsTraversalAndHiddenPaths() {
        assertTrue(BookBundle.safeRelativeParts("../evil.epub").isEmpty())
        assertTrue(BookBundle.safeRelativeParts("a/../../evil.epub").isEmpty())
        assertTrue(BookBundle.safeRelativeParts("__MACOSX/._x.epub").isEmpty())
        assertTrue(BookBundle.safeRelativeParts(".hidden/x.epub").isEmpty())
        assertEquals(listOf("series", "a_b.epub"), BookBundle.safeRelativeParts("series/a:b.epub"))
    }

    @Test fun shelfAndFolderNamesAreSafe() {
        assertEquals("My Books", BookBundle.shelfName("My Books.zip"))
        assertEquals("Imported archive", BookBundle.shelfName(".zip"))
        assertEquals("a_b", BookBundle.folderName("a:b.zip"))
        assertEquals("Imported archive", BookBundle.folderName(".zip"))
    }

    @Test fun duplicateDownloadNamesFindTheSameShelf() {
        assertEquals("Archive", BookBundle.baseShelfName("Archive (1)"))
        assertEquals("Archive", BookBundle.baseShelfName("Archive (12)"))
        assertEquals("Archive (Special)", BookBundle.baseShelfName("Archive (Special)"))
        assertEquals("Archive", BookBundle.folderName("Archive (1).zip").let { BookBundle.baseShelfName(it) })
        assertEquals("Archive", BookBundle.folderForShelf("Archive"))
    }

    @Test fun downloadsCopyKeepsNestedFoldersUnderArchiveFolder() {
        assertEquals(listOf("Archive"), BookBundle.downloadsFolder("Archive", listOf("book.epub")))
        assertEquals(
            listOf("Archive", "series", "deep"),
            BookBundle.downloadsFolder("Archive", listOf("series", "deep", "book.epub"))
        )
    }
}
