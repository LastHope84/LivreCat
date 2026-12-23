"""Guardrails for removing overlapping folders: removing a folder removes everything inside."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
SCANNER = (SRC / 'LibraryScanner.kt').read_text()
DAO = (SRC / 'BookDatabase.kt').read_text()
TREE = (SRC / 'FolderTree.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
CHANGELOG = (ROOT / 'CHANGELOG.md').read_text()


class FolderRemovalTest(unittest.TestCase):
    def test_removal_walks_whole_tree_and_matches_stored_documents(self):
        for token in ('private fun collectTreeDocumentIds(',
                      'private suspend fun deleteBooksUnderTree(',
                      'private fun savedRootsWithin(',
                      'private fun forgetSavedRoots(',
                      'private fun keepIgnoredInAncestors(',
                      'private fun releaseRemovedRoots(',
                      'FolderTree.identity(', 'FolderTree.isInside(',
                      'dao.deleteByUris(toDelete)', 'dao.getAllUris()'):
            self.assertIn(token, SCANNER)
        self.assertNotIn('deleteByUriPrefix(prefix)', SCANNER)
        self.assertNotIn('dao.deleteByScanFolders(', SCANNER)
        self.assertIn('deleteByUris(uris: List<String>)', DAO)
        self.assertIn('deleteByUrisChunk', DAO)
        self.assertIn('internal object FolderTree', TREE)
        unit = (ROOT / 'app/src/test/java/com/example/myebookapp/FolderTreeTest.kt').read_text()
        for name in ('pathStyleDocumentIdsRespectFolderBoundaries',
                     'storageRootContainsEveryPathOnTheSameVolume',
                     'opaqueIdsOnlyMatchWhenEqual'):
            self.assertIn(name, unit)

    def test_overlap_removal_handles_nested_roots_and_future_scans(self):
        start = SCANNER.index('suspend fun removeFolder(')
        end = SCANNER.index('private fun startForeground(', start)
        body = SCANNER[start:end]
        self.assertIn('val removeRoots = savedRootsWithin(', body)
        self.assertIn('forgetSavedRoots(app, removeRoots)', body)
        self.assertIn('releaseRemovedRoots(app, removeRoots)', body)
        self.assertIn('deleteBooksUnderTree(dao, authority, directoryId, walkedIds, null)', body)
        self.assertIn('keepIgnoredInAncestors(app, authority, rootId, null)', body)
        self.assertIn('keepIgnoredInAncestors(app, authority, directoryId, rootUri.toString())', body)
        self.assertIn('return@withContext removeFolder(context, rootUri)', body)

    def test_guide_describes_remove_everything_semantics(self):
        for text in (GUIDE, DOC):
            self.assertIn('Removing a folder removes every library entry inside it', text)
            self.assertIn('even if the same books were reached through another added folder', text)
            self.assertIn('nested added folders are removed too', text)
            self.assertIn('Removing a subfolder removes every entry inside it the same way', text)
        self.assertIn('Removing a folder or subfolder removes everything inside it', CHANGELOG)


if __name__ == '__main__':
    unittest.main()
