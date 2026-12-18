"""A theme change has to reach the page, not just the furniture around it.

Readium 3.1.2 injects a page's CSS variables only when the page is loaded,
and updates an open page in place for the font size only. Changing the page
theme therefore repainted the window, the bars and the warm tint while the
text kept the old theme until the chapter was turned. Toggling tint and dark
left the two halves disagreeing — the well-done turkey.

Two guards here, one behavioural and one structural:
- every page theme names explicit background and text colours, because
  Readium merges preferences and keeps whatever an update leaves unset;
- an appearance change reloads the current page, in both directions.
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
OVERLAYS = (SRC / 'ReaderOverlays.kt').read_text()
READER = (SRC / 'ReaderActivity.kt').read_text()
THEME = (SRC / 'AppTheme.kt').read_text()
TRANSLATE = (SRC / 'ReaderTranslationDialog.kt').read_text()


def theme_colours():
    """name -> (windowBgInt, hex previewFg) for each ReaderPageTheme value."""
    found = {}
    pattern = re.compile(
        r'(\w+)\("[^"]+", Color\(0xFF[0-9A-Fa-f]{6}\), Color\(0xFF([0-9A-Fa-f]{6})\), '
        r'(0x[0-9A-Fa-f]+)\.toInt\(\)'
    )
    for name, fg, bg in pattern.findall(OVERLAYS):
        found[name] = (int(bg, 16), fg)
    return found


class ExplicitColoursTest(unittest.TestCase):
    def test_every_theme_names_both_colours(self):
        self.assertEqual(set(theme_colours()),
                         {'LIGHT', 'SEPIA', 'DARK', 'AMOLED', 'EINK'})

    def test_preferences_send_the_theme_colours_explicitly(self):
        # A null here is not "use my theme"; Readium keeps the previous value.
        self.assertIn('val customBg = ReadiumColor(pageTheme.windowBgInt)', OVERLAYS)
        self.assertIn('val customText = ReadiumColor(pageTheme.previewFg.toArgb())', OVERLAYS)
        self.assertNotIn('ReaderPageTheme.EINK -> ReadiumColor', OVERLAYS)

    def test_the_colours_agree_with_the_preview(self):
        # The preview box in the appearance sheet shows previewBg/previewFg,
        # so windowBgInt has to equal previewBg or the page stops looking
        # like the chip that was tapped.
        pattern = re.compile(
            r'(\w+)\("[^"]+", Color\(0xFF([0-9A-Fa-f]{6})\), Color\(0xFF[0-9A-Fa-f]{6}\), '
            r'(0x[0-9A-Fa-f]+)\.toInt\(\)'
        )
        for name, bg_hex, bg_int in pattern.findall(OVERLAYS):
            self.assertEqual(int(bg_int, 16), int('FF' + bg_hex, 16), name)


class ReloadTest(unittest.TestCase):
    def test_appearance_change_rebuilds_the_navigator(self):
        # Readium injects a page's CSS variables at load time and updates an
        # open page in place only for the font size. Navigating to the same
        # locator merely scrolls the loaded page, so the only way to repaint
        # it — and the neighbours held in the pager — is fresh page loads:
        # a new navigator fragment whose initial locator is where the reader
        # already is.
        self.assertIn('private fun applyAllSettings(reloadPage: Boolean = false)', READER)
        self.assertIn('if (reloadPage) scheduleAppearanceReload()', READER)
        self.assertIn('private fun scheduleAppearanceReload()', READER)
        self.assertIn('private fun reloadNavigatorWithCurrentTheme()', READER)
        self.assertIn('attachNavigator(pub, locator, readerFileUri ?: return)', READER)
        self.assertIn('initialLocator = initialLocator', READER)

    def test_no_scroll_only_reload_remains(self):
        # The first attempt scrolled to the page start and back; that left
        # the turkey in place, because go() never re-serves the document.
        self.assertNotIn('locator.copy(locations = locator.locations.copy(progression = 0.0', READER)

    def test_rebuild_keeps_one_set_of_collectors(self):
        # The quotes flow and the locator collector hang off the navigator
        # instance. Rebuilt live without renewing their scope, a second
        # attach would double every decoration and every position save.
        self.assertIn('navigatorViewScope?.cancel()', READER)
        self.assertGreaterEqual(READER.count('viewScope.launch'), 3)
        self.assertIn('viewScope.launch {\n                    decorationDao.observeQuotes', READER)
        self.assertIn('viewScope.launch {\n                currentLocator.drop(1).collect', READER)

    def test_the_navigator_scope_does_not_borrow_the_activity_job(self):
        # CoroutineScope(lifecycleScope.coroutineContext) keeps the context's
        # own Job, so cancel() would cancel lifecycleScope for the rest of the
        # session. The rebuild scope is a SupervisorJob child of it.
        self.assertNotIn('CoroutineScope(lifecycleScope.coroutineContext)', READER)
        self.assertIn('SupervisorJob(lifecycleScope.coroutineContext[Job])', READER)

    def test_the_sheet_asks_for_a_reload_only_for_appearance(self):
        self.assertIn('val reload = updated.isAppearanceChange(settings)', READER)
        self.assertIn('applyAllSettings(reloadPage = reload)', READER)

    def test_native_settings_do_not_reload(self):
        # Brightness, tint and toggles are painted by the window itself; a
        # reload for them would make the slider stutter for nothing.
        self.assertRegex(READER, r'isAppearanceChange.*\n(?:.*\n){0,3}.*pageMargins')
        body = READER.split('fun ReaderSettings.isAppearanceChange')[1].split('private fun applyWindowSettings')[0]
        for field in ('pageTheme', 'font', 'fontSize', 'lineHeight', 'pageMargins', 'scrollMode', 'twoPage'):
            self.assertIn(field, body)
        for field in ('warmTint', 'brightness'):
            self.assertNotIn(field, body)


class ChromeTest(unittest.TestCase):
    def test_the_reader_chrome_draws_its_own_colours(self):
        for field in ('chromeSurface', 'chromeOnSurface'):
            self.assertIn(field, OVERLAYS)
        self.assertIn('containerColor = settings.pageTheme.chromeSurface', OVERLAYS)
        self.assertIn('LocalContentColor provides theme.chromeOnSurface', READER)
        # The bars themselves must sit on the theme's tones too, not on the
        # app scheme's surface.
        self.assertGreaterEqual(OVERLAYS.count('color = pageTheme.chromeSurface'), 2)
        self.assertIn('monoSurface = if (theme == ReaderPageTheme.EINK) theme.chromeSurface else null', READER)
        self.assertIn('if (monoSurface != null && monoOnSurface != null)', THEME)

    def test_the_reader_owns_its_window(self):
        self.assertIn('ownsWindowBars: Boolean = true', THEME)
        self.assertIn('if (ownsWindowBars && !view.isInEditMode)', THEME)
        self.assertGreaterEqual(READER.count('ownsWindowBars = false'), 3)

    def test_the_bookmark_corner_is_wrapped(self):
        # Unwrapped it fell back to Material's baseline scheme, purple.
        corner = READER.split('val bookmarkCorner')[1].split('rootLayout.addView(fragmentContainer)')[0]
        self.assertIn('MyEbookTheme(', corner)
        self.assertIn('tint = theme.chromeOnSurface', corner)
        self.assertNotIn('tint = MaterialTheme.colorScheme.primary', corner)

    def test_the_translate_dialog_follows_the_reader(self):
        self.assertIn('forceDark = settings.pageTheme.isDarkChrome', READER)
        self.assertIn('ownsWindowBars = false', TRANSLATE)


class EinkRoutingTest(unittest.TestCase):
    def test_every_page_turn_honours_eink(self):
        # The five explicit turns, plus the two jumps that used the default.
        self.assertGreaterEqual(READER.count("settings.pageTheme != ReaderPageTheme.EINK"), 6)

    def test_edge_taps_do_not_animate_on_eink(self):
        # Readium's own adapter takes its animation switch at construction, so
        # it cannot be told about a theme chosen mid-book. The reader carries
        # its own edge-tap listener and keeps its switch current.
        self.assertIn('class EInkEdgeTapAdapter(', READER)
        self.assertIn('edgeTapAdapter?.animated = settings.pageTheme != ReaderPageTheme.EINK', READER)
        self.assertNotIn('DirectionalNavigationAdapter', READER)

    def test_quote_and_bookmark_jumps_do_not_animate_on_eink(self):
        self.assertEqual(READER.count('nav.go(locator, animated = settings.pageTheme != ReaderPageTheme.EINK)'), 2)

    def test_eink_bars_cast_no_shadow(self):
        self.assertGreaterEqual(OVERLAYS.count('if (pageTheme == ReaderPageTheme.EINK) 0.dp else 6.dp'), 2)

    def test_eink_bars_chrome_is_pure_black_and_white(self):
        self.assertIn('EINK("E-Ink", Color(0xFFFFFFFF), Color(0xFF000000), 0xFFFFFFFF.toInt(), false, Color(0xFFFFFFFF), Color(0xFF000000))', OVERLAYS)


if __name__ == '__main__':
    unittest.main()
