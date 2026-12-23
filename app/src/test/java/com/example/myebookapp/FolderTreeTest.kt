package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderTreeTest {
    @Test fun pathStyleDocumentIdsRespectFolderBoundaries() {
        assertTrue(FolderTree.isInside("primary:Download/TestLibrary", "primary:Download/TestLibrary"))
        assertTrue(FolderTree.isInside("primary:Download/TestLibrary", "primary:Download/TestLibrary/Sub/a.epub"))
        assertFalse(FolderTree.isInside("primary:Download/TestLibrary", "primary:Download/TestLibrary2/a.epub"))
        assertFalse(FolderTree.isInside("primary:Download/TestLibrary", "primary:Other/TestLibrary/a.epub"))
    }

    @Test fun storageRootContainsEveryPathOnTheSameVolume() {
        assertTrue(FolderTree.isInside("primary:", "primary:Download/TestLibrary/a.epub"))
        assertFalse(FolderTree.isInside("primary:", "secondary:Download/a.epub"))
    }

    @Test fun opaqueIdsOnlyMatchWhenEqual() {
        assertTrue(FolderTree.isInside("1234", "1234"))
        assertFalse(FolderTree.isInside("1234", "12345"))
    }

    @Test fun identityNeedsBothParts() {
        assertEquals("auth|doc", FolderTree.identity("auth", "doc"))
        assertNull(FolderTree.identity(null, "doc"))
        assertNull(FolderTree.identity("auth", ""))
    }
}
