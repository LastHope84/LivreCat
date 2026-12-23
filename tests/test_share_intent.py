"""LivreCat must appear in Android's share sheet and Open with menu."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MANIFEST_PATH = ROOT / 'app/src/main/AndroidManifest.xml'
MANIFEST = MANIFEST_PATH.read_text()
MAIN = (ROOT / 'app/src/main/java/com/example/myebookapp/MainActivity.kt').read_text()
IMPORT = (ROOT / 'app/src/main/java/com/example/myebookapp/ExternalImport.kt').read_text()
GUIDE = (ROOT / 'app/src/main/java/com/example/myebookapp/UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()

ANDROID = '{http://schemas.android.com/apk/res/android}'


class ShareIntentTest(unittest.TestCase):
    def setUp(self):
        self.root = ET.parse(MANIFEST_PATH).getroot()
        activity = self.root.find('.//activity')
        self.filters = activity.findall('intent-filter')

    def _filters_with_action(self, action):
        found = []
        for f in self.filters:
            actions = [a.get(ANDROID + 'name') for a in f.findall('action')]
            if action in actions:
                found.append(f)
        return found

    def _mimes(self, f):
        return {d.get(ANDROID + 'mimeType') for d in f.findall('data') if d.get(ANDROID + 'mimeType')}

    def test_share_receives_text_html_xml_and_unknown_files(self):
        sends = self._filters_with_action('android.intent.action.SEND')
        self.assertTrue(sends)
        mimes = set().union(*(self._mimes(f) for f in sends))
        for expected in ('application/epub+zip', 'application/pdf', 'text/plain', 'text/html',
                         'application/xhtml+xml', 'application/x-fictionbook+xml',
                         'application/msword',
                         'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
                         'application/rtf', 'text/rtf',
                         'application/vnd.oasis.opendocument.text',
                         'application/octet-stream'):
            self.assertIn(expected, mimes)

    def test_share_multiple_is_registered(self):
        multi = self._filters_with_action('android.intent.action.SEND_MULTIPLE')
        self.assertTrue(multi)
        mimes = self._mimes(multi[0])
        self.assertIn('application/epub+zip', mimes)
        self.assertIn('text/plain', mimes)
        self.assertIn('application/octet-stream', mimes)
        self.assertIn('*/*', mimes)

    def test_share_accepts_any_file_type_from_chrome(self):
        sends = self._filters_with_action('android.intent.action.SEND')
        mimes = set().union(*(self._mimes(f) for f in sends))
        self.assertIn('*/*', mimes)
        self.assertIn('text/html', mimes)

    def test_view_handles_new_formats_by_mime_and_extension(self):
        views = self._filters_with_action('android.intent.action.VIEW')
        mimes = set().union(*(self._mimes(f) for f in views))
        for expected in ('text/plain', 'text/html', 'application/xhtml+xml',
                         'application/x-fictionbook+xml', 'application/msword',
                         'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
                         'application/vnd.oasis.opendocument.text', 'application/octet-stream'):
            self.assertIn(expected, mimes)
        patterns = {d.get(ANDROID + 'pathPattern') for f in views for d in f.findall('data')
                    if d.get(ANDROID + 'pathPattern')}
        for ext in ('txt', 'html', 'htm', 'xhtml', 'fb2', 'docx', 'doc', 'rtf', 'odt', 'zip', 'rar'):
            self.assertIn('.*\\\\.' + ext, patterns)
            self.assertIn('.*\\\\.' + ext.upper(), patterns)

    def test_handler_imports_files_text_and_multiple_streams(self):
        self.assertIn('Intent.ACTION_SEND_MULTIPLE ->', MAIN)
        self.assertIn('private fun sentFiles(i: Intent): List<Uri>', MAIN)
        self.assertIn('private fun importAndOpen(uris: List<Uri>)', MAIN)
        self.assertIn('ExternalImport.importSharedText(applicationContext, text)', MAIN)
        self.assertIn('suspend fun importSharedText(context: Context, text: String)', IMPORT)
        self.assertIn('TextEpubConverter', IMPORT)
        self.assertIn('getParcelableArrayListExtra', MAIN)

    def test_guide_mentions_the_share_menu(self):
        for text in (GUIDE, DOC):
            self.assertIn("Share menu", text)
            self.assertIn('share plain text', text)
            self.assertIn('several files at once', text)


if __name__ == '__main__':
    unittest.main()
