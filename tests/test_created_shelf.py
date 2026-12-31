"""The automatic Created shelf and Downloads/MyEbookApp/Created folder."""
import re
import sqlite3
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
MAIN = (SRC / 'MainActivity.kt').read_text()
CREATOR = (SRC / 'BookCreator.kt').read_text()
DB = (SRC / 'BookDatabase.kt').read_text()
BACKUP = (SRC / 'BackupRestore.kt').read_text()
APPFILES = (SRC / 'AppFiles.kt').read_text()
OPENER = (SRC / 'FileOpener.kt').read_text()
SPLIT = (SRC / 'EpubMergeSplit.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
README = (ROOT / 'README.md').read_text()
CHANGELOG = (ROOT / 'CHANGELOG.md').read_text()
ROADMAP = (ROOT / 'docs/ROADMAP.md').read_text()

QUERIES = {name: sql for sql, name in re.findall(r'@Query\("([^"\n]+)"\)\s+(?:suspend\s+)?fun\s+(\w+)\(', DB)}


class CreatedShelfSqlTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.db.row_factory = sqlite3.Row
        self.db.executescript('''
            CREATE TABLE books (
                id INTEGER PRIMARY KEY, uriString TEXT UNIQUE, title TEXT, author TEXT,
                publisher TEXT, series TEXT, tags TEXT,
                sourceFormat TEXT, lastOpenedAt INTEGER, journalOnly INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE conversion_links (sourceBookId INTEGER, outputBookId INTEGER);
            CREATE VIRTUAL TABLE books_fts USING fts4(content=`books`, author, publisher, series, tags, title);
        ''')
        self.db.executemany(
            'INSERT INTO books(id, uriString, title, author, sourceFormat, lastOpenedAt) VALUES (?, ?, ?, ?, ?, ?)',
            [
                (1, 'file:///app/files/created_epubs/Mine.epub', 'Mine', 'Rhea', 'CREATED', 100),
                (2, 'file:///downloads/Imported.epub', 'Imported', 'Ada', None, 200),
                (3, 'file:///app/files/imports/Text.epub', 'Text', 'Bob', 'TXT', 300),
                (4, 'file:///app/files/created_epubs/Other.epub', 'Other', 'Rhea', 'CREATED', 0),
            ],
        )
        self.db.execute("INSERT INTO books_fts(books_fts) VALUES ('rebuild')")

    def tearDown(self):
        self.db.close()

    def test_created_shelf_only_pages_searches_and_counts_created_books(self):
        params = {'sourceFormat': 'CREATED', 'showConvertedOriginals': 0, 'sort': 'title', 'reverse': 0}
        self.assertEqual([r['title'] for r in self.db.execute(QUERIES['sourceFormatPaged'], params)], ['Mine', 'Other'])
        self.assertEqual([r['title'] for r in self.db.execute(QUERIES['searchSourceFormatPaged'], {**params, 'q': 'Min*'})], ['Mine'])
        counts = self.db.execute(QUERIES['observeSourceFormatCounts'], {'showConvertedOriginals': 0}).fetchall()
        self.assertEqual({r['sourceFormat']: r['bookCount'] for r in counts}['CREATED'], 2)
        ids = self.db.execute(QUERIES['getSourceFormatIds'], {'sourceFormat': 'CREATED', 'showConvertedOriginals': 0}).fetchall()
        self.assertEqual([r['id'] for r in ids], [1, 4])
        initials = self.db.execute(QUERIES['initialCountsSourceFormat'], {'sourceFormat': 'CREATED', 'byAuthor': 1, 'showConvertedOriginals': 0}).fetchall()
        self.assertEqual({r['initial']: r['bookCount'] for r in initials}, {'R': 2})


class CreatedShelfWiringTest(unittest.TestCase):
    def test_tab_is_top_level_and_not_duplicated_under_formats(self):
        self.assertIn('CREATED("Created", "CREATED")', MAIN)
        self.assertIn('if (tabCount(LibraryTab.CREATED) > 0)', MAIN)
        self.assertIn('tab == LibraryTab.CREATED', MAIN)
        self.assertIn('else if (tab == LibraryTab.CREATED) "Books you make with New EPUB file will appear here."', MAIN)
        self.assertIn('it.sourceFormat != null && it != LibraryTab.CREATED && tabCount(it) > 0', MAIN)

    def test_creator_marks_the_book_and_uses_the_dedicated_downloads_folder(self):
        self.assertIn('const val SOURCE_FORMAT = "CREATED"', CREATOR)
        self.assertIn('const val DOWNLOADS_FOLDER = "Created"', CREATOR)
        self.assertIn('ImportCopies.save(context, file, listOf(DOWNLOADS_FOLDER))', CREATOR)
        self.assertIn('sourceFormat = SOURCE_FORMAT', CREATOR)

    def test_split_parts_do_not_claim_to_be_newly_created_books(self):
        self.assertIn('sourceFormat = book.sourceFormat?.takeUnless { it == BookCreator.SOURCE_FORMAT }', SPLIT)

    def test_old_created_books_are_backfilled_on_upgrade(self):
        self.assertIn('Migration(15, 16)', DB)
        self.assertIn('UPDATE books SET sourceFormat = \'CREATED\' WHERE sourceFormat IS NULL AND uriString LIKE \'%/created_epubs/%\'', DB)
        self.assertIn('M1516', DB)
        self.assertIn('version = 22', DB)

    def test_created_files_are_app_owned_and_survive_backup(self):
        self.assertIn('File(context.filesDir, "created_epubs")', APPFILES)
        self.assertIn('File(context.filesDir, "created_epubs"), "books/created_epubs"', BACKUP)
        self.assertIn('"books/created_epubs/" to File(context.filesDir, "created_epubs")', BACKUP)
        self.assertIn('if (uri.contains("/created_epubs/")) BookCreator.SOURCE_FORMAT else null', BACKUP)
        self.assertIn('"/created_epubs/"', OPENER)

    def test_guides_and_readme_describe_the_created_shelf_and_folder(self):
        for text in (GUIDE, DOC):
            self.assertIn('Created collects only the books you wrote with New EPUB file', text)
            self.assertIn('Downloads/MyEbookApp/Created', text)
            self.assertIn('created books', text)
        self.assertIn('Created', README)
        self.assertIn('Downloads/MyEbookApp/Created', README)
        self.assertIn('Created shelf and folder for new EPUBs', CHANGELOG)
        self.assertIn('Created shelf for new EPUBs', ROADMAP)


if __name__ == '__main__':
    unittest.main()
