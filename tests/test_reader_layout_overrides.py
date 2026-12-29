"""The layout sliders set the page, not a suggestion on top of the book.

An EPUB can embed its own line-height, font size and margins. Readium only
sent the app's line-height/publisher-style override when the slider was away
from its default, and its own descendant overrides dropped `!important`, so a
book's spacing became the baseline (a book at line-height 2 still looked like
2 when the slider said 1).

Guards here:
- every layout preference is sent from the settings, even defaults, with
  publisher styles off so Readium's advanced overrides are active;
- the app's copy of Readium's after.css closes the gap for books that mark
  their spacing `!important` or use an inline style, in every layout variant.
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
OVERLAYS = (SRC / 'ReaderOverlays.kt').read_text()
ASSETS = ROOT / 'app/src/main/assets/readium/readium-css'
VARIANTS = [
    'ReadiumCSS-after.css',
    'rtl/ReadiumCSS-after.css',
    'cjk-horizontal/ReadiumCSS-after.css',
    'cjk-vertical/ReadiumCSS-after.css',
]


def preferences_body():
    start = OVERLAYS.index('fun toEpubPreferences(): EpubPreferences')
    end = OVERLAYS.index('object ReaderSettingsStore', start)
    return OVERLAYS[start:end]


class PreferencesTest(unittest.TestCase):
    def test_custom_style_always_sends_layout_options(self):
        body = preferences_body()
        self.assertIn('val original = originalBookStyle', body)
        for line in ('fontSize = if (original) null else fontSize,',
                     'lineHeight = if (original) null else lineHeight,',
                     'pageMargins = if (original) null else pageMargins,',
                     'publisherStyles = original'):
            self.assertIn(line, body)

    def test_original_style_unsets_app_typography(self):
        body = preferences_body()
        self.assertIn('fontFamily = if (original) null else font.family,', body)
        # publisherStyles = true (original) turns Readium's advanced mode off,
        # which also switches off the app's stylesheet overrides.
        self.assertIn('publisherStyles = original', body)
        self.assertNotIn('customTypography', body)

    def test_theme_still_sends_its_explicit_colours(self):
        body = preferences_body()
        self.assertIn('val customBg = ReadiumColor(pageTheme.windowBgInt)', body)
        self.assertIn('val customText = ReadiumColor(pageTheme.previewFg.toArgb())', body)

    def test_toggle_is_saved_loaded_and_reloads_the_page(self):
        overlays = OVERLAYS
        self.assertIn('originalBookStyle = p.getBoolean("originalBookStyle", false)', overlays)
        self.assertIn('.putBoolean("originalBookStyle", s.originalBookStyle)', overlays)
        self.assertIn('ToggleRow("Keep Original Book Style", settings.originalBookStyle)', overlays)
        reader = (SRC / 'ReaderActivity.kt').read_text()
        body = reader.split('fun ReaderSettings.isAppearanceChange')[1].split('private fun applyWindowSettings')[0]
        self.assertIn('originalBookStyle != other.originalBookStyle', body)

    def test_layout_controls_are_disabled_in_original_style(self):
        overlays = OVERLAYS
        self.assertGreaterEqual(overlays.count('enabled = !settings.originalBookStyle'), 4)


class StylesheetTest(unittest.TestCase):
    def test_every_layout_keeps_the_override_stylesheet(self):
        for variant in VARIANTS:
            path = ASSETS / variant
            self.assertTrue(path.exists(), f'missing {variant}')
            css = path.read_text()
            # The stock Readium sheet is still underneath; our rules are last.
            self.assertIn('--USER__lineHeight', css)
            marker = "LivreCat: the reader's layout controls"
            self.assertIn(marker, css)
            self.assertGreater(css.index(marker), css.index('--USER__lineHeight'))

    def test_line_height_overrides_book_important_and_ids(self):
        css = (ASSETS / 'ReadiumCSS-after.css').read_text()
        rule = css.split('LivreCat: the reader\'s layout controls')[1]
        self.assertRegex(rule, r'--USER__lineHeight.*body.*\*\s*:not\(#_livrecat_\)')
        self.assertIn('line-height: inherit !important;', rule)
        # Headings and sub/sup keep their own vertical rhythm.
        for tag in ('h1', 'h2', 'h3', 'sub', 'sup'):
            self.assertIn(f':not({tag})', rule)

    def test_font_size_and_page_margins_are_authoritative(self):
        rule = (ASSETS / 'ReadiumCSS-after.css').read_text().split(
            "LivreCat: the reader's layout controls")[1]
        self.assertIn('--USER__fontSize', rule)
        self.assertIn('font-size: 1rem !important;', rule)
        self.assertIn('readium-advanced-on][style*="--USER__pageMargins"] body', rule)
        self.assertIn('margin: 0 auto !important;', rule)
        self.assertIn('padding: 0 calc(var(--RS__pageGutter) * var(--USER__pageMargins)) !important;', rule)

    def test_override_uses_specificity_lift_to_beat_id_selectors(self):
        for variant in VARIANTS:
            rule = (ASSETS / variant).read_text().split(
                "LivreCat: the reader's layout controls")[1]
            self.assertIn(':not(#_livrecat_):not(#_livrecat_)', rule)


if __name__ == '__main__':
    unittest.main()
