"""Source-level guardrails for the optional reading journal."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
THEME = (SRC / 'AppTheme.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
DETAILS = (SRC / 'BookDetailsSheet.kt').read_text()
SETTINGS = (SRC / 'AppSettingsSheet.kt').read_text()
DB = (SRC / 'BookDatabase.kt').read_text()
BACKUP = (SRC / 'BackupRestore.kt').read_text()
JOURNAL = (SRC / 'ReadingJournal.kt').read_text()
EXPORT = (SRC / 'JournalExport.kt').read_text()
README = (ROOT / 'README.md').read_text()
CHANGELOG = (ROOT / 'CHANGELOG.md').read_text()


class ReadingJournalTest(unittest.TestCase):
    def test_journal_is_opt_in_and_hidden_while_off(self):
        self.assertIn('KEY_READING_JOURNAL = "reading_journal_enabled"', THEME)
        block = re.search(r'fun isReadingJournalEnabled.*?\n\s*\}', THEME, re.S).group(0)
        self.assertIn('getBoolean(KEY_READING_JOURNAL, false)', block)
        self.assertIn('var journalEnabled by remember { mutableStateOf(ThemePrefs.isReadingJournalEnabled(ctx)) }', MAIN)
        self.assertIn('if (journalEnabled) {', MAIN)
        self.assertIn('if (showJournal && journalEnabled) {', MAIN)
        self.assertIn('onJournal = if (journalEnabled)', MAIN)
        self.assertIn('onJournal: (() -> Unit)? = null', DETAILS)
        self.assertIn('onReadingJournalChange', SETTINGS)
        self.assertIn('Off by default; while off it is hidden', SETTINGS)

    def test_rating_and_notes_are_stored_and_backed_up(self):
        self.assertIn('val rating: Int = 0', DB)
        self.assertIn('val journalNotes: String? = null', DB)
        self.assertIn('val journalOpinion: String? = null', DB)
        self.assertIn('val inJournal: Boolean = false', DB)
        self.assertIn('val journalOnly: Boolean = false', DB)
        self.assertIn('version = 22', DB)
        self.assertIn('Migration(18, 19)', DB)
        self.assertIn('Migration(19, 20)', DB)
        self.assertIn('Migration(20, 21)', DB)
        self.assertIn('Migration(21, 22)', DB)
        self.assertIn('ALTER TABLE books ADD COLUMN rating INTEGER NOT NULL DEFAULT 0', DB)
        self.assertIn('ALTER TABLE books ADD COLUMN journalNotes TEXT', DB)
        self.assertIn('ALTER TABLE books ADD COLUMN inJournal INTEGER NOT NULL DEFAULT 0', DB)
        self.assertIn('ALTER TABLE books ADD COLUMN journalOpinion TEXT', DB)
        self.assertIn('ALTER TABLE books ADD COLUMN journalOnly INTEGER NOT NULL DEFAULT 0', DB)
        self.assertIn('UPDATE books SET inJournal = 1 WHERE rating > 0', DB)
        self.assertIn('M1819', DB)
        self.assertIn('M1920', DB)
        self.assertIn('M2021', DB)
        self.assertIn('M2122', DB)
        self.assertIn('setJournalRating', DB)
        self.assertIn('setJournalNotes', DB)
        self.assertIn('setJournalOpinion', DB)
        self.assertIn('setInJournal', DB)
        self.assertIn('setInJournalForIds', DB)
        self.assertIn('books.inJournal = 1', DB)
        self.assertIn('observeLibraryBooks', DB)
        self.assertIn('put("inJournal", inJournal)', BACKUP)
        self.assertIn('put("rating", rating)', BACKUP)
        self.assertIn('put("journalNotes", journalNotes ?: JSONObject.NULL)', BACKUP)
        self.assertIn('put("journalOpinion", journalOpinion ?: JSONObject.NULL)', BACKUP)
        self.assertIn('put("journalOnly", journalOnly)', BACKUP)
        self.assertIn('rating = optInt("rating", 0).coerceIn(0, 5)', BACKUP)
        self.assertIn('journalNotes = optStringOrNull("journalNotes")', BACKUP)
        self.assertIn('journalOpinion = optStringOrNull("journalOpinion")', BACKUP)
        self.assertIn('journalOnly = optBoolean("journalOnly", false)', BACKUP)
        self.assertIn('inJournal = if (has("inJournal")) optBoolean("inJournal", false)', BACKUP)

    def test_journal_page_and_exports_exist(self):
        for token in ('"Reading journal"', 'HorizontalPager', 'Covers', 'Open book', '+ Add',
                      'What did this book leave with you?', 'Thoughts & opinions', 'onAddBooks',
                      'Tap + Add above and pick a book from your library',
                      'Your reading journal is waiting', 'Add books',
                      'Remove from journal', 'Remove from journal?', 'confirmRemove',
                      'Removed from reading journal.',
                      'Your rating, notes, thoughts and quotes are kept, and the book stays in your library.',
                      'pagerState.scrollToPage(books.lastIndex)'):
            self.assertIn(token, JOURNAL)
        self.assertIn('"Thoughts & opinions"', JOURNAL)
        self.assertIn('What did you think? Your reactions and opinions', JOURNAL)
        self.assertIn('dao.setJournalOpinion(book.id', JOURNAL)
        self.assertIn('fun updateOpinion(text: String)', JOURNAL)
        self.assertNotIn('AddJournalBooksDialog', JOURNAL)
        self.assertIn('TextButton(onClick = onAddBooks) { Text("+ Add") }', JOURNAL)
        self.assertIn('Button(onClick = onAddBooks) { Text("Add books") }', JOURNAL)
        self.assertIn('JournalExport.shareCsv(ctx, dao)', JOURNAL)
        self.assertIn('JournalExport.sharePdf(ctx, dao, darkPaper = false)', JOURNAL)
        self.assertIn('JournalExport.sharePdf(ctx, dao, darkPaper = true)', JOURNAL)
        self.assertIn('PDF · cream paper (keepsake)', JOURNAL)
        self.assertIn('PDF · dark paper (keepsake)', JOURNAL)
        self.assertIn('journalCsv', EXPORT)
        self.assertIn('book.journalOpinion.orEmpty()', EXPORT)
        self.assertIn('"Thoughts & opinions"', EXPORT)
        self.assertIn('No thoughts yet.', EXPORT)
        self.assertIn('buildPdf', EXPORT)
        self.assertIn('DARK_PALETTE', EXPORT)
        self.assertIn('reading-journal-dark-', EXPORT)
        self.assertIn('it.inJournal && it.id !in hiddenSources', EXPORT)
        self.assertIn('Downloads/MyEbookApp', README)
        self.assertIn('Journal CSV', SETTINGS)
        self.assertIn('Journal PDF', SETTINGS)
        self.assertIn('Journal PDF (dark paper)', SETTINGS)

    def test_curated_journal_actions_in_details_and_actions_sheet(self):
        self.assertIn('journalAdded = b.inJournal', MAIN)
        self.assertIn('setInJournal(b.id, true)', MAIN)
        self.assertIn('Add to Reading journal', DETAILS)
        self.assertIn('journalAdded: Boolean = false', DETAILS)
        self.assertIn('setInJournalForIds(ids, add)', MAIN)
        self.assertIn('Add to reading journal', MAIN)
        self.assertIn('Remove from reading journal', MAIN)
        self.assertIn('selectedJournalCount = selected.count { it.inJournal }', MAIN)

    def test_journal_pages_survive_book_deletion_independently(self):
        self.assertIn('journalOnly = 0', DB)
        self.assertIn('UPDATE books SET journalOnly = 1', DB)
        self.assertIn('journal://entry/', DB)
        self.assertIn('detachJournalBooks', DB)
        self.assertIn('deleteOrDetachBook', DB)
        self.assertIn('getInJournalIds', DB)
        self.assertIn('books.journalOnly = 0 AND', DB)
        self.assertIn('books WHERE journalOnly = 0', DB)
        self.assertIn('fun preserveJournalCover', (SRC / 'AppFiles.kt').read_text())
        self.assertIn('preserveJournalCover(ctx, b)', MAIN)
        self.assertIn('preserveJournalCover(ctx, target)', MAIN)
        self.assertIn('AppFiles.delete(ctx, target, keepCover = target.inJournal && journalCover == null)', MAIN)
        self.assertIn('dao.deleteOrDetachBook(target.id)', MAIN)
        self.assertIn('Books in the reading journal keep their journal page', MAIN)
        self.assertIn('Its reading journal page, cover, rating, notes, thoughts, opinions and quotes stay in the journal.', MAIN)
        self.assertIn('This journal page keeps its cover and everything you wrote.', JOURNAL)
        self.assertIn('Remove this journal page?', JOURNAL)
        self.assertIn('if (book.journalOnly) null else ({ onOpenQuote(quote) })', JOURNAL)
        self.assertIn('dao.countCoverReferences(cover) == 0', JOURNAL)

    def test_journal_add_opens_library_pick_mode(self):
        self.assertIn('var journalPickMode by remember { mutableStateOf(false) }', MAIN)
        self.assertIn('onAddBooks = {', MAIN)
        self.assertIn('journalPickMode = true', MAIN)
        self.assertIn('title={ Text(if (journalPickMode) "Add to journal"', MAIN)
        self.assertIn('Pick a book from your library. It joins your journal', MAIN)
        self.assertIn('TextButton(onClick = { journalPickMode = false; showJournal = true }) { Text("Cancel") }', MAIN)
        self.assertIn('journalPickMode -> { journalPickMode = false; showJournal = true }', MAIN)
        self.assertIn('fun pickJournalBook(book: BookEntity)', MAIN)
        self.assertIn('journalPickMode = false', MAIN)
        self.assertIn('if (journalPickMode) pickJournalBook(b)', MAIN)
        self.assertIn('if (!bulkSaving && !converting && !journalPickMode)', MAIN)
        self.assertNotIn('showAddPicker', JOURNAL)

    def test_readme_and_changelog_describe_the_journal(self):
        self.assertIn('Reading journal', README)
        self.assertIn('off by default', README.lower())
        self.assertIn('+ Add', README)
        self.assertIn('takes you back to the library to pick', README)
        self.assertIn('Thoughts & opinions', README)
        self.assertIn('Add to reading journal', README)
        self.assertIn('Remove from journal', README)
        self.assertIn('Journal CSV', README)
        self.assertIn('Journal PDF', README)
        self.assertIn('dark paper', README)
        self.assertIn('dark paper', CHANGELOG)
        self.assertIn('Reading journal', CHANGELOG)


if __name__ == '__main__':
    unittest.main()