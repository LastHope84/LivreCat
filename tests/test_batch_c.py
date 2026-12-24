"""Guardrails for Batch C: text-format imports and highlight/bookmark exports."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
CONV = (SRC / 'TextEpubConverter.kt').read_text()
DOC_CONV = (SRC / 'DocumentEpubConverter.kt').read_text()
IMPORT = (SRC / 'ExternalImport.kt').read_text()
NOTES = (SRC / 'NotesFormat.kt').read_text()
EXPORT = (SRC / 'NotesExport.kt').read_text()
QUOTES = (SRC / 'QuotesSheet.kt').read_text()
BOOKMARKS = (SRC / 'BookmarksSheet.kt').read_text()
ALL_MARKS = (SRC / 'AllBookmarksSheet.kt').read_text()
SETTINGS = (SRC / 'AppSettingsSheet.kt').read_text()
PATHS = (ROOT / 'app/src/main/res/xml/file_paths.xml').read_text()
GRADLE = ((ROOT / 'app/build.gradle.kts').read_text() if (ROOT / 'app/build.gradle.kts').exists() else (ROOT / 'app/build.gradle').read_text())
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
ROADMAP = (ROOT / 'docs/ROADMAP.md').read_text()


class TextImportTest(unittest.TestCase):
    def test_converter_handles_all_three_formats(self):
        self.assertIn('object TextEpubConverter', CONV)
        for ext in ('"docx"', '"doc"', '"rtf"', '"odt"'):
            self.assertIn(ext, CONV)
        self.assertIn('object DocumentEpubConverter', DOC_CONV)
        for fn in ('convertDocx(', 'convertOdt(', 'convertRtf(', 'convertDoc('):
            self.assertIn(fn, DOC_CONV)
        self.assertIn('internal fun convertTxt(', CONV)
        self.assertIn('internal fun convertHtml(', CONV)
        self.assertIn('internal fun convertFb2(', CONV)
        self.assertIn('internal fun buildEpub(', CONV)
        self.assertIn('jsoup', GRADLE)

    def test_txt_line_breaks_do_not_use_br_elements(self):
        # WebView text selection glitches across <br> elements; converted TXT
        # lines are separate paragraph blocks instead.
        self.assertNotIn('joinToString("<br/>") { line ->', CONV)
        self.assertIn('"<p$cls>"', CONV)
        self.assertIn('p.line { margin: 0; text-align: start; }', CONV)
        self.assertIn('p.line.end { margin-bottom: 0.8em; }', CONV)

    def test_import_converts_text_formats_into_epub_entries(self):
        self.assertIn('if (TextEpubConverter.supports(extension)) {', IMPORT)
        self.assertIn('val converted = TextEpubConverter.convert(context, uri, name)', IMPORT)
        self.assertIn('ImportCopies.save(context, converted)', IMPORT)
        self.assertIn('format = "EPUB",', IMPORT)
        self.assertIn('TXT, HTML, FB2, DOC, DOCX, RTF or ODT', IMPORT)

    def test_kotlin_conversion_tests_exist(self):
        unit = (ROOT / 'app/src/test/java/com/example/myebookapp/TextEpubConverterTest.kt').read_text()
        for name in ('txtBecomesEpubWithChaptersAndEscapedText', 'htmlIsCleanedAndSplitIntoChapters',
                     'fb2CarriesMetadataChaptersAndCover', 'supportsTheTextFormats',
                     'txtLineBreaksUseParagraphBlocksNotBrElements'):
            self.assertIn(name, unit)
        office = (ROOT / 'app/src/test/java/com/example/myebookapp/OfficeEpubConverterTest.kt').read_text()
        for name in ('docxKeepsMetadataHeadingsFormattingTableAndImage',
                     'odtKeepsMetadataHeadingsSpansListsTablesAndImage',
                     'rtfKeepsInfoHeadingsFormattingAndAccents',
                     'docReadsWord97CompoundFileText'):
            self.assertIn(name, office)


class ExportTest(unittest.TestCase):
    def test_markdown_formatters(self):
        for token in ('fun highlightsForBook(', 'fun allHighlights(', 'fun bookmarksForBook(',
                      'fun allBookmarks(', 'fun bookmarksFromRows('):
            self.assertIn(token, NOTES)
        self.assertIn('**Note:**', NOTES)
        self.assertIn('> ${line.trim()}', NOTES)

    def test_share_and_downloads_copy(self):
        self.assertIn('object NotesExport', EXPORT)
        for token in ('shareBookHighlights(', 'shareBookBookmarks(', 'shareAllHighlights(',
                      'shareAllBookmarks(', 'shareAllBookmarksFromRows('):
            self.assertIn(token, EXPORT)
        self.assertIn('ImportCopies.save(context, file)', EXPORT)
        self.assertIn('FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)', EXPORT)
        self.assertIn('Intent.ACTION_SEND', EXPORT)
        self.assertIn('type = "text/markdown"', EXPORT)
        self.assertIn('<cache-path name="exports" path="exports/" />', PATHS)

    def test_export_buttons_in_sheets_and_settings(self):
        self.assertIn('NotesExport.shareBookHighlights(ctx, book, quotes)', QUOTES)
        self.assertIn('Text("Export")', QUOTES)
        self.assertIn('NotesExport.shareBookBookmarks(ctx, book, bookmarks)', BOOKMARKS)
        self.assertIn('NotesExport.shareAllBookmarksFromRows(ctx, bookmarks)', ALL_MARKS)
        self.assertIn('NotesExport.shareAllHighlights(context)', SETTINGS)
        self.assertIn('NotesExport.shareAllBookmarks(context)', SETTINGS)
        self.assertIn('Text("Export Highlights")', SETTINGS)
        self.assertIn('Text("Export Bookmarks")', SETTINGS)

    def test_kotlin_export_tests_exist(self):
        unit = (ROOT / 'app/src/test/java/com/example/myebookapp/NotesFormatTest.kt').read_text()
        self.assertIn('class NotesFormatTest', unit)
        self.assertIn('bookHighlightsIncludeNotesAndDates', unit)


class BatchCDocsTest(unittest.TestCase):
    def test_guide_and_roadmap(self):
        for text in (GUIDE, DOC):
            self.assertIn('DOC, DOCX, RTF and ODT', text)
            self.assertIn('Export Highlights', text)
            self.assertIn('Export Bookmarks', text)
            self.assertIn('Markdown', text)
        for item in ('- [x] TXT, HTML and FB2', '- [x] Export highlights and notes', '- [x] Export/share bookmarks list'):
            self.assertIn(item, ROADMAP)


if __name__ == '__main__':
    unittest.main()
