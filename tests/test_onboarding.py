"""First-run welcome, empty-library starter card and one-time tip."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
ONBOARD = (SRC / 'Onboarding.kt').read_text()
THEME = (SRC / 'AppTheme.kt').read_text()
SETTINGS = (SRC / 'AppSettingsSheet.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
README = (ROOT / 'README.md').read_text()


class OnboardingWiringTest(unittest.TestCase):
    def test_welcome_offers_real_first_actions_and_can_be_skipped(self):
        for token in ('internal fun WelcomeTutorialDialog(', 'Button(onClick = onAddFolder',
                      'OutlinedButton(onClick = onAddFile', 'OutlinedButton(onClick = onRestore',
                      'Text("Skip")', 'Text("Add Folder")', 'Text("Add File")',
                      'Text("Restore a backup")', 'Welcome to LivreCat'):
            self.assertIn(token, ONBOARD)

    def test_welcome_has_two_pages_with_restore_steps_and_reader_basics(self):
        for token in ('var page by remember { mutableStateOf(0) }',
                      'if (page == 0) "Welcome to LivreCat" else "Reader basics"',
                      '1 of 2 · Your books', '2 of 2 · Reading your books',
                      'Text("Next")', 'Text("Back")', 'Text("Got it")',
                      'mutableStateOf(0)', 'key(page)'):
            self.assertIn(token, ONBOARD)
        # First page explains how restoring works, not just offering the button.
        first = ONBOARD.split('} else {', 1)[0]
        for text in ('Restore a backup', 'Settings → Back up', 'never touches your original book files',
                     'On a new phone', 'Include book files', 'New EPUB file', 'New & import'):
            self.assertIn(text, first)
        # Second page carries the reader's everyday controls.
        second = ONBOARD.split('} else {', 1)[1].split('You can reopen this', 1)[0]
        for text in ('Open a book', 'Reader controls', 'PDFs and comics', 'In the library',
                     'bookmark', '⋮ menu', 'double-tap zoom', 'Long-press a cover'):
            self.assertIn(text, second)
        # Page navigation is handled by the dialog's own buttons.
        self.assertIn('Button(onClick = { page = 1 }) { Text("Next") }', ONBOARD)
        self.assertIn('TextButton(onClick = { page = 0 }) { Text("Back") }', ONBOARD)
        self.assertIn('Button(onClick = onDismiss) { Text("Got it") }', ONBOARD)

    def test_welcome_shows_once_and_can_be_replayed_from_settings(self):
        for token in ('hasSeenTutorial(', 'saveTutorialSeen(', 'KEY_TUTORIAL_SEEN'):
            self.assertIn(token, THEME)
        self.assertIn('!ThemePrefs.hasSeenTutorial(ctx)', MAIN)
        self.assertIn('if (showTutorial) WelcomeTutorialDialog(', MAIN)
        self.assertIn('showTutorial = false\n        ThemePrefs.saveTutorialSeen(ctx, true)', MAIN)
        self.assertIn('Text("Show welcome tour"', SETTINGS)
        self.assertIn('onReplayTutorial: () -> Unit = {}', SETTINGS)
        self.assertIn('{ showSet = false; showTutorial = true }', MAIN)

    def test_empty_library_starter_card_and_tip_are_dismissible(self):
        self.assertIn('internal fun EmptyLibraryStarterCard(', ONBOARD)
        self.assertIn('internal fun LibraryTipCard(', ONBOARD)
        self.assertIn('"Start your library"', ONBOARD)
        self.assertIn('Text("Dismiss")', ONBOARD)
        self.assertIn('Text("Got it")', ONBOARD)
        self.assertIn('isEmptyStarterDismissed(', THEME)
        self.assertIn('saveEmptyStarterDismissed(', THEME)
        self.assertIn('hasSeenLibraryTip(', THEME)
        self.assertIn('saveSeenLibraryTip(', THEME)
        self.assertIn('if (showStarter) {', MAIN)
        self.assertIn('LibraryTipCard(onDismiss = {', MAIN)

    def test_guides_and_readme_cover_the_welcome(self):
        for text in (GUIDE, DOC):
            self.assertIn('First-run welcome', text)
            self.assertIn('Show welcome tour', text)
            self.assertIn('starter card', text)
            self.assertIn('long-pressing a cover selects several books', text)
            self.assertIn('Add Folder', text)
            self.assertIn('Restore a backup', text)
        self.assertIn('first-run welcome', README)
        self.assertIn('two-page', README)
        self.assertIn('Reader basics', DOC)
        self.assertIn('Settings → Back up', DOC)


if __name__ == '__main__':
    unittest.main()
