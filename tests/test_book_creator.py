"""Create a new EPUB: editor, Markdown conversion, saving and guides."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
CREATOR = (SRC / 'BookCreator.kt').read_text()
DIALOG = (SRC / 'CreateBookDialog.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
CONV = (SRC / 'TextEpubConverter.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
README = (ROOT / 'README.md').read_text()
UNIT = (ROOT / 'app/src/test/java/com/example/myebookapp/BookCreatorTest.kt').read_text()


class BookCreatorWiringTest(unittest.TestCase):
    def test_creator_builds_epub_with_chapters_cover_and_stylesheet(self):
        for token in ('object BookCreator', 'data class DraftChapter', 'data class DraftBook',
                      'fun validate(', 'fun buildEpub(', 'fun markdownToHtml(',
                      'fun loadCover(', 'suspend fun saveToLibrary(',
                      'TextEpubConverter.buildEpub(book)', 'created_epubs',
                      'const val SOURCE_FORMAT = "CREATED"', 'const val DOWNLOADS_FOLDER = "Created"',
                      'ImportCopies.save(context, file, listOf(DOWNLOADS_FOLDER))',
                      'sourceFormat = SOURCE_FORMAT'):
            self.assertIn(token, CREATOR)
        self.assertIn('val stylesheet: String? = null', CONV)
        self.assertIn('book.stylesheet?.takeIf { it.isNotBlank() } ?: STYLE_CSS', CONV)

    def test_editor_has_fields_chapters_cover_and_css(self):
        for token in ('internal fun CreateBookDialog(', '"Create a new EPUB"',
                      'label = { Text("Title") }', 'label = { Text("Author (optional)") }',
                      'label = { Text("Language (for example en or it)") }',
                      '"Choose cover"', 'Text("+ Add chapter")', 'Text("Remove")',
                      'Text("↑")', 'Text("↓")', '"Edit CSS"',
                      'Text("Reset to default CSS")', '"Save to library"',
                      'BookCreator.validate(d)', 'BookCreator.saveToLibrary(context, d)'):
            self.assertIn(token, DIALOG)
        self.assertIn('ActivityResultContracts.GetContent()', DIALOG)

    def test_library_menu_opens_the_new_book_editor(self):
        self.assertIn('Text("New EPUB file")', MAIN)
        self.assertIn('if (showCreateBook) CreateBookDialog(', MAIN)
        self.assertIn('showCreateBook = false', MAIN)
        # New & import must be visible without hunting for a collapsed heading.
        self.assertIn('var newExpanded by rememberSaveable { mutableStateOf(true) }', MAIN)
        self.assertIn('DrawerSectionHeader("New & import", newExpanded)', MAIN)
        self.assertIn('var addExpanded by rememberSaveable { mutableStateOf(true) }', MAIN)

    def test_guides_and_readme_describe_create_a_new_epub(self):
        for text in (GUIDE, DOC):
            self.assertIn('Create a new EPUB', text)
            self.assertIn('New & import', text)
            self.assertIn('New EPUB file', text)
            self.assertIn('**bold**', text)
            self.assertIn('Stylesheets', text)
            self.assertIn('Downloads/MyEbookApp/Created', text)
            self.assertIn('Created shelf', text)
        self.assertIn('Create a new EPUB', README)
        for name in ('validationNeedsATitleAndText', 'markdownBecomesSafeFormattedHtml',
                     'buildCreatesRealEpubWithChaptersCoverAndCss',
                     'defaultCssIsUsedWhenNoStylesheetIsGiven'):
            self.assertIn(name, UNIT)


if __name__ == '__main__':
    unittest.main()
