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


if __name__ == '__main__':
    unittest.main()
