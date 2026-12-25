"""Article → EPUB stays off by default, fetches only on request, and has recipes/feeds."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
FETCHER = (SRC / 'ArticleFetcher.kt').read_text()
PURE = (SRC / 'ArticleToEpub.kt').read_text()
DIALOG = (SRC / 'ArticleToEpubDialog.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
SETTINGS = (SRC / 'AppSettingsSheet.kt').read_text()
THEME = (SRC / 'AppTheme.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
README = (ROOT / 'README.md').read_text()
CHANGELOG = (ROOT / 'CHANGELOG.md').read_text()
ROADMAP = (ROOT / 'docs/ROADMAP.md').read_text()
KOTLIN_TEST = (ROOT / 'app/src/test/java/com/example/myebookapp/ArticleToEpubTest.kt').read_text()


class ArticleToEpubTest(unittest.TestCase):
    def test_feature_is_off_by_default_and_hidden_when_off(self):
        self.assertIn('KEY_ARTICLE_TO_EPUB = "article_to_epub_enabled"', THEME)
        block = re.search(r'fun isArticleToEpubEnabled.*?\n\s*\}', THEME, re.S).group(0)
        self.assertIn('getBoolean(KEY_ARTICLE_TO_EPUB, false)', block)
        self.assertIn('fun saveArticleToEpubEnabled(', THEME)
        self.assertIn('Enable Article → EPUB', SETTINGS)
        self.assertIn('ThemePrefs.saveArticleToEpubEnabled(context, it)', SETTINGS)
        self.assertIn('onArticleToEpubChange(articleToEpub)', SETTINGS)
        # The menu entry only exists while the preference is on.
        self.assertIn('DrawerSectionHeader("New & import", newExpanded)', MAIN)
        self.assertIn('if (articleToEpubEnabled) {', MAIN)
        self.assertIn('NavigationDrawerItem(label={Text("Article import")}', MAIN)
        self.assertIn('NavigationDrawerItem(label={Text("RSS feed")}', MAIN)
        self.assertIn('articleMode=ArticleInputMode.ARTICLE', MAIN)
        self.assertIn('articleMode=ArticleInputMode.FEED', MAIN)
        self.assertIn('var articleToEpubEnabled by remember { mutableStateOf(ThemePrefs.isArticleToEpubEnabled(ctx)) }', MAIN)
        self.assertIn('{ articleToEpubEnabled = it }', MAIN)

    def test_no_network_happens_until_the_reader_presses_fetch(self):
        # No automatic fetch in a LaunchedEffect, and no polling/background service.
        self.assertNotRegex(DIALOG, r'LaunchedEffect[^\n]*\{[^}]*ArticleFetcher')
        self.assertIn('Button(enabled = !loading && !saving, onClick = { probeUrl() })', DIALOG)
        self.assertIn('internal enum class ArticleInputMode { AUTO, ARTICLE, FEED }', DIALOG)
        self.assertIn('ArticleInputMode.FEED -> "RSS feed"', DIALOG)
        self.assertIn('ArticleInputMode.ARTICLE -> "Article import"', DIALOG)
        self.assertIn('That link is a web page, not an RSS or Atom feed', DIALOG)
        self.assertIn('That link is an RSS or Atom feed', DIALOG)
        self.assertIn('mode == ArticleInputMode.FEED -> "Fetch feed"', DIALOG)
        self.assertIn('if (mode != ArticleInputMode.FEED) {', DIALOG)
        self.assertIn('onClick = { saveFeed() }', DIALOG)
        self.assertIn('onClick = { savePage() }', DIALOG)
        for banned in ('WorkManager', 'AlarmManager', 'JobScheduler', 'setInexactRepeating', 'TimerTask'):
            self.assertNotIn(banned, FETCHER)
            self.assertNotIn(banned, DIALOG)
        # The fetcher is only reachable from the opt-in dialog and shared-link path.
        self.assertIn('ArticleFetcher.probe(requested, recipes)', DIALOG)
        self.assertIn('ArticleFetcher.fetchFeedEntry(', DIALOG)
        self.assertIn('ArticleFetcher.saveBooks(context, listOf(book))', DIALOG)

    def test_shared_web_link_opens_only_when_enabled(self):
        share = re.search(r'private fun importSharedText.*?\n\}', MAIN, re.S).group(0)
        self.assertIn('ThemePrefs.isArticleToEpubEnabled(this)', share)
        self.assertIn('ArticleToEpub.linkFromSharedText(text)', share)
        self.assertIn('pendingArticleUrl = link', share)
        self.assertIn('LaunchedEffect(MainActivity.pendingArticleUrl)', MAIN)
        self.assertIn('if (ThemePrefs.isArticleToEpubEnabled(ctx))', MAIN)
        self.assertIn('articleInitialUrl = pending', MAIN)
        self.assertIn('showArticleToEpub = true', MAIN)
        self.assertIn('if (showArticleToEpub) ArticleToEpubDialog(', MAIN)

    def test_wikipedia_and_generic_extraction(self):
        self.assertIn('action=parse&page=', PURE)
        self.assertIn('prop=text&format=json&formatversion=2&redirects=1', PURE)
        for project in ('wikipedia.org', 'wikivoyage.org', 'wikibooks.org', 'wikisource.org'):
            self.assertIn(project, PURE)
        self.assertIn('CC BY-SA', PURE)
        self.assertIn('pickReadableRoot', PURE)
        self.assertIn('linkDensity', PURE)
        self.assertIn('minTextLength', PURE)
        self.assertIn('JavaScript', PURE)
        self.assertIn('does not bypass those', PURE)
        # The extraction is a pure function with an injected image loader.
        self.assertIn('imageFetcher: ((String) -> ArticleImage?)?', PURE)
        self.assertIn('fun extractArticle(', PURE)

    def test_fetch_boundaries_and_privacy(self):
        self.assertIn('MAX_REDIRECTS = 5', FETCHER)
        self.assertIn('MAX_HTML_BYTES', FETCHER)
        self.assertIn('MAX_IMAGE_BYTES', FETCHER)
        self.assertIn('MAX_IMAGE_TOTAL_BYTES', FETCHER)
        self.assertIn('instanceFollowRedirects = false', FETCHER)
        self.assertIn('Accept-Encoding', FETCHER)
        self.assertIn('LivreCat/2.1', FETCHER)
        # Never signs in, never sends cookies or credentials, no JS execution.
        for banned in ('Cookie', 'Set-Cookie', 'Authorization', 'WebView', 'evaluateJavascript',
                       'loadUrl(', 'Selenium', 'captcha'):
            self.assertNotIn(banned, FETCHER)
        self.assertIn('HTTP $code', FETCHER)
        self.assertIn('does not bypass logins, paywalls or anti-bot checks', FETCHER)
        self.assertIn('gzip', FETCHER)
        # HTML output is cleaned of active content.
        self.assertIn('Safelist.relaxed()', PURE)
        self.assertIn('addProtocols("a", "href", "http", "https", "mailto")', PURE)
        self.assertIn('script', PURE)
        self.assertIn('containsOnlySafeHtml', PURE)
        # Line breaks are not emitted in extracted article HTML (selection stability).
        self.assertIn('br.replaceWith(TextNode(" "))', PURE)
        self.assertNotIn('<br/>', PURE)

    def test_images_embedded_into_the_epub(self):
        self.assertIn('ArticleImage(', PURE)
        self.assertIn('TextResource(href, image.mediaType, image.bytes)', PURE)
        self.assertIn('SENTINEL_BASE + href', PURE)
        self.assertIn('replace(SENTINEL_BASE, "")', PURE)
        self.assertIn('detectImage(', FETCHER)
        self.assertIn('image/jpeg', FETCHER)
        self.assertIn('image/png', FETCHER)
        self.assertIn('image/webp', FETCHER)
        self.assertIn('coverFromFirstImage', PURE)
        self.assertIn('og:image', PURE)
        self.assertIn('resources = resources', PURE)

    def test_local_declarative_recipes_only(self):
        recipe = re.search(r'internal data class ArticleRecipe\((.*?)\)', PURE, re.S).group(1)
        for field in ('name', 'urlPattern', 'titleSelector', 'authorSelector',
                      'dateSelector', 'bodySelector', 'removeSelectors'):
            self.assertIn(field, recipe)
        for banned in ('script', 'javascript', 'eval', 'expression'):
            self.assertNotIn(banned, recipe.lower())
        self.assertIn('fun validateRecipe', PURE)
        self.assertIn('That selector does not look valid', PURE)
        self.assertIn('no longer matches this page', PURE)
        self.assertIn('RecipeMismatchException', PURE)
        self.assertIn('globMatches', PURE)
        self.assertIn('probe.select(s)', PURE)
        # The editor offers only plain selector fields and saves/loads JSON locally.
        self.assertIn('RecipeEditorDialog', DIALOG)
        self.assertIn('ArticleRecipeStore.upsert(context, recipe)', DIALOG)
        self.assertIn('ArticleRecipeStore.delete(context, recipe.id)', DIALOG)
        self.assertIn('article_recipes.json', FETCHER)
        self.assertIn('JSONObject', FETCHER)
        self.assertIn('validateRecipe(candidate)', DIALOG)

    def test_rss_and_atom_feeds_with_dedupe_and_choices(self):
        self.assertIn('Parser.xmlParser()', PURE)
        self.assertIn('getElementsByTag("entry")', PURE)
        self.assertIn('getElementsByTag("item")', PURE)
        self.assertIn('looksLikeFeed', PURE)
        self.assertIn('parseFeed', PURE)
        # User picks 1–20 latest, one issue or separate books, and can skip seen entries.
        self.assertIn('How many latest articles (1–20)', DIALOG)
        self.assertIn('Save as separate books', DIALOG)
        self.assertIn('Skip articles already saved from this feed', DIALOG)
        self.assertIn('coerceIn(1, 20)', DIALOG)
        self.assertIn('combineFeedIssue', PURE)
        self.assertIn('FeedSeenStore.seen(context, feedUrl)', DIALOG)
        self.assertIn('FeedSeenStore.markSeen(', DIALOG)
        self.assertIn('item.id in seen', FETCHER)
        self.assertIn('item.link in seen', FETCHER)
        self.assertIn('MAX_IDS = 500', FETCHER)
        self.assertIn('no background polling or notification', DOC)

    def test_saved_books_are_ordinary_epubs_in_the_library(self):
        self.assertIn('suspend fun saveBooks(context: Context, books: List<ArticleBook>)', FETCHER)
        self.assertIn('book.buildEpub()', FETCHER)
        self.assertIn('article_epubs', FETCHER)
        self.assertIn('ImportCopies.save(context, file)', FETCHER)
        self.assertIn('format = "EPUB"', FETCHER)
        self.assertIn('LibraryScanner.saveWebpThumbnail', FETCHER)
        self.assertIn('dao.insertIgnore(entry)', FETCHER)
        self.assertIn('TextEpubConverter.buildEpub(toTextBook())', PURE)
        self.assertIn('ArticleToEpubDialog(', MAIN)
        self.assertIn('onCreated = { created, warning ->', MAIN)
        self.assertIn('Added $added to your library.', MAIN)

    def test_dialog_preview_and_feedback(self):
        self.assertIn('loading -> "Fetching…"', DIALOG)
        self.assertIn('mode == ArticleInputMode.FEED -> "Fetch feed"', DIALOG)
        self.assertIn('status = "Fetching article ${index + 1} of ${items.size}…"', DIALOG)
        self.assertIn('Add to library', DIALOG)
        self.assertIn('Clear preview', DIALOG)
        self.assertIn('Using recipe: ${matchingRecipe.name}', DIALOG)
        self.assertIn('Site recipes (${recipes.size})', DIALOG)
        self.assertIn('Boundaries: one link or one feed at a time', DIALOG)
        self.assertIn('Turn Article → EPUB off again in Settings', DIALOG)
        self.assertIn('onDismissRequest = { if (!saving && !loading) onDismiss() }', DIALOG)
        self.assertIn('initialUrl: String = ""', DIALOG)

    def test_guides_and_docs_cover_the_feature(self):
        for text in (
            'Article → EPUB', 'Enable Article → EPUB', 'Article import', 'RSS feed', 'Wikipedia', 'Wikivoyage',
            'Wikisource', 'RSS', 'Atom', 'Site recipes',
            '1 to 20', 'one book', 'separate books', 'no crawling', 'paywall',
            'off by default', 'no network'
        ):
            combined = (GUIDE + DOC + README + CHANGELOG).lower()
            self.assertIn(text.lower(), combined, text)
        self.assertIn('## Article to EPUB', DOC)
        self.assertIn('### Turning it on', DOC)
        self.assertIn('New & import → Article import', DOC)
        self.assertIn('New & import → RSS feed', DOC)
        self.assertIn('under **New & import** (expanded by default), and tap **New EPUB file**', DOC)
        self.assertIn('### Site recipes', DOC)
        self.assertIn('Article import and RSS feed', GUIDE)
        self.assertIn('New & import', GUIDE)
        self.assertIn('Enable Article → EPUB', GUIDE)
        self.assertIn('**Article → EPUB** (off by default)', README)
        self.assertIn('## [2.1.0]', CHANGELOG)
        self.assertIn('Article → EPUB (off by default)', CHANGELOG)
        self.assertIn('Article → EPUB', ROADMAP)

    def test_kotlin_unit_tests_cover_pure_behaviour(self):
        for token in (
            'class ArticleToEpubTest', 'normalizesOnlyOrdinaryWebLinks',
            'wikimediaLinksBecomeApiRequests', 'recipesMatchPatternsAndValidateSelectors',
            'readableExtractionKeepsArticleAndEmbedsImages',
            'recipeSelectorsAndCleanupApplyAndMismatchIsReported',
            'shortOrScriptOnlyPagesFailClearly', 'parsesRssAndAtomFeeds',
            'feedIssueCombinesChaptersAndResources', 'buildsRealEpubWithImageResource'
        ):
            self.assertIn(token, KOTLIN_TEST)


if __name__ == '__main__':
    unittest.main()
