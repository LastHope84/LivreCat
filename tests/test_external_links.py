"""Guardrails for external-link confirmation in the EPUB reader."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
READER = (ROOT / 'app/src/main/java/com/example/myebookapp/ReaderActivity.kt').read_text()
GUIDE = (ROOT / 'app/src/main/java/com/example/myebookapp/UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()


class ExternalLinkTest(unittest.TestCase):
    def test_readium_listener_shows_a_confirmation_dialog(self):
        self.assertIn('listener = object : EpubNavigatorFragment.Listener', READER)
        self.assertIn('override fun onExternalLinkActivated(url: AbsoluteUrl)', READER)
        self.assertIn('pendingExternalLink = url.toString()', READER)
        self.assertIn('pendingExternalLink?.let { link ->', READER)
        self.assertIn('Text("Open this link?")', READER)
        self.assertIn('SelectionContainer', READER)
        self.assertIn('openExternalLink(link)', READER)
        self.assertIn('Text("Cancel")', READER)

    def test_only_safe_link_schemes_are_opened(self):
        self.assertIn('private fun openExternalLink(url: String)', READER)
        self.assertIn('scheme != "http" && scheme != "https" && scheme != "mailto"', READER)
        self.assertIn('Intent.ACTION_VIEW', READER)
        self.assertIn('This link cannot be opened:', READER)

    def test_guide_describes_the_link_prompt(self):
        for text in (GUIDE, DOC):
            self.assertIn('External links', text)
            self.assertIn('shows the address first', text)
            self.assertIn('Open and Cancel' if text is GUIDE else '**Open** and **Cancel**', text)


if __name__ == '__main__':
    unittest.main()
