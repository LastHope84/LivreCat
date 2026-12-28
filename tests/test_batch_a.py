"""Guardrails for Batch A: authors, smart shelves, global bookmarks, bulk metadata/polish."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
MAIN = (SRC / 'MainActivity.kt').read_text()
DAO = (SRC / 'BookDatabase.kt').read_text()
BROWSE = (SRC / 'BrowseSheets.kt').read_text()
SMART = (SRC / 'SmartShelves.kt').read_text()
SMART_DIALOG = (SRC / 'SmartShelfDialog.kt').read_text()
ALL_MARKS = (SRC / 'AllBookmarksSheet.kt').read_text()
BULK = (SRC / 'BulkMetadata.kt').read_text()
META_EDITOR = (SRC / 'EpubMetadataEditor.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
ROADMAP = (ROOT / 'docs/ROADMAP.md').read_text()


class AuthorPagesTest(unittest.TestCase):
    def test_author_queries_and_browse_mode(self):
        self.assertIn('suspend fun authorCounts(', DAO)
        self.assertIn('suspend fun booksByAuthor(', DAO)
        self.assertIn('"Author", "Series", "Tags", "Publishers"', MAIN)
        self.assertIn('"author" -> dao.authorCounts()', MAIN)
        self.assertIn('"author" -> dao.booksByAuthor(selection)', MAIN)
        self.assertIn('"author" -> "Authors"', MAIN)

    def test_series_missing_numbers_are_visible(self):
        self.assertIn('seriesMode: Boolean = false', BROWSE)
        self.assertIn('?: "no series number"', BROWSE)
        self.assertIn('seriesMode = mode == "series"', MAIN)


class SmartShelvesTest(unittest.TestCase):
    def test_smart_shelf_model_and_storage(self):
        self.assertIn('data class SmartShelf(', SMART)
        self.assertIn('fun summary(): String', SMART)
        self.assertIn('fun load(context: Context)', SMART)
        self.assertIn('fun save(context: Context, shelves: List<SmartShelf>)', SMART)
        self.assertIn('fun add(context: Context, shelf: SmartShelf)', SMART)
        self.assertIn('fun remove(context: Context, id: String)', SMART)
        self.assertIn('internal fun SmartShelfDialog(', SMART_DIALOG)
        self.assertIn('initial: SmartShelf? = null', SMART_DIALOG)
        self.assertIn('if (initial != null) "Edit smart shelf" else "New smart shelf"', SMART_DIALOG)
        self.assertIn('id = initial?.id ?: SmartShelves.newId()', SMART_DIALOG)
        self.assertIn('FilterChip', SMART_DIALOG)

    def test_smart_shelf_query_and_drawer(self):
        self.assertIn('fun smartPaged(status: String?, format: String?, series: String?, tag: String?, q: String', DAO)
        self.assertIn('dao.smartPaged(activeSmart.status, activeSmart.format, activeSmart.series, activeSmart.tag, smartQuery, showConvertedOriginals, sortMode, sortReversed)', MAIN)
        self.assertIn('SmartShelves.load(ctx)', MAIN)
        self.assertIn('DrawerSectionHeader("Smart shelves", smartExpanded)', MAIN)
        self.assertIn('"+ New smart shelf"', MAIN)
        self.assertIn('SmartShelves.add(ctx, shelf)', MAIN)
        self.assertIn('SmartShelves.remove(ctx, shelf.id)', MAIN)
        self.assertIn('var smartEditing by remember { mutableStateOf<SmartShelf?>(null) }', MAIN)
        self.assertIn('Text("Edit")', MAIN)
        self.assertIn('initial = editing', MAIN)
        self.assertIn('"Smart shelf updated."', MAIN)
        self.assertIn('val index = current.indexOfFirst { it.id == shelf.id }', SMART)
        self.assertIn('current.toMutableList().also { it[index] = shelf }', SMART)
        self.assertIn('val railContext = activeSmartId == null', MAIN)


class GlobalBookmarksTest(unittest.TestCase):
    def test_all_bookmarks_query_sheet_and_drawer(self):
        self.assertIn('data class BookmarkWithBook(', DAO)
        self.assertIn('fun observeAllBookmarks(): Flow<List<BookmarkWithBook>>', DAO)
        self.assertIn('fun AllBookmarksSheet(', ALL_MARKS)
        self.assertIn('allBookmarks by dao.observeAllBookmarks()', MAIN)
        self.assertIn('var bookmarksExpanded by rememberSaveable { mutableStateOf(true) }', MAIN)
        self.assertIn('DrawerSectionHeader("Bookmarks", bookmarksExpanded)', MAIN)
        self.assertIn('DrawerAction("All bookmarks (${allBookmarks.size})")', MAIN)
        smart_start = MAIN.index('DrawerSectionHeader("Smart shelves", smartExpanded)')
        bookmarks_start = MAIN.index('DrawerSectionHeader("Bookmarks", bookmarksExpanded)')
        new_start = MAIN.index('DrawerSectionHeader("New & import", newExpanded)')
        self.assertLess(smart_start, bookmarks_start)
        self.assertLess(bookmarks_start, new_start)
        self.assertNotIn('All bookmarks (${allBookmarks.size})', MAIN[smart_start:bookmarks_start])
        self.assertIn('All bookmarks (${allBookmarks.size})', MAIN[bookmarks_start:new_start])
        self.assertIn('AllBookmarksSheet(', MAIN)
        self.assertIn('dao.deleteBookmark(mark.bookmarkId)', MAIN)
        self.assertIn('openInReader(\n                    ctx, book,', MAIN)


class BulkMetadataTest(unittest.TestCase):
    def test_only_ticked_fields_change(self):
        self.assertIn('data class BulkMetadataChanges(', BULK)
        self.assertIn('fun apply(book: BookEntity): BookEntity', BULK)
        self.assertIn('if (changeSeries) updated = updated.copy(series = series.trim().ifBlank { null })', BULK)
        self.assertIn('if (changeSeriesIndex) updated = updated.copy(seriesIndex = seriesIndex.trim().toDoubleOrNull())', BULK)
        self.assertIn('internal fun BulkMetadataDialog(', BULK)
        self.assertIn('Tick the fields to change. Unticked fields keep each book\'s own value.', BULK)

    def test_bulk_action_wiring(self):
        self.assertIn('Text("Edit metadata for ${selIds.size} books…")', MAIN)
        self.assertIn('BulkMetadataDialog(', MAIN)
        self.assertIn('dao.saveEditedMetadata(', MAIN)
        self.assertIn('changes.apply(b)', MAIN)

    def test_bulk_embed_writes_metadata_and_tags_into_epubs(self):
        self.assertIn('Text("Write metadata into EPUB files…")', MAIN)
        self.assertIn('EpubMetadataEditor.writeMetadataToEpub(ctx, Uri.parse(b.uriString), req)', MAIN)
        self.assertIn('EpubEditRequest(b.title, b.author, b.publishingDate, b.publisher, b.language, cover, false, b.series, b.seriesIndex, b.tags)', MAIN)
        self.assertIn('dc:subject', META_EDITOR)
        self.assertIn('ed.tags.split(\';\', \',\')', META_EDITOR)

    def test_kotlin_unit_tests_exist(self):
        unit = (ROOT / 'app/src/test/java/com/example/myebookapp/BulkMetadataTest.kt').read_text()
        self.assertIn('class BulkMetadataTest', unit)
        self.assertIn('onlyTickedFieldsChange', unit)


class BatchADocsTest(unittest.TestCase):
    def test_guide_and_roadmap(self):
        for text in (GUIDE, DOC):
            self.assertIn('Browse by author, series, tags or publishers', text)
            self.assertIn('Smart shelves', text)
            self.assertIn('Edit beside it to change its name or filter', text)
            self.assertIn('The Bookmarks section holds All bookmarks', text)
            self.assertIn('Edit metadata for N books', text)
            self.assertIn('Write metadata into EPUB files', text)
        for item in ('- [x] Bulk metadata', '- [x] Bulk embed metadata', '- [x] Saved filters',
                     '- [x] Author pages', '- [x] Series order everywhere', '- [x] Global bookmarks'):
            self.assertIn(item, ROADMAP)


if __name__ == '__main__':
    unittest.main()
