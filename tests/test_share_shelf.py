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
            format TEXT, readingStatus TEXT, series TEXT, tags TEXT);
          CREATE TABLE conversion_links(sourceBookId INTEGER PRIMARY KEY, outputBookId INTEGER);
          INSERT INTO books VALUES(1, 'Hidden Original', 'Ada', 'EPUB', 'READING', 'Saga', 'magic');
          INSERT INTO books VALUES(2, 'Visible One', 'Ada', 'EPUB', 'READING', 'Saga', 'magic');
          INSERT INTO books VALUES(3, 'Other Format', 'Ada', 'PDF', 'READING', 'Saga', 'magic');
          INSERT INTO books VALUES(4, 'Other Status', 'Ada', 'EPUB', 'NEW', 'Saga', 'magic');
          INSERT INTO books VALUES(5, 'Other Series', 'Ada', 'EPUB', 'READING', 'Other', 'magic');
          INSERT INTO books VALUES(6, 'Other Tag', 'Ada', 'EPUB', 'READING', 'Saga', 'scifi');
          INSERT INTO books VALUES(7, 'Author Match', 'Zed', 'EPUB', 'READING', 'Saga', 'magic');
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
    def test_top_bar_share_shelf_action_and_confirmation(self):
        for token in (
            'var showShelfShareConfirm by remember { mutableStateOf(false) }',
            'var preparingShelfShare by remember { mutableStateOf(false) }',
            'var shelfShareLoading by remember { mutableStateOf(false) }',
            'var shelfShareIds by remember { mutableStateOf<List<Long>>(emptyList()) }',
            'var shelfShareName by remember { mutableStateOf("") }',
            'val canShareShelf = paged.itemCount > 0 && paged.loadState.refresh !is LoadState.Loading',
            'Icon(painterResource(R.drawable.ic_share), contentDescription = "Share shelf")',
            'title = { Text("Share shelf?") }',
            'Edited books and annotated PDFs are attached as copies with those changes; originals stay untouched.',
            'showShelfShareConfirm = true',
            'FileOpener.prepareShareIntent(ctx, books)',
        ):
            self.assertIn(token, MAIN)

    def test_share_shelf_reads_the_current_shelf_and_search(self):
        for token in (
            'suspend fun idsOnShelf(tab: LibraryTab, custom: Long?, f: String?, smart: SmartShelf? = null, rawSearch: String = "")',
            'smart != null -> {',
            'val q = listOfNotNull(smart.query?.takeIf { it.isNotBlank() }, rawSearch.takeIf { it.isNotBlank() }).joinToString(" ")',
            'dao.getSmartIds(smart.status, smart.format, smart.series, smart.tag, q, showConvertedOriginals)',
            'val name = customShelves.firstOrNull { it.id == selectedCustomId }?.name ?: activeSmart?.name ?: tab.title',
            'idsOnShelf(selectedTab, custom, search, smart, rawSearch)',
        ):
            self.assertIn(token, MAIN)
        self.assertIn('suspend fun getSmartIds(status: String?, format: String?, series: String?, tag: String?, q: String, showConvertedOriginals: Boolean = false): List<Long>', DAO)

    def test_guide_documents_sharing_a_shelf(self):
        for text in (GUIDE, DOC):
            self.assertIn('Share a shelf', text)
            self.assertIn('share icon in the top bar', text)
            self.assertIn('some receiving apps limit how many files one share can carry', text)


if __name__ == '__main__':
    unittest.main()
