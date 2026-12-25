"""Guardrails for ZIP book bundles: a ZIP of EPUBs becomes a shelf."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
IMPORT = (SRC / 'ExternalImport.kt').read_text()
COPIES = (SRC / 'ImportCopies.kt').read_text()
BUNDLE = (SRC / 'BookBundle.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
README = (ROOT / 'README.md').read_text()
ROADMAP = (ROOT / 'docs/ROADMAP.md').read_text()
CHANGELOG = (ROOT / 'CHANGELOG.md').read_text()


class ZipBundleTest(unittest.TestCase):
    def test_bundle_detection_and_safe_paths(self):
        self.assertIn('internal object BookBundle', BUNDLE)
        for token in ('fun shelfName(', 'fun folderName(', 'fun safeRelativeParts(',
                      'fun epubEntries(', 'fun downloadsFolder('):
            self.assertIn(token, BUNDLE)
        self.assertIn('__MACOSX', BUNDLE)
        self.assertIn('startsWith(".")', BUNDLE)
        self.assertIn('it == ".."', BUNDLE)
        unit = (ROOT / 'app/src/test/java/com/example/myebookapp/BookBundleTest.kt').read_text()
        for name in ('findsEpubEntriesAndSkipsJunk', 'rejectsTraversalAndHiddenPaths',
                     'shelfAndFolderNamesAreSafe', 'downloadsCopyKeepsNestedFoldersUnderArchiveFolder'):
            self.assertIn(name, unit)

    def test_import_extracts_epubs_and_creates_custom_shelf(self):
        for token in ('suspend fun importBatch(', 'private suspend fun importBookBundle(',
                      'BookBundle.epubEntries(', 'ZipInputStream', 'imports/archives' if False else '"archives"',
                      'CustomShelf(name = shelfName)', 'addBooksToCustomShelf',
                      'createCustomShelf', 'ImportCopies.save(context, file, BookBundle.downloadsFolder',
                      'This ZIP archive is too large to extract.'):
            self.assertIn(token, IMPORT)
        self.assertIn('ImportBatch', IMPORT)
        self.assertIn('epubNames', IMPORT)

    def test_shared_downloads_resolve_broken_extensions(self):
        for token in ('private fun resolveExtension(', 'private fun sniffExtension(',
                      'private fun effectiveName(', 'sniffExtension(context, uri)',
                      '"application/octet-stream"', '<fictionbook', '<!doctype html',
                      'EffectiveName' if False else 'imported.$extension'):
            self.assertIn(token, IMPORT)
        self.assertIn('resolveExtension(context, uri, rawName)', IMPORT)

    def test_downloads_copy_keeps_archive_folder(self):
        self.assertIn('fun save(context: Context, source: File, folderParts: List<String> = emptyList())', COPIES)
        self.assertIn('val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER"', COPIES)
        self.assertIn('if (folder.isEmpty()) "" else "/$folder"', COPIES)
        self.assertIn('File(File(base, FOLDER), folder)', COPIES)

    def test_reimporting_an_archive_reuses_its_shelf_folder_and_downloads(self):
        self.assertIn('fun baseShelfName(', BUNDLE)
        self.assertIn('DUPLICATE_SUFFIX.replace(shelfName, "")', BUNDLE)
        self.assertIn('fun folderForShelf(', BUNDLE)
        self.assertIn('existingShelves.firstOrNull { it.name.equals(baseShelf, ignoreCase = true) }', IMPORT)
        self.assertIn('BookBundle.folderForShelf(matchedShelf.name)', IMPORT)
        self.assertIn('var shelf = matchedShelf', IMPORT)
        self.assertIn('if (hasDownloadedCopy(resolver, relativePath, source)) return true', COPIES)
        self.assertIn('if (target.isFile && target.length() == source.length()) return true', COPIES)
        unit = (ROOT / 'app/src/test/java/com/example/myebookapp/BookBundleTest.kt').read_text()
        self.assertIn('duplicateDownloadNamesFindTheSameShelf', unit)

    def test_main_activity_uses_batch_import_and_reports_shelf(self):
        self.assertEqual(2, MAIN.count('ExternalImport.importBatch('), 'both Add File and Share/Open must use importBatch')
        self.assertIn('to shelf \\"${shelves.first()}\\"', MAIN)
        self.assertIn('shelves.isEmpty()', MAIN)

    def test_docs_describe_zip_bundles(self):
        for text in (GUIDE, DOC):
            self.assertIn('ZIP containing EPUB', text)
            self.assertIn('custom shelf named after', text)
            self.assertIn('Downloads/MyEbookApp', text)
        self.assertIn('ZIP (EPUB bundle)', README)
        self.assertIn('ZIP of EPUBs becomes a shelf', CHANGELOG)
        self.assertIn('ZIP of EPUBs as a library shelf', ROADMAP)


if __name__ == '__main__':
    unittest.main()
