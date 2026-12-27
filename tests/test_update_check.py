"""Guards the update check: opt-out switch, daily throttle, own server only."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
CHECKER = (SRC / 'UpdateChecker.kt').read_text()
SETTINGS = (SRC / 'AppSettingsSheet.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
PREFS = (SRC / 'AppTheme.kt').read_text()


class UpdateCheckTest(unittest.TestCase):
    def test_the_version_check_reads_github_not_the_project_server(self):
        # update.json lives in the repository now: the project server sleeps when
        # idle, and a check that depends on it times out and looks broken. The
        # APK is still mirrored there; only the version check moved.
        self.assertIn(
            'https://raw.githubusercontent.com/LastHope84/LivreCat/main/update.json', CHECKER)
        self.assertIn(
            'https://raw.githubusercontent.com/LastHope84/LivreCat/main/experimental.json', CHECKER)
        self.assertEqual(CHECKER.count('http://'), 0)
        self.assertNotIn('api.github.com', CHECKER)
        self.assertNotIn('rhealyn.clodhost.com', CHECKER)

    def test_update_json_names_the_latest_stable_release(self):
        # The file every installed app reads for its next update. It must
        # name a release that exists: pointing it at the version being
        # prepared offers readers a download that returns 404. The release
        # workflow rewrites it from the tag when a stable build is published,
        # so between releases it legitimately trails version.properties; what
        # must always hold is that its URL carries that same version.
        import json, re
        data = json.loads((ROOT / 'update.json').read_text())
        self.assertRegex(data['url'], r'^https://github\.com/.*/releases/download/')
        self.assertIn(f"/v{data['versionName']}/LivreCat-v{data['versionName']}.apk", data['url'])
        running = re.search(r'^versionCode=(\d+)$', (ROOT / 'version.properties').read_text(), re.M).group(1)
        # version.properties prepares the next build; the published metadata
        # may be that version or the one before it, never a greater code.
        self.assertLessEqual(data['versionCode'], int(running))

    def test_switch_and_daily_throttle(self):
        self.assertIn('Text("Check for updates"', SETTINGS)
        self.assertIn('ThemePrefs.saveUpdateCheckEnabled(context, enabled)', SETTINGS)
        self.assertIn('isUpdateCheckEnabled', PREFS)
        self.assertIn('isUpdateCheckEnabled', MAIN)
        self.assertIn('24L * 60L * 60L * 1000L', MAIN)

    def test_experimental_updates_are_opt_in(self):
        self.assertIn('Text("Include experimental builds"', SETTINGS)
        self.assertIn('ThemePrefs.saveExperimentalUpdatesEnabled(context, enabled)', SETTINGS)
        self.assertIn('isExperimentalUpdatesEnabled', PREFS)
        self.assertIn('isExperimentalUpdatesEnabled', MAIN)
        self.assertIn('UpdateChecker.check(context, includeExperimental = includeExperimental)', SETTINGS)
        self.assertIn('UpdateChecker.check(ctx, includeExperimental = ThemePrefs.isExperimentalUpdatesEnabled(ctx))', MAIN)
        self.assertIn('KEY_UPDATE_EXPERIMENTAL', PREFS)
        self.assertIn('getBoolean(KEY_UPDATE_EXPERIMENTAL, false)', PREFS)

    def test_experimental_json_names_the_latest_experimental_release(self):
        import json, re
        data = json.loads((ROOT / 'experimental.json').read_text())
        self.assertTrue(data.get('experimental'))
        self.assertRegex(data['url'], r'^https://github\.com/.*/releases/download/')
        self.assertIn(
            f"/v{data['versionName']}-experimental/LivreCat-v{data['versionName']}-experimental.apk",
            data['url'])
        running = re.search(r'^versionCode=(\d+)$', (ROOT / 'version.properties').read_text(), re.M).group(1)
        self.assertLessEqual(data['versionCode'], int(running))

    def test_experimental_tags_publish_experimental_json(self):
        workflow = (ROOT / '.github/workflows/build.yml').read_text()
        self.assertIn('Publish experimental.json', workflow)
        self.assertIn("contains(github.ref_name, 'experimental')", workflow)
        self.assertIn('> experimental.json', workflow)
        self.assertIn('"experimental": true', workflow)

    def test_download_page_is_offered_and_named(self):
        # The button names where the file comes from: an unexplained APK link is
        # exactly what a careful reader refuses to tap.
        self.assertIn('Download from GitHub', SETTINGS)
        self.assertIn('Intent.ACTION_VIEW', SETTINGS)
        self.assertIn('Uri.parse(download).host', SETTINGS)


if __name__ == '__main__':
    unittest.main()
