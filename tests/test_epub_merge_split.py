"""Guardrails for the merge/split tools: archives, library copies and menus."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
IMPL = (SRC / 'EpubMergeSplit.kt').read_text()
SPLIT = (SRC / 'EpubSplitDialog.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
READER = (SRC / 'ReaderActivity.kt').read_text()
OVERLAYS = (SRC / 'ReaderOverlays.kt').read_text()
DAO = (SRC / 'BookDatabase.kt').read_text()
UNIT = (ROOT / 'app/src/test/java/com/example/myebookapp/EpubMergeSplitTest.kt').read_text()


class MergeSplitCoreTest(unittest.TestCase):
    def test_split_keeps_resources_and_filters_spine_and_contents(self):
        self.assertIn('internal fun splitArchive(', IMPL)
        self.assertIn('EpubArchive.repack(zip, out, changed)', IMPL)
        self.assertIn('filterNav(navDoc, base, allSpinePaths, allowed)', IMPL)
        self.assertIn('filterNcx(navDoc, base, allSpinePaths, allowed)', IMPL)
        self.assertIn('setDcText(doc, metadata, "title", partTitle)', IMPL)

    def test_merge_builds_one_package_with_prefixed_folders(self):
        self.assertIn('internal fun mergeArchives(', IMPL)
        self.assertIn('val folder = "book-${index + 1}"', IMPL)
        self.assertIn('ManifestOut("nav", "nav.xhtml", "application/xhtml+xml", "nav")', IMPL)
        self.assertIn('ManifestOut("ncx", "toc.ncx", "application/x-dtbncx+xml", null)', IMPL)
        self.assertIn('mergedOpf(uid, finalTitle, authors', IMPL)
        self.assertIn('fun mergedHref(locatorHref: String): String?', IMPL)

    def test_library_split_copies_highlights_bookmarks_progress_and_shelves(self):
        start = IMPL.index('suspend fun split(')
        body = IMPL[start:IMPL.index('suspend fun merge(', start)]
        for token in ('chapterIndexOfLocator', 'dao.copyCustomShelfMemberships(book.id, id)',
                      'dao.insertQuotes(partQuotes)', 'dao.insertBookmarks(partBookmarks)',
                      'lastLocatorJson = if (holdsCurrent) book.lastLocatorJson else null',
                      'progressPercent = if (holdsCurrent) book.progressPercent else 0.0'):
            self.assertIn(token, body)

    def test_library_merge_carries_data_from_every_source(self):
        start = IMPL.index('suspend fun merge(')
        body = IMPL[start:]
        for token in ('remapLocator(source.lastLocatorJson', 'dao.copyCustomShelfMemberships(source.id, id)',
                      'remapLocator(quote.locatorJson, map)', 'remapLocator(mark.locatorJson, map)',
                      'val locator = newestIndex'):
            self.assertIn(token, body)
        self.assertIn('The original books are still in your library', IMPL)

    def test_dao_has_the_needed_reads_and_batch_inserts(self):
        self.assertIn('suspend fun getBookmarksForBookOnce(bookId: Long)', DAO)
        self.assertIn('suspend fun insertQuotes(quotes: List<QuoteEntity>)', DAO)
        self.assertIn('suspend fun insertBookmarks(bookmarks: List<BookmarkEntity>)', DAO)


class MergeSplitUiTest(unittest.TestCase):
    def test_split_dialog_and_editor_menu(self):
        self.assertIn('internal fun EpubSplitDialog(', SPLIT)
        self.assertIn('Split into ${selected.size + 1} parts', SPLIT)
        self.assertIn('EpubSplitDialog(', READER)
        self.assertIn('EpubMergeSplit.split(this@ReaderActivity, splitBook, starts)', READER)
        self.assertIn('onSplitBook: (() -> Unit)? = null', OVERLAYS)
        self.assertIn('text = { Text("Split book…") }', OVERLAYS)
        self.assertIn('onSplitBook = if (bookEntity?.format == "EPUB" && advancedEditing)', READER)

    def test_merge_action_and_dialog(self):
        self.assertIn('selectedEpubCount == selIds.size', MAIN)
        self.assertIn('Merge into one book…', MAIN)
        self.assertIn('showMergeDialog', MAIN)
        self.assertIn('EpubMergeSplit.merge(ctx, books, mergeTitle, mergeAuthor)', MAIN)
        self.assertIn('mergeCandidates = mergeCandidates.toMutableList().apply { add(index - 1, removeAt(index)) }', MAIN)

    def test_jvm_tests_exist(self):
        self.assertIn('class EpubMergeSplitTest', UNIT)
        self.assertIn('splitCutsSpineAndContentsAndKeepsResources', UNIT)
        self.assertIn('mergeCreatesOneBookWithBothSpinesAndNestedContents', UNIT)


if __name__ == '__main__':
    unittest.main()
