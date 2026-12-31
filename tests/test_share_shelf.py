"""Guardrails for sharing a whole shelf, including custom and smart shelves."""
import re
import sqlite3
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
MAIN = (SRC / 'MainActivity.kt').read_text()
DAO = (SRC / 'BookDatabase.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
QUERIES = {name: sql for sql, name in re.findall(r'@Query\("([^"\n]*)"\) (?:suspend )?fun (\w+)\(', DAO)}


class ShareShelfSqlTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.db.executescript('''
          CREATE TABLE books(id INTEGER PRIMARY KEY, title TEXT, author TEXT,
            format TEXT, readingStatus TEXT, series TEXT, tags TEXT, journalOnly INTEGER NOT NULL DEFAULT 0);
          CREATE TABLE conversion_links(sourceBookId INTEGER PRIMARY KEY, outputBookId INTEGER);
          INSERT INTO books(id, title, author, format, readingStatus, series, tags) VALUES(1, 'Hidden Original', 'Ada', 'EPUB', 'READING', 'Saga', 'magic');
          INSERT INTO books(id, title, author, format, readingStatus, series, tags) VALUES(2, 'Visible One', 'Ada', 'EPUB', 'READING', 'Saga', 'magic');
          INSERT INTO books(id, title, author, format, readingStatus, series, tags) VALUES(3, 'Other Format', 'Ada', 'PDF', 'READING', 'Saga', 'magic');
          INSERT INTO books(id, title, author, format, readingStatus, series, tags) VALUES(4, 'Other Status', 'Ada', 'EPUB', 'NEW', 'Saga', 'magic');
          INSERT INTO books(id, title, author, format, readingStatus, series, tags) VALUES(5, 'Other Series', 'Ada', 'EPUB', 'READING', 'Other', 'magic');
          INSERT INTO books(id, title, author, format, readingStatus, series, tags) VALUES(6, 'Other Tag', 'Ada', 'EPUB', 'READING', 'Saga', 'scifi');
          INSERT INTO books(id, title, author, format, readingStatus, series, tags) VALUES(7, 'Author Match', 'Zed', 'EPUB', 'READING', 'Saga', 'magic');
          INSERT INTO conversion_links VALUES(1, 2);
        ''')

    def tearDown(self):
        self.db.close()

    def smart_ids(self, show=0, **overrides):
        args = dict(status='READING', format='EPUB', series='Saga', tag='magic', q='',
                    showConvertedOriginals=show)
        args.update(overrides)
        return [row[0] for row in self.db.execute(QUERIES['getSmartIds'], args)]

    def test_smart_shelf_ids_match_the_filter_and_visibility_rule(self):
        self.assertIn('getSmartIds', QUERIES)
        self.assertEqual([7, 2], self.smart_ids())
        self.assertEqual([7, 1, 2], self.smart_ids(show=1))
        self.assertEqual([2], self.smart_ids(q='Visible'))
        self.assertEqual([2], self.smart_ids(q='Ada'))
        self.assertEqual([7], self.smart_ids(q='Zed'))
        self.assertEqual([3], self.smart_ids(format='PDF'))
        self.assertEqual([4], self.smart_ids(status='NEW'))
        self.assertEqual([5], self.smart_ids(series='Other'))
        self.assertEqual([6], self.smart_ids(tag='scifi'))
        self.assertEqual([], self.smart_ids(q='no such title'))


class ShareShelfWiringTest(unittest.TestCase):
    def test_drawer_long_press_share_and_confirmation(self):
        self.assertNotIn('contentDescription = "Share shelf as ZIP"', MAIN)
        self.assertNotIn('val canShareShelf', MAIN)
        for token in (
            'var showShelfShareConfirm by remember { mutableStateOf(false) }',
            'var preparingShelfShare by remember { mutableStateOf(false) }',
            'var shelfShareLoading by remember { mutableStateOf(false) }',
            'var shelfShareIds by remember { mutableStateOf<List<Long>>(emptyList()) }',
            'var shelfShareName by remember { mutableStateOf("") }',
            'fun shareShelfFromDrawer(targetTab: LibraryTab, targetCustom: Long? = null, targetSmart: SmartShelf? = null, name: String)',
            'combinedClickable(onClick = onClick, onLongClick = onLongClick)',
            'onLongClick = { shareShelfFromDrawer(t, name = t.title) }',
            'onLongClick = { shareShelfFromDrawer(LibraryTab.ALL, targetCustom = shelf.id, name = shelf.name) }',
            'onLongClick = { shareShelfFromDrawer(LibraryTab.ALL, targetSmart = shelf, name = shelf.name) }',
            'title = { Text("Share shelf as ZIP?") }',
            'will be packed into one ZIP archive named',
            'BookBundle.zipName(shelfLabel)',
            'showShelfShareConfirm = true',
            'FileOpener.prepareShelfZipShareIntent(ctx, shelfLabel, books)',
            'Text(if (preparingShelfShare) "Preparing…" else "Share ZIP")',
        ):
            self.assertIn(token, MAIN)

    def test_share_shelf_reads_the_current_shelf_and_search(self):
        for token in (
            'suspend fun idsOnShelf(tab: LibraryTab, custom: Long?, f: String?, smart: SmartShelf? = null, rawSearch: String = "")',
            'smart != null -> {',
            'val q = listOfNotNull(smart.query?.takeIf { it.isNotBlank() }, rawSearch.takeIf { it.isNotBlank() }).joinToString(" ")',
            'dao.getSmartIds(smart.status, smart.format, smart.series, smart.tag, q, showConvertedOriginals)',
            'val rawSearch = when {',
            'idsOnShelf(targetTab, targetCustom, search, targetSmart, rawSearch)',
        ):
            self.assertIn(token, MAIN)
        self.assertIn('suspend fun getSmartIds(status: String?, format: String?, series: String?, tag: String?, q: String, showConvertedOriginals: Boolean = false): List<Long>', DAO)

    def test_shelf_zip_archive_is_built_from_shareable_copies(self):
        opener = (SRC / 'FileOpener.kt').read_text()
        for token in (
            'suspend fun prepareShelfZipShareIntent(context: Context, shelfName: String, books: List<BookEntity>): Intent',
            'ZipOutputStream(BufferedOutputStream(zipFile.outputStream()))',
            'BookBundle.zipName(shelfName)',
            'BookBundle.zipEntryName(book.fileName, book.title, book.format)',
            'BookBundle.uniqueZipEntryName(',
            'private suspend fun prepareZipSource(context: Context, book: BookEntity, dir: File, dao: BookDao): File',
            'EpubExporter.export(context, book, dest)',
            'PdfAnnotationExport.export(context, source, annotations, dest)',
            'type = "application/zip"',
            'Intent.createChooser(send, "Share $shelfName")',
        ):
            self.assertIn(token, opener)

    def test_guide_documents_sharing_a_shelf(self):
        for text in (GUIDE, DOC):
            self.assertIn('Share a shelf', text)
            self.assertIn('Long-press a shelf in the library menu', text)
            self.assertIn('one ZIP archive named after the shelf', text)
            self.assertIn('unpacks it back into a custom shelf named after the archive', text)


if __name__ == '__main__':
    unittest.main()
