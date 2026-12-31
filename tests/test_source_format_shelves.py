"""Format shelves for TXT, HTML, FB2, DOC, DOCX, RTF and ODT imports."""
import re
import sqlite3
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
DB = (SRC / 'BookDatabase.kt').read_text()
IMPORT = (SRC / 'ExternalImport.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
BACKUP = (SRC / 'BackupRestore.kt').read_text()
SPLIT = (SRC / 'EpubMergeSplit.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()

QUERIES = {name: sql for sql, name in re.findall(r'@Query\("([^"\n]+)"\)\s+(?:suspend\s+)?fun\s+(\w+)\(', DB)}
VERSION = int(re.search(r'version = (\d+)', DB).group(1))

SCHEMA = '''
CREATE TABLE books (
    id INTEGER PRIMARY KEY, uriString TEXT UNIQUE, title TEXT, author TEXT,
    publisher TEXT, series TEXT, tags TEXT,
    sourceFormat TEXT, lastOpenedAt INTEGER, journalOnly INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE conversion_links (sourceBookId INTEGER, outputBookId INTEGER);
CREATE VIRTUAL TABLE books_fts USING fts4(content=`books`, author, publisher, series, tags, title);
'''


class SourceFormatSqlTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.db.row_factory = sqlite3.Row
        self.db.executescript(SCHEMA)
        self.db.executemany(
            'INSERT INTO books(id, uriString, title, author, sourceFormat, lastOpenedAt) VALUES (?, ?, ?, ?, ?, ?)',
            [
                (1, 'uri:1', 'Plain EPUB', 'Ada', None, 100),
                (2, 'uri:2', 'Plain Text One', 'Bob', 'TXT', 200),
                (3, 'uri:3', 'Plain Text Two', 'Ada', 'TXT', 0),
                (4, 'uri:4', 'Word File', 'Bob', 'DOCX', 300),
                (5, 'uri:5', 'Hidden Original', 'Ada', 'TXT', 400),
            ],
        )
        self.db.execute('INSERT INTO conversion_links VALUES (5, 6)')
        self.db.execute("INSERT INTO books_fts(books_fts) VALUES ('rebuild')")

    def tearDown(self):
        self.db.close()

    def rows(self, name, params):
        sql = QUERIES[name]
        return self.db.execute(sql, params).fetchall()

    def test_counts_group_original_formats_while_hiding_converted_originals(self):
        rows = self.rows('observeSourceFormatCounts', {'showConvertedOriginals': 0})
        self.assertEqual({r['sourceFormat']: r['bookCount'] for r in rows}, {'TXT': 2, 'DOCX': 1})
        shown = self.rows('observeSourceFormatCounts', {'showConvertedOriginals': 1})
        self.assertEqual({r['sourceFormat']: r['bookCount'] for r in shown}, {'TXT': 3, 'DOCX': 1})

    def test_source_format_shelf_pages_searches_and_jumps(self):
        params = {'sourceFormat': 'TXT', 'showConvertedOriginals': 0, 'sort': 'title', 'reverse': 0}
        self.assertEqual([r['id'] for r in self.rows('sourceFormatPaged', params)], [2, 3])
        ids = self.rows('getSourceFormatIds', {'sourceFormat': 'TXT', 'showConvertedOriginals': 0})
        self.assertEqual([r['id'] for r in ids], [2, 3])
        found = self.rows('searchSourceFormatPaged', {**params, 'q': 'Plain*'})
        self.assertEqual([r['id'] for r in found], [2, 3])
        found = self.rows('searchSourceFormatIds', {'q': 'Word*', 'sourceFormat': 'DOCX', 'showConvertedOriginals': 0})
        self.assertEqual([r['id'] for r in found], [4])
        self.assertEqual(self.rows('getSourceFormatIds', {'sourceFormat': 'EPUB', 'showConvertedOriginals': 0}), [])

    def test_alphabet_rail_counts_use_the_same_source_filter(self):
        rows = self.rows('initialCountsSourceFormat', {'sourceFormat': 'TXT', 'byAuthor': 1, 'showConvertedOriginals': 0})
        self.assertEqual({r['initial']: r['bookCount'] for r in rows}, {'A': 1, 'B': 1})
        rows = self.rows('initialCountsSourceFormat', {'sourceFormat': 'DOCX', 'byAuthor': 0, 'showConvertedOriginals': 0})
        self.assertEqual({r['initial']: r['bookCount'] for r in rows}, {'W': 1})


class SourceFormatWiringTest(unittest.TestCase):
    def test_schema_migration_adds_source_format(self):
        self.assertEqual(VERSION, 22)
        self.assertIn('val sourceFormat: String? = null', DB)
        self.assertIn('Migration(14, 15)', DB)
        self.assertIn('M1415', DB)
        self.assertIn('ALTER TABLE books ADD COLUMN sourceFormat TEXT', DB)
        self.assertIn('Migration(15, 16)', DB)
        self.assertIn('M1516', DB)
        migration = re.search(r"UPDATE books SET sourceFormat = 'CREATED'[^\"\n]+", DB)
        self.assertIsNotNone(migration)
        old = sqlite3.connect(':memory:')
        old.execute('CREATE TABLE books (id INTEGER PRIMARY KEY, uriString TEXT, sourceFormat TEXT)')
        old.executemany(
            'INSERT INTO books(id, uriString, sourceFormat) VALUES (?, ?, ?)',
            [
                (1, 'file:///data/user/0/io.github/app/files/created_epubs/One.epub', None),
                (2, 'file:///data/user/0/io.github/app/files/imports/Two.epub', None),
                (3, 'file:///data/user/0/io.github/app/files/created_epubs/Three.epub', 'TXT'),
            ],
        )
        old.execute(migration.group(0))
        rows = {row[0]: row[1] for row in old.execute('SELECT id, sourceFormat FROM books')}
        self.assertEqual(rows, {1: 'CREATED', 2: None, 3: 'TXT'})
        old.close()

    def test_text_and_office_imports_remember_their_original_format(self):
        self.assertIn('sourceFormat = sourceFormatFor(extension)', IMPORT)
        self.assertIn('"txt", "text" -> "TXT"', IMPORT)
        self.assertIn('"html", "htm", "xhtml" -> "HTML"', IMPORT)
        self.assertIn('else -> extension.uppercase(Locale.ROOT)', IMPORT)

    def test_drawer_has_tabs_for_every_new_format(self):
        for name in ('TXT', 'HTML', 'FB2', 'DOC', 'DOCX', 'RTF', 'ODT'):
            self.assertIn(f'{name}("{name}", "{name}")', MAIN)
        self.assertIn('sourceFormatCounts', MAIN)
        self.assertIn('it.sourceFormat != null && it != LibraryTab.CREATED && tabCount(it) > 0', MAIN)
        self.assertIn('dao.sourceFormatPaged(', MAIN)
        self.assertIn('dao.searchSourceFormatPaged(', MAIN)
        self.assertIn('dao.getSourceFormatIds(', MAIN)
        self.assertIn('dao.initialCountsSourceFormat(', MAIN)

    def test_backup_and_split_keep_the_source_format(self):
        self.assertIn('put("sourceFormat", sourceFormat ?: JSONObject.NULL)', BACKUP)
        self.assertIn('sourceFormat = sourceFormatFor(uri, optStringOrNull("sourceFormat"))', BACKUP)
        self.assertIn('sourceFormat = book.sourceFormat?.takeUnless { it == BookCreator.SOURCE_FORMAT }', SPLIT)

    def test_guides_describe_the_source_format_shelves(self):
        for text in (GUIDE, DOC):
            self.assertIn('Books converted on import from TXT, HTML, FB2, DOC, DOCX, RTF or ODT are EPUBs too', text)
            self.assertIn('get their own format shelf as soon as one is in the library', text)


if __name__ == '__main__':
    unittest.main()
