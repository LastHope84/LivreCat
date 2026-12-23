"""Guardrails for Word (DOC/DOCX), RTF and OpenDocument (ODT) import conversion."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
CONV = (SRC / 'DocumentEpubConverter.kt').read_text()
TEXT_CONV = (SRC / 'TextEpubConverter.kt').read_text()
IMPORT = (SRC / 'ExternalImport.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
README = (ROOT / 'README.md').read_text()
ROADMAP = (ROOT / 'docs/ROADMAP.md').read_text()
CHANGELOG = (ROOT / 'CHANGELOG.md').read_text()
MANIFEST_PATH = ROOT / 'app/src/main/AndroidManifest.xml'
ANDROID = '{http://schemas.android.com/apk/res/android}'
OFFICE_MIMES = (
    'application/msword',
    'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    'application/rtf',
    'text/rtf',
    'application/vnd.oasis.opendocument.text',
)


class OfficeFormatSourceTest(unittest.TestCase):
    def test_dispatch_and_extensions(self):
        for ext in ('"docx"', '"doc"', '"rtf"', '"odt"'):
            self.assertIn(ext, TEXT_CONV)
        self.assertIn('"docx", "doc", "rtf", "odt" -> DocumentEpubConverter.convert', TEXT_CONV)
        for marker in ('object DocumentEpubConverter', 'convertDocx', 'convertOdt',
                       'convertRtf', 'convertDoc'):
            self.assertIn(marker, CONV)

    def test_epub_builder_supports_extra_resources(self):
        self.assertIn('data class TextResource', TEXT_CONV)
        self.assertIn('val resources: List<TextResource> = emptyList()', TEXT_CONV)
        self.assertIn('book.resources.forEachIndexed', TEXT_CONV)
        self.assertIn('media-type="${xmlEscape(resource.mediaType)}"', TEXT_CONV)

    def test_parsers_cover_the_real_structures(self):
        # DOCX: OOXML body, styles, relationships/images, metadata, tables, runs.
        for token in ('word/document.xml', 'word/styles.xml', 'docProps/core.xml',
                      'word/_rels/document.xml.rels', 'renderDocxTable', 'findDocxImage',
                      '"tbl"', 'pStyle', 'blip'):
            self.assertIn(token, CONV)
        # ODT: content.xml/meta.xml, heading levels, spans, lists, tables, frames.
        for token in ('content.xml', 'meta.xml', 'outline-level', 'renderOdtTable',
                      'resolveOdtStyle', 'frame', 'imageExtension', 'list-item'):
            self.assertIn(token, CONV)
        # RTF: info block, stylesheet outline levels, hex/unicode decoding.
        for token in ('ansicpg', 'stylesheet', 'outlinelevel', 'RTF_INFO_FIELDS',
                      'Character.digit', 'rtfCharsetFor', 'emdash'):
            self.assertIn(token, CONV)
        # DOC: OLE compound file, piece table, field visibility.
        for token in ('OleCompoundFile', 'pieceTableText', '0xA5EC', 'WordDocument',
                      '0x40000000L', 'cleanDocRawText'):
            self.assertIn(token, CONV)

    def test_import_and_error_messages_mention_new_formats(self):
        self.assertIn('TextEpubConverter.supports(extension)', IMPORT)
        self.assertIn('TXT, HTML, FB2, DOC, DOCX, RTF or ODT', IMPORT)
        self.assertIn('"zip" to "CBZ"', IMPORT)
        self.assertIn('"rar" to "CBR"', IMPORT)
        self.assertIn('This archive does not contain comic page images.', IMPORT)
        self.assertIn('TXT, HTML, FB2, DOC, DOCX, RTF and ODT', GUIDE)
        self.assertIn('TXT, HTML, FB2, DOC, DOCX, RTF and ODT', DOC)
        self.assertIn('DOC, DOCX, RTF, ODT', README)
        self.assertIn('ZIP, RAR', README)
        self.assertIn('Word (DOC, DOCX), RTF and ODT', ROADMAP)
        self.assertIn('Word, RTF and OpenDocument files convert to EPUB', CHANGELOG)


class OfficeShareIntentTest(unittest.TestCase):
    def setUp(self):
        root = ET.parse(MANIFEST_PATH).getroot()
        activity = root.find('.//activity')
        self.filters = activity.findall('intent-filter')

    def _filters(self, action):
        return [f for f in self.filters
                if action in [a.get(ANDROID + 'name') for a in f.findall('action')]]

    def _mimes(self, f):
        return {d.get(ANDROID + 'mimeType') for d in f.findall('data') if d.get(ANDROID + 'mimeType')}

    def test_view_send_and_send_multiple_declare_office_types(self):
        for action in ('android.intent.action.VIEW',
                       'android.intent.action.SEND',
                       'android.intent.action.SEND_MULTIPLE'):
            filters = self._filters(action)
            self.assertTrue(filters, action)
            mimes = set().union(*(self._mimes(f) for f in filters))
            for mime in OFFICE_MIMES:
                self.assertIn(mime, mimes, (action, mime))

    def test_view_has_extension_patterns(self):
        views = self._filters('android.intent.action.VIEW')
        patterns = {d.get(ANDROID + 'pathPattern') for f in views for d in f.findall('data')
                    if d.get(ANDROID + 'pathPattern')}
        for ext in ('docx', 'doc', 'rtf', 'odt'):
            self.assertIn('.*\\\\.' + ext, patterns)
            self.assertIn('.*\\\\.' + ext.upper(), patterns)


if __name__ == '__main__':
    unittest.main()
