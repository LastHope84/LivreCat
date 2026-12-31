"""The automatic Received via LocalSend shelf: storage, queries, wiring and guide."""
import re
import sqlite3
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
DB = (SRC / 'BookDatabase.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
IMPORT = (SRC / 'ExternalImport.kt').read_text()
DIALOGS = (SRC / 'LocalSendDialogs.kt').read_text()
BACKUP = (SRC / 'BackupRestore.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
README = (ROOT / 'README.md').read_text()
CHANGELOG = (ROOT / 'CHANGELOG.md').read_text()

QUERIES = {name: sql for sql, name in re.findall(r'@Query\("([^"\n]+)"\)\s+(?:suspend\s+)?fun\s+(\w+)\(', DB)}


class LocalSendShelfSqlTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.db.row_factory = sqlite3.Row
        self.db.executescript('''
            CREATE TABLE books (
                id INTEGER PRIMARY KEY, uriString TEXT UNIQUE, title TEXT, author TEXT,
                publisher TEXT, series TEXT, tags TEXT, sourceFormat TEXT,
                receivedViaLocalSend INTEGER NOT NULL DEFAULT 0, lastOpenedAt INTEGER,
                journalOnly INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE conversion_links (sourceBookId INTEGER, outputBookId INTEGER);
            CREATE VIRTUAL TABLE books_fts USING fts4(content=`books`, author, publisher, series, tags, title);
        ''')
        self.db.executemany(
            'INSERT INTO books(id, uriString, title, author, sourceFormat, receivedViaLocalSend, lastOpenedAt) VALUES (?, ?, ?, ?, ?, ?, ?)',
            [
                (1, 'file:///app/files/imports/One.epub', 'Received One', 'Ada', None, 1, 100),
                (2, 'file:///app/files/imports/Text.epub', 'Received Text', 'Bob', 'TXT', 1, 200),
                (3, 'file:///app/files/imports/Ordinary.epub', 'Ordinary', 'Ada', None, 0, 300),
                (4, 'file:///app/files/imports/Original.epub', 'Converted Original', 'Ada', 'TXT', 1, 400),
            ],
        )
        self.db.execute('INSERT INTO conversion_links(sourceBookId, outputBookId) VALUES (4, 5)')
        self.db.execute("INSERT INTO books_fts(books_fts) VALUES ('rebuild')")

    def tearDown(self):
        self.db.close()

    def test_shelf_pages_searches_and_counts_only_received_books(self):
        base = {'showConvertedOriginals': 0, 'sort': 'title', 'reverse': 0}
        titles = [r['title'] for r in self.db.execute(QUERIES['receivedViaLocalSendPaged'], base)]
        self.assertEqual(titles, ['Received One', 'Received Text'])

        searched = self.db.execute(QUERIES['searchReceivedViaLocalSendPaged'], {**base, 'q': 'Received*'})
        self.assertEqual([r['title'] for r in searched], ['Received One', 'Received Text'])

        count = self.db.execute(QUERIES['observeReceivedViaLocalSendCount'], {'showConvertedOriginals': 0}).fetchone()
        self.assertEqual(count['COUNT(*)'], 2)
        withOriginals = self.db.execute(QUERIES['observeReceivedViaLocalSendCount'], {'showConvertedOriginals': 1}).fetchone()
        self.assertEqual(withOriginals['COUNT(*)'], 3)

        ids = self.db.execute(QUERIES['getReceivedViaLocalSendIds'], {'showConvertedOriginals': 0}).fetchall()
        self.assertEqual({r['id'] for r in ids}, {1, 2})
        found = self.db.execute(QUERIES['searchReceivedViaLocalSendIds'], {'q': 'Text*', 'showConvertedOriginals': 0}).fetchall()
        self.assertEqual([r['id'] for r in found], [2])

        initials = self.db.execute(QUERIES['initialCountsReceivedViaLocalSend'], {'byAuthor': 1, 'showConvertedOriginals': 0}).fetchall()
        self.assertEqual({r['initial']: r['bookCount'] for r in initials}, {'A': 1, 'B': 1})

    def test_ordinary_import_can_be_marked_received(self):
        self.db.execute(QUERIES['markReceivedViaLocalSend'], {'id': 3})
        row = self.db.execute('SELECT receivedViaLocalSend FROM books WHERE id = 3').fetchone()
        self.assertEqual(row['receivedViaLocalSend'], 1)
        count = self.db.execute(QUERIES['observeReceivedViaLocalSendCount'], {'showConvertedOriginals': 0}).fetchone()
        self.assertEqual(count['COUNT(*)'], 3)

    def test_schema_migration_adds_received_flag(self):
        self.assertIn('val receivedViaLocalSend: Boolean = false', DB)
        self.assertIn('version = 22', DB)
        self.assertIn('Migration(17, 18)', DB)
        self.assertIn('ALTER TABLE books ADD COLUMN receivedViaLocalSend INTEGER NOT NULL DEFAULT 0', DB)
        self.assertIn('M1718', DB)
        old = sqlite3.connect(':memory:')
        old.execute('CREATE TABLE books (id INTEGER PRIMARY KEY, title TEXT)')
        old.execute("INSERT INTO books(id, title) VALUES (1, 'Existing')")
        migration = re.search(r'ALTER TABLE books ADD COLUMN receivedViaLocalSend[^"\n]+', DB)
        self.assertIsNotNone(migration)
        old.execute(migration.group(0))
        row = old.execute('SELECT receivedViaLocalSend, title FROM books WHERE id = 1').fetchone()
        old.close()
        self.assertEqual(row, (0, 'Existing'))


class LocalSendShelfWiringTest(unittest.TestCase):
    def test_receive_marks_books_and_dao_queries_exist(self):
        self.assertIn('receivedViaLocalSend: Boolean = false', IMPORT)
        self.assertIn('receivedViaLocalSend = receivedViaLocalSend', IMPORT)
        self.assertIn('dao.markReceivedViaLocalSend(stored.id)', IMPORT)
        self.assertIn('receivedViaLocalSend = true', DIALOGS)
        for name in (
            'observeReceivedViaLocalSendCount', 'receivedViaLocalSendPaged',
            'searchReceivedViaLocalSendPaged', 'getReceivedViaLocalSendIds',
            'searchReceivedViaLocalSendIds', 'initialCountsReceivedViaLocalSend',
            'markReceivedViaLocalSend',
        ):
            self.assertIn(name, DB)

    def test_shelf_is_top_level_and_has_empty_state(self):
        self.assertIn('LOCALSEND("Received via LocalSend")', MAIN)
        self.assertIn('val receivedViaLocalSendCount by remember(showConvertedOriginals)', MAIN)
        self.assertIn('LibraryTab.LOCALSEND -> receivedViaLocalSendCount', MAIN)
        self.assertIn('if (tabCount(LibraryTab.LOCALSEND) > 0)', MAIN)
        self.assertIn('tab == LibraryTab.LOCALSEND', MAIN)
        self.assertIn('dao.receivedViaLocalSendPaged(', MAIN)
        self.assertIn('dao.searchReceivedViaLocalSendPaged(', MAIN)
        self.assertIn('dao.getReceivedViaLocalSendIds(', MAIN)
        self.assertIn('dao.searchReceivedViaLocalSendIds(', MAIN)
        self.assertIn('dao.initialCountsReceivedViaLocalSend(', MAIN)
        self.assertIn('else if (tab == LibraryTab.LOCALSEND) "Books you receive with Receive via LocalSend will appear here."', MAIN)
        # It is not a format shelf, so the Formats section must not include it.
        self.assertNotIn('LOCALSEND("Received via LocalSend", "LOCALSEND")', MAIN)

    def test_flag_travels_in_backups(self):
        self.assertIn('put("receivedViaLocalSend", receivedViaLocalSend)', BACKUP)
        self.assertIn('receivedViaLocalSend = optBoolean("receivedViaLocalSend", false)', BACKUP)

    def test_guides_and_readme_describe_the_shelf(self):
        for text in (GUIDE, DOC):
            self.assertIn('Received via LocalSend collects books you accept with Receive via LocalSend', text)
            self.assertIn('Received via LocalSend (once you receive a file)', text)
        self.assertIn('appears on the Received via LocalSend shelf', GUIDE)
        self.assertIn('also appear on the automatic **Received via LocalSend** shelf', DOC)
        self.assertIn('automatic **Received via LocalSend** shelf', README)
        self.assertIn('Received via LocalSend', CHANGELOG)


if __name__ == '__main__':
    unittest.main()
