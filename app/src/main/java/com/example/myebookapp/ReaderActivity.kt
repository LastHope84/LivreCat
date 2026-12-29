package com.example.myebookapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.ActionMode
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.navigator.DecorableNavigator
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.css.Color as ReadiumColor
import org.readium.r2.navigator.epub.css.RsProperties
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation
import org.readium.r2.shared.publication.services.positions
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File
import java.net.URLEncoder
import kotlin.math.roundToInt

data class TocEntry(
    val link: Link,
    val title: String,
    val depth: Int
)

@OptIn(ExperimentalReadiumApi::class)
class ReaderActivity : FragmentActivity() {

    companion object {
        private const val NAV_TAG = "epub_navigator"
        private const val AUTO_HIDE_MS = 6000L
        private const val MENU_DEFINE_ID = 9001
        private const val MENU_TRANSLATE_ID = 9002
        private const val MENU_QUOTE_ID = 9003
        private const val MENU_FIX_TEXT_ID = 9004
        private const val MENU_COPY_ID = 9005

        // Readium calls pagination after the resource is ready, but images/fonts can
        // still change its layout. An uncertain rendering must not finish the book.
        private const val READY_SCRIPT = """
            (() => {
                if (document.readyState !== 'complete' || !document.documentElement ||
                    !document.documentElement.clientWidth || !document.documentElement.clientHeight ||
                    (document.fonts && document.fonts.status !== 'loaded')) return false;
                return Array.from(document.images).every(i => i.complete && i.naturalWidth > 0);
            })()
        """
        private const val END_SCROLL_SCRIPT = """
            (() => {
                const e = document.scrollingElement;
                if (document.readyState !== 'complete' || !e || !e.clientWidth || !e.clientHeight ||
                    (document.fonts && document.fonts.status !== 'loaded') ||
                    !Array.from(document.images).every(i => i.complete && i.naturalWidth > 0)) return false;
                // Only conventional vertical scroll, never guess for horizontal overflow.
                return e.scrollWidth <= e.clientWidth + 1 &&
                    Math.ceil(e.scrollTop + e.clientHeight) >= e.scrollHeight;
            })()
        """
        // Returns the text ending at the bottom edge of the visible page, so read-aloud
        // can turn exactly when the voice reaches that line.
        private const val BOTTOM_TEXT_SCRIPT = """
            (() => {
                try {
                    const x = Math.floor(window.innerWidth / 2);
                    const ys = [window.innerHeight - 20, window.innerHeight - 60,
                                Math.floor(window.innerHeight * 0.85)];
                    for (const y of ys) {
                        if (!document.caretRangeFromPoint) continue;
                        const r = document.caretRangeFromPoint(x, y);
                        if (!r || !r.startContainer || !r.startContainer.textContent) continue;
                        const t = r.startContainer.textContent;
                        const end = r.startOffset;
                        const start = Math.max(0, end - 80);
                        const snippet = t.substring(start, end);
                        if (snippet.trim().length > 10) return encodeURIComponent(snippet);
                    }
                    return '';
                } catch (e) { return ''; }
            })()
        """
    }

    private var publication: Publication? = null
    private var ttsState by mutableStateOf(TtsState.IDLE)
    private var ttsController: TtsController? = null
    private var showFinishedCard by mutableStateOf(false)
    private var allPositions: List<Locator> = emptyList()
    private var containerId: Int = View.NO_ID
    private var currentBookUriString: String? = null
    private var bookEntity: BookEntity? = null
    private var bookLanguage: String = "it"
    private var lastPreferenceChangeAt: Long = 0L

    private lateinit var rootLayout: FrameLayout
    private lateinit var warmTintView: View
    private var touchLockView: View? = null
    private var lastTouchLockHintAt: Long = 0L
    private var lastCenterTapAt: Long = 0L
    private var touchLockPrompt by mutableStateOf<TouchLockPrompt?>(null)
    private val volumeKeyGuard by lazy { VolumeKeyGuard(this) }
    private val touchLockHoldDetector by lazy {
        TouchLockHoldDetector(
            canStart = { canToggleTouchByGesture() },
            onHold = { requestTouchLockToggleFromGesture() }
        )
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val decor = window.decorView
        touchLockHoldDetector.onTouchEvent(
            event,
            decor.width,
            decor.height,
            ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        )
        return super.dispatchTouchEvent(event)
    }

    private var bookTitle by mutableStateOf("Opening book...")
    private var chapterTitle by mutableStateOf("")
    private var isLoading by mutableStateOf(true)
    private var errorMessage by mutableStateOf<String?>(null)
    private var showControls by mutableStateOf(true)
    private var showToc by mutableStateOf(false)
    private var showQuotes by mutableStateOf(false)
    private var showBookmarks by mutableStateOf(false)
    // Drives the corner indicator: a bookmark you cannot see is one you forget.
    private var currentLoc by mutableStateOf<Locator?>(null)
    // Reading statistics: one row per sitting, closed when the reader pauses.
    private data class PendingQuote(
        val bookId: Long,
        val text: String,
        val locatorJson: String,
        val label: String?,
        val alreadySaved: Boolean
    )
    private var pendingQuote by mutableStateOf<PendingQuote?>(null)
    private var readingSessionId: Long? = null
    private var readingSessionStart = 0L
    private var bookmarks by mutableStateOf<List<BookmarkEntity>>(emptyList())
    // Set the moment the ribbon is tapped, cleared once the database has
    // caught up, so the ribbon never waits for a write to come back.
    private var bookmarkOverride by mutableStateOf<Boolean?>(null)
    private var showAppearance by mutableStateOf(false)
    private var showSearch by mutableStateOf(false)
    // An external link clicked in the book waits here until the reader confirms
    // where it points; Readium leaves external links to the app in 3.1.
    private var pendingExternalLink by mutableStateOf<String?>(null)
    // Experimental: correcting the words inside the book itself.
    private var showTextFix by mutableStateOf(false)
    private var textFixFind by mutableStateOf("")
    private var textFixWholeBook by mutableStateOf(true)
    private var textFixHref by mutableStateOf<String?>(null)
    private var cachedSelectionText: String = ""
    private var cachedSelectionHref: String? = null
    private var readerFileUri: Uri? = null
    private var showChapters by mutableStateOf(false)
    private var showStyles by mutableStateOf(false)
    private var showHealthCheck by mutableStateOf(false)
    private var showSplitBook by mutableStateOf(false)
    // Off unless the reader asked for it in Settings.
    private var advancedEditing by mutableStateOf(false)
    private var tocEntries by mutableStateOf<List<TocEntry>>(emptyList())

    private var currentPosition by mutableIntStateOf(0)
    private var totalPositions by mutableIntStateOf(0)
    private var progressPercent by mutableIntStateOf(0)
    private var interactionTick by mutableIntStateOf(0)

    private var settings by mutableStateOf(ReaderSettings())
    private var appThemeMode by mutableStateOf(AppThemeMode.AUTO)

    // Rebuilding the navigator after a theme change. Readium only applies a
    // page's CSS variables when the page is loaded, and updates an open page
    // in place for the font size alone, so nothing short of fresh page loads
    // repaints an open page: navigating to the same locator merely scrolls it.
    // navigatorViewScope is renewed for every navigator instance so its
    // collectors end with the fragment they were attached to, and
    // appearanceReloadJob debounces the sheet's continuous sliders down to a
    // single rebuild once the reader lets go.
    private var navigatorAttached = false
    private var finishedHereState = false
    private var navigatorViewScope: CoroutineScope? = null
    private var appearanceReloadJob: Job? = null

    private var searchQuery by mutableStateOf("")
    private var isSearchingBook by mutableStateOf(false)
    private var searchResults by mutableStateOf<List<Locator>>(emptyList())

    private var dictWord by mutableStateOf<String?>(null)
    private var dictLoading by mutableStateOf(false)
    private var dictEntry by mutableStateOf<DictionaryEntry?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)

        val uriStr = intent?.getStringExtra("book_uri") ?: intent?.dataString
        val bookUri = uriStr?.let { Uri.parse(it) }
        if (bookUri == null) {
            finish()
            return
        }
        currentBookUriString = bookUri.toString()
        readerFileUri = bookUri

        appThemeMode = ThemePrefs.getMode(this)
        advancedEditing = ThemePrefs.isAdvancedBookEditingEnabled(this)
        settings = ReaderSettingsStore.load(this)
        containerId = View.generateViewId()

        rootLayout = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(settings.pageTheme.windowBgInt)
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val fragmentContainer = FragmentContainerView(this).apply {
            id = containerId
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        warmTintView = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            isClickable = false
            isFocusable = false
        }

        val topOverlay = ComposeView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
            setContent {
                // The bars and sheets draw the reader's own colours, so a
                // sepia page is framed by sepia and an e-ink page by plain
                // black and white. They no longer repaint the window: the tint
                // view sits under them and has to stay under them.
                val theme = settings.pageTheme
                MyEbookTheme(
                    mode = if (theme.isDarkChrome) AppThemeMode.DARK else AppThemeMode.LIGHT,
                    forceDark = theme.isDarkChrome,
                    ownsWindowBars = false,
                    monoSurface = if (theme == ReaderPageTheme.EINK) theme.chromeSurface else null,
                    monoOnSurface = if (theme == ReaderPageTheme.EINK) theme.chromeOnSurface else null
                ) {
                    CompositionLocalProvider(
                        LocalContentColor provides theme.chromeOnSurface,
                        LocalTextStyle provides LocalTextStyle.current.copy(color = theme.chromeOnSurface)
                    ) {
                    val anySheetOpen = showToc || showAppearance || showSearch || showQuotes || showBookmarks || dictWord != null || pendingExternalLink != null
                    val eink = theme == ReaderPageTheme.EINK

                    LaunchedEffect(showControls, anySheetOpen, isLoading, errorMessage, interactionTick) {
                        applyImmersiveSystemBars()
                        if (showControls && !anySheetOpen && !isLoading && errorMessage == null) {
                            delay(AUTO_HIDE_MS)
                            showControls = false
                            applyImmersiveSystemBars()
                        }
                    }

                    // An e-ink panel redraws a whole column of pixels for every
                    // frame of a slide, so here it simply appears and goes.
                    AnimatedVisibility(
                        visible = showControls || isLoading || errorMessage != null,
                        enter = if (eink) fadeIn() else slideInVertically { -it } + fadeIn(),
                        exit = if (eink) fadeOut() else slideOutVertically { -it } + fadeOut()
                    ) {
                        ReaderMinimalTopBar(
                            title = bookTitle,
                            chapterTitle = chapterTitle,
                            isLoading = isLoading,
                            errorMessage = errorMessage,
                            pageTheme = theme,
                            onBack = { finish() },
                            onOpenSearch = {
                                interactionTick++
                                showSearch = true
                            },
                            onOpenToc = {
                                interactionTick++
                                showToc = true
                            },
                            onOpenAppearance = {
                                interactionTick++
                                showAppearance = true
                            },
                            orientation = settings.orientation,
                            onOrientation = { mode ->
                                val updated = settings.copy(orientation = mode)
                                settings = updated
                                ReaderSettingsStore.save(this@ReaderActivity, updated)
                                applyAllSettings()
                            },
                            onOpenQuotes = if (bookEntity != null) ({ interactionTick++; showQuotes = true }) else null,
                            // Only a reflowable EPUB has text the app can rewrite;
                            // a PDF's words live inside a rendered page.
                            onOpenChapters = if (bookEntity?.format == "EPUB" && advancedEditing) ({
                                interactionTick++
                                showChapters = true
                            }) else null,
                            onSplitBook = if (bookEntity?.format == "EPUB" && advancedEditing) ({
                                interactionTick++
                                showSplitBook = true
                            }) else null,
                            onOpenStyles = if (bookEntity?.format == "EPUB" && advancedEditing) ({
                                interactionTick++
                                showStyles = true
                            }) else null,
                            onFixText = if (bookEntity?.format == "EPUB" && advancedEditing) ({
                                interactionTick++
                                textFixFind = ""
                                textFixWholeBook = true
                                textFixHref = null
                                showTextFix = true
                            }) else null,
                            onCheckBook = if (bookEntity?.format == "EPUB" && advancedEditing) ({
                                interactionTick++
                                showHealthCheck = true
                            }) else null,
                            onOpenBookmarks = if (bookEntity != null) ({ interactionTick++; showBookmarks = true }) else null,
                            onShare = if (bookEntity != null) ({ interactionTick++; shareBook() }) else null,
                            ttsState = ttsState,
                            onToggleTts = { toggleTts() }
                        )
                    }

                    val savedBook = bookEntity
                    if (showQuotes && savedBook != null) {
                        val quotes by remember(savedBook.id) {
                            AppDatabase.getInstance(this@ReaderActivity).bookDao().observeQuotes(savedBook.id)
                        }.collectAsState(initial = emptyList())
                        QuotesBottomSheet(
                            book = savedBook,
                            quotes = quotes,
                            onOpen = { quote ->
                                showQuotes = false
                                jumpToQuote(quote)
                            },
                            onDelete = { quote ->
                                lifecycleScope.launch(Dispatchers.IO) {
                                    AppDatabase.getInstance(this@ReaderActivity).bookDao().deleteQuote(quote.id)
                                }
                            },
                            onDismiss = {
                                showQuotes = false
                                interactionTick++
                            },
                            onSetNote = { quote, note ->
                                lifecycleScope.launch(Dispatchers.IO) {
                                    AppDatabase.getInstance(this@ReaderActivity).bookDao().setQuoteNote(quote.id, note)
                                }
                            },
                            onSetColor = { quote, color ->
                                lifecycleScope.launch(Dispatchers.IO) {
                                    AppDatabase.getInstance(this@ReaderActivity).bookDao().setQuoteColor(quote.id, color)
                                }
                            }
                        )
                    }

                    if (showStyles && readerFileUri != null) {
                        EpubCssEditorDialog(
                            uri = readerFileUri!!,
                            onDismiss = { showStyles = false; interactionTick++ },
                            onReopen = { reopenAfterEdit() }
                        )
                    }

                    if (showChapters && readerFileUri != null) {
                        val chapters = remember(showChapters) {
                            runCatching { EpubChapters.list(this@ReaderActivity, readerFileUri!!) }.getOrDefault(emptyList())
                        }
                        var chaptersVersion by remember { mutableStateOf(0) }
                        val shown = remember(showChapters, chaptersVersion) {
                            if (chaptersVersion == 0) chapters
                            else runCatching { EpubChapters.list(this@ReaderActivity, readerFileUri!!) }
                                .getOrDefault(emptyList())
                        }
                        ChaptersSheet(
                            chapters = shown,
                            onDismiss = { showChapters = false; interactionTick++ },
                            onRemove = { chapter ->
                                val removal = withContext(Dispatchers.IO) {
                                    EpubChapters.remove(this@ReaderActivity, readerFileUri!!, chapter.position)
                                }
                                if (removal.succeeded) chaptersVersion++
                                removal
                            },
                            onMove = { chapter, target ->
                                val movement = withContext(Dispatchers.IO) {
                                    EpubChapters.move(this@ReaderActivity, readerFileUri!!, chapter.position, target)
                                }
                                if (movement.succeeded) chaptersVersion++
                                movement
                            },
                            onReopen = { reopenAfterEdit() }
                        )
                    }

                    val splitBook = bookEntity
                    if (showSplitBook && splitBook != null && readerFileUri != null) {
                        val splitChapters = remember(showSplitBook) {
                            runCatching { EpubChapters.list(this@ReaderActivity, readerFileUri!!) }.getOrDefault(emptyList())
                        }
                        EpubSplitDialog(
                            chapters = splitChapters,
                            onDismiss = { showSplitBook = false; interactionTick++ },
                            onSplit = { starts ->
                                withContext(Dispatchers.IO) {
                                    EpubMergeSplit.split(this@ReaderActivity, splitBook, starts)
                                }
                            }
                        )
                    }

                    val fixBook = bookEntity
                    if (showTextFix && fixBook != null && readerFileUri != null) {
                        EpubTextFixDialog(
                            initialFind = textFixFind,
                            wholeBook = textFixWholeBook,
                            onPreview = { find, regex ->
                                withContext(Dispatchers.IO) {
                                    EpubTextEditor.preview(
                                        context = this@ReaderActivity,
                                        uri = readerFileUri!!,
                                        find = find,
                                        scope = if (textFixWholeBook) EpubTextEditor.Scope.BOOK
                                        else EpubTextEditor.Scope.CHAPTER,
                                        chapterHref = textFixHref,
                                        regex = regex
                                    )
                                }
                            },
                            onDismiss = {
                                showTextFix = false
                                interactionTick++
                            },
                            onApply = { find, replace, tidySpaces, regex ->
                                val outcome = withContext(Dispatchers.IO) {
                                    EpubTextEditor.replace(
                                        context = this@ReaderActivity,
                                        uri = readerFileUri!!,
                                        find = find,
                                        replaceWith = replace,
                                        scope = if (textFixWholeBook) EpubTextEditor.Scope.BOOK
                                        else EpubTextEditor.Scope.CHAPTER,
                                        chapterHref = textFixHref,
                                        tidySpaces = tidySpaces,
                                        regex = regex
                                    )
                                }
                                if (outcome.succeeded) {
                                    // The stored copy of this book's text is now stale.
                                    withContext(Dispatchers.IO) {
                                        TextIndex.invalidate(this@ReaderActivity, fixBook.id)
                                    }
                                }
                                outcome
                            },
                            onReopen = { reopenAfterEdit() }
                        )
                    }

                    if (showHealthCheck && readerFileUri != null) {
                        EpubHealthCheckDialog(
                            uri = readerFileUri!!,
                            onDismiss = {
                                showHealthCheck = false
                                interactionTick++
                            },
                            onReopen = { reopenAfterEdit() },
                            onShare = if (bookEntity != null) ({ shareBook() }) else null
                        )
                    }

                    pendingQuote?.let { pending ->
                        HighlightColorDialog(
                            alreadySaved = pending.alreadySaved,
                            onPick = { color -> applyPendingQuote(pending, color) },
                            onDismiss = { pendingQuote = null }
                        )
                    }

                    if (showBookmarks && savedBook != null) {
                        val bookmarks by remember(savedBook.id) {
                            AppDatabase.getInstance(this@ReaderActivity).bookDao().observeBookmarks(savedBook.id)
                        }.collectAsState(initial = emptyList())
                        BookmarksBottomSheet(
                            book = savedBook,
                            bookmarks = bookmarks,
                            onOpen = { bookmark ->
                                showBookmarks = false
                                jumpToBookmark(bookmark)
                            },
                            onDelete = { bookmark ->
                                lifecycleScope.launch(Dispatchers.IO) {
                                    AppDatabase.getInstance(this@ReaderActivity).bookDao().deleteBookmark(bookmark.id)
                                }
                            },
                            onDismiss = {
                                showBookmarks = false
                                interactionTick++
                            }
                        )
                    }

                    if (showAppearance) {
                        AppearanceBottomSheet(
                            settings = settings,
                            onUpdate = { updated ->
                                val locking = updated.touchLocked && !settings.touchLocked
                                val reload = updated.isAppearanceChange(settings)
                                settings = updated
                                ReaderSettingsStore.save(this@ReaderActivity, updated)
                                applyAllSettings(reloadPage = reload)
                                if (locking) {
                                    // Close the sheet and bars now: the lock
                                    // overlay would otherwise sit over them.
                                    showAppearance = false
                                    showControls = false
                                    interactionTick++
                                    android.widget.Toast.makeText(
                                        this@ReaderActivity,
                                        TouchLockEscape.LOCKED_HINT,
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            onDismiss = {
                                showAppearance = false
                                interactionTick++
                            }
                        )
                    }

                    if (showToc) {
                        TocBottomSheet(
                            entries = tocEntries,
                            onDismiss = {
                                showToc = false
                                interactionTick++
                            },
                            onSelect = { entry ->
                                showToc = false
                                showControls = false
                                val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
                                nav?.go(entry.link, animated = settings.pageTheme != ReaderPageTheme.EINK)
                            }
                        )
                    }

                    if (showSearch) {
                        InBookSearchSheet(
                            query = searchQuery,
                            isSearching = isSearchingBook,
                            results = searchResults,
                            onQueryChange = { searchQuery = it },
                            onRunSearch = { runInBookSearch(searchQuery) },
                            onSelectResult = { loc ->
                                showSearch = false
                                showControls = false
                                val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
                                nav?.go(loc, animated = settings.pageTheme != ReaderPageTheme.EINK)
                            },
                            onDismiss = {
                                showSearch = false
                                interactionTick++
                            }
                        )
                    }

                    dictWord?.let { word ->
                        DictionaryBottomSheet(
                            word = word,
                            isLoading = dictLoading,
                            entry = dictEntry,
                            onOpenInBrowser = {
                                val encoded = URLEncoder.encode(word, "UTF-8")
                                val langPrefix = if (bookLanguage.lowercase().startsWith("it")) "it" else "en"
                                val url = "https://$langPrefix.wiktionary.org/wiki/$encoded"
                                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            },
                            onDismiss = {
                                dictWord = null
                                interactionTick++
                            }
                        )
                    }
                    pendingExternalLink?.let { link ->
                        AlertDialog(
                            onDismissRequest = { pendingExternalLink = null },
                            title = { Text("Open this link?") },
                            text = {
                                Column {
                                    Text("This link goes outside the book:", style = MaterialTheme.typography.bodySmall)
                                    Spacer(Modifier.height(8.dp))
                                    SelectionContainer {
                                        Text(link, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    pendingExternalLink = null
                                    openExternalLink(link)
                                }) { Text("Open") }
                            },
                            dismissButton = {
                                TextButton(onClick = { pendingExternalLink = null }) { Text("Cancel") }
                            }
                        )
                    }
                    touchLockPrompt?.let { prompt ->
                        val enabling = prompt == TouchLockPrompt.Enable
                        AlertDialog(
                            onDismissRequest = { touchLockPrompt = null },
                            title = {
                                Text(
                                    if (enabling) TouchLockEscape.PROMPT_ENABLE_TITLE
                                    else TouchLockEscape.PROMPT_DISABLE_TITLE
                                )
                            },
                            text = {
                                Text(
                                    if (enabling) TouchLockEscape.PROMPT_ENABLE_TEXT
                                    else TouchLockEscape.PROMPT_DISABLE_TEXT
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    touchLockPrompt = null
                                    if (enabling) lockTouchFromGesture() else unlockTouchFromGesture()
                                }) { Text(if (enabling) "Turn on" else "Turn off") }
                            },
                            dismissButton = {
                                TextButton(onClick = { touchLockPrompt = null }) { Text("Cancel") }
                            }
                        )
                    }
                    }
                }
            }
        }

        val bottomOverlay = ComposeView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            setContent {
                // The bars and sheets draw the reader's own colours, so a
                // sepia page is framed by sepia and an e-ink page by plain
                // black and white. They no longer repaint the window: the tint
                // view sits under them and has to stay under them.
                val theme = settings.pageTheme
                MyEbookTheme(
                    mode = if (theme.isDarkChrome) AppThemeMode.DARK else AppThemeMode.LIGHT,
                    forceDark = theme.isDarkChrome,
                    ownsWindowBars = false,
                    monoSurface = if (theme == ReaderPageTheme.EINK) theme.chromeSurface else null,
                    monoOnSurface = if (theme == ReaderPageTheme.EINK) theme.chromeOnSurface else null
                ) {
                    CompositionLocalProvider(
                        LocalContentColor provides theme.chromeOnSurface,
                        LocalTextStyle provides LocalTextStyle.current.copy(color = theme.chromeOnSurface)
                    ) {
                    if (showFinishedCard) {
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = theme.chromeSurface
                            )
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    "You finished this book",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { finish() }) { Text("Back to library") }
                                    TextButton(onClick = { showFinishedCard = false }) { Text("Keep reading") }
                                }
                            }
                        }
                    }
                    if (showControls && !isLoading && errorMessage == null) {
                        ReaderBottomScrubberBar(
                            currentPosition = currentPosition,
                            totalPositions = totalPositions,
                            progressPercent = progressPercent,
                            pageTheme = theme,
                            onSeekFraction = { frac ->
                                interactionTick++
                                seekToFraction(frac)
                            },
                            onPrevPage = {
                                interactionTick++
                                val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
                                nav?.goBackward(animated = settings.pageTheme != ReaderPageTheme.EINK)
                            },
                            onNextPage = {
                                interactionTick++
                                val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
                                nav?.goForward(animated = settings.pageTheme != ReaderPageTheme.EINK)
                            }
                        )
                    } else if (!isLoading && errorMessage == null && settings.showMiniFooter) {
                        ReaderQuietFooter(
                            chapterTitle = chapterTitle,
                            currentPosition = currentPosition,
                            totalPositions = totalPositions,
                            progressPercent = progressPercent,
                            pageTheme = settings.pageTheme
                        )
                    }
                    }
                }
            }
        }

        val bookmarkCorner = ComposeView(this).apply {
            val size = (44 * resources.displayMetrics.density).toInt()
            layoutParams = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END).apply {
                topMargin = (64 * resources.displayMetrics.density).toInt()
                rightMargin = (4 * resources.displayMetrics.density).toInt()
            }
            setContent {
                // Wrapped like the other overlays: unwrapped, this corner
                // fell back to Material's baseline scheme, which is purple,
                // whatever theme the page was in.
                val theme = settings.pageTheme
                MyEbookTheme(
                    mode = if (theme.isDarkChrome) AppThemeMode.DARK else AppThemeMode.LIGHT,
                    forceDark = theme.isDarkChrome,
                    ownsWindowBars = false,
                    monoSurface = if (theme == ReaderPageTheme.EINK) theme.chromeSurface else null,
                    monoOnSurface = if (theme == ReaderPageTheme.EINK) theme.chromeOnSurface else null
                ) {
                    CompositionLocalProvider(LocalContentColor provides theme.chromeOnSurface) {
                val marked = bookmarkOverride ?: (currentBookmark() != null)
                // The corner is a target as well as a sign: tapping the ribbon
                // marks the page, or takes the mark away, without having to show
                // the controls first. The icon in the top bar calls the same
                // toggle, so the two can never disagree about the state.
                Box(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        detectTapGestures(onTap = { toggleBookmark() })
                    }
                ) {
                    // Always visible on a bookmarked page; otherwise only with the
                    // controls, so it never covers the text while reading.
                    if (marked || showControls) {
                        Icon(
                            painter = painterResource(R.drawable.ic_bookmark),
                            contentDescription = if (marked) "Bookmarked" else "Add bookmark",
                            tint = theme.chromeOnSurface,
                            modifier = Modifier.align(Alignment.Center)
                                .size(22.dp)
                                .alpha(if (marked) 1f else 0.35f)
                        )
                    }
                }
                    }
                }
            }
        }
        touchLockView = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            // A transparent, last-added view swallows every touch before
            // Readium, the bookmark ribbon or the controls can see it. Keys go
            // through the Activity, so physical page turners keep working.
            isClickable = true
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setBackgroundColor(AndroidColor.TRANSPARENT)
            visibility = if (settings.touchLocked) View.VISIBLE else View.GONE
            setOnTouchListener { view, event ->
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val now = SystemClock.uptimeMillis()
                    if (TouchLockEscape.isCenter(event.x, event.y, view.width, view.height)) {
                        val previous = lastCenterTapAt
                        if (previous != 0L && now - previous <= TouchLockEscape.DOUBLE_TAP_WINDOW_MS) {
                            lastCenterTapAt = 0L
                            unlockTouchFromGesture()
                        } else {
                            lastCenterTapAt = now
                            view.postDelayed({
                                if (lastCenterTapAt == now) showTouchLockHint()
                            }, TouchLockEscape.DOUBLE_TAP_WINDOW_MS + 50)
                        }
                    } else {
                        lastCenterTapAt = 0L
                        showTouchLockHint()
                    }
                }
                true
            }
        }
        rootLayout.addView(fragmentContainer)
        rootLayout.addView(warmTintView)
        rootLayout.addView(topOverlay)
        rootLayout.addView(bottomOverlay)
        rootLayout.addView(bookmarkCorner)
        rootLayout.addView(touchLockView)
        setContentView(rootLayout)

        applyWindowSettings()
        openBook(bookUri)
    }

    private fun openBook(bookUri: Uri) {
        lifecycleScope.launch {
            val openResult = withContext(Dispatchers.IO) {
                runCatching {
                    // App-owned and created files are already readable files:
                    // use them directly so a large EPUB is not duplicated in cache.
                    val readableUri = if (bookUri.scheme == "file") {
                        val bookFile = bookUri.path?.let { File(it) }?.takeIf { it.isFile }
                            ?: error("Permission expired or file moved — please pick this book again.")
                        runCatching { File(cacheDir, "current_book.epub").delete() }
                        Uri.fromFile(bookFile)
                    } else {
                        val tempFile = File(cacheDir, "current_book.epub")
                        val inputStream = contentResolver.openInputStream(bookUri)
                            ?: error("Permission expired or file moved — please pick this book again.")
                        inputStream.use { input ->
                            tempFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        Uri.fromFile(tempFile)
                    }

                    val dao = AppDatabase.getInstance(this@ReaderActivity).bookDao()
                    val dbBook = dao.getByUri(bookUri.toString())
                    bookEntity = dbBook
                    startReadingSession()
                    dbBook?.let { known ->
                        lifecycleScope.launch {
                            AppDatabase.getInstance(this@ReaderActivity).bookDao()
                                .observeBookmarks(known.id)
                                .collect { bookmarks = it }
                        }
                    }
                    if (dbBook != null && !dbBook.language.equals("Unknown", ignoreCase = true)) {
                        bookLanguage = dbBook.language
                    }

                    // A saved quote reopens at its exact passage instead of the last position.
                    val savedLocatorJson = intent?.getStringExtra("quote_locator")
                        ?: dbBook?.lastLocatorJson
                        ?: BookHistoryStore.getLocatorJson(this@ReaderActivity, bookUri.toString())
                    val savedLocator = savedLocatorJson?.let { json ->
                        runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull()
                    }

                    val now = System.currentTimeMillis()
                    dao.touchOpened(bookUri.toString(), now)
                    BookHistoryStore.touchOpened(this@ReaderActivity, bookUri.toString())

                    val url = AbsoluteUrl(readableUri.toString())
                        ?: error("Invalid book file URL.")

                    val httpClient = DefaultHttpClient()
                    val assetRetriever = AssetRetriever(contentResolver, httpClient)
                    val asset = assetRetriever.retrieve(url).getOrElse { err ->
                        error("Could not load EPUB: ${err.message}")
                    }

                    val opener = PublicationOpener(
                        publicationParser = DefaultPublicationParser(
                            context = this@ReaderActivity,
                            httpClient = httpClient,
                            assetRetriever = assetRetriever,
                            pdfFactory = null
                        )
                    )
                    val pub = opener.open(asset, allowUserInteraction = false).getOrElse { err ->
                        error("Could not open EPUB: ${err.message}")
                    }

                    val positions = runCatching { pub.positions() }.getOrElse { emptyList() }
                    Triple(pub, savedLocator, positions)
                }
            }

            openResult.onSuccess { (pub, savedLocator, positions) ->
                if (isFinishing || isDestroyed) {
                    pub.close()
                    return@onSuccess
                }
                publication = pub
                allPositions = positions
                totalPositions = positions.size
                bookTitle = pub.metadata.title ?: "Reading"
                pub.metadata.languages.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    bookLanguage = it
                }

                tocEntries = if (pub.tableOfContents.isNotEmpty()) {
                    flattenToc(pub.tableOfContents)
                } else {
                    pub.readingOrder.mapIndexed { idx, link ->
                        TocEntry(
                            link = link,
                            title = link.title?.takeIf { it.isNotBlank() } ?: "Section ${idx + 1}",
                            depth = 0
                        )
                    }
                }

                savedLocator?.let { updateProgressState(it, pub) }

                attachNavigator(pub, savedLocator, bookUri)
            }.onFailure { err ->
                isLoading = false
                showControls = true
                errorMessage = err.localizedMessage ?: "Failed to open EPUB."
            }
        }
    }

    // The selection menu, the finished-book check and everything that
    // collects from the navigator. Built once per publication and rebuilt
    // with the navigator after a theme change, because its collectors are
    // bound to the fragment instance they were started against.
    private fun attachNavigator(pub: Publication, initialLocator: Locator?, bookUri: Uri) {
        // A SupervisorJob of its own, parented to the activity's: passing
        // lifecycleScope.coroutineContext as-is would reuse the activity's
        // own Job (CoroutineScope() keeps a context's Job when it has one),
        // and the cancel() below would then cancel lifecycleScope itself for
        // the rest of the reading session. Child of the lifecycle's job means
        // it still dies with the activity.
        navigatorViewScope?.cancel()
        navigatorViewScope = CoroutineScope(
            lifecycleScope.coroutineContext + SupervisorJob(lifecycleScope.coroutineContext[Job])
        )
        val viewScope = navigatorViewScope!!

        val selectionCallback = object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                cachedSelectionText = ""
                cachedSelectionHref = null
                // Android dismisses the action mode as soon as an item is
                // tapped, taking the WebView selection with it. Keep a copy
                // while the selection is certainly still there.
                lifecycleScope.launch {
                    runCatching {
                        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
                        nav?.currentSelection()?.locator
                    }.getOrNull()?.let { locator ->
                        val text = locator.text?.highlight?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            cachedSelectionText = text
                            cachedSelectionHref = locator.href.toString()
                        }
                    }
                }
                menu.add(0, MENU_COPY_ID, 0, "Copy")
                menu.add(0, MENU_DEFINE_ID, 1, "Define")
                menu.add(0, MENU_QUOTE_ID, 2, "Highlight")
                if (ThemePrefs.isOfflineTranslationEnabled(this@ReaderActivity) && TranslationRuntime.isAvailable()) {
                    menu.add(0, MENU_TRANSLATE_ID, 3, "Translate offline")
                }
                if (ThemePrefs.isAdvancedBookEditingEnabled(this@ReaderActivity)) {
                    menu.add(0, MENU_FIX_TEXT_ID, 4, "Fix text…")
                }
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.findItem(MENU_TRANSLATE_ID)?.isVisible =
                    ThemePrefs.isOfflineTranslationEnabled(this@ReaderActivity) && TranslationRuntime.isAvailable()
                return true
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                if (item.itemId == MENU_COPY_ID) {
                    copySelection(mode)
                    return true
                }
                if (item.itemId == MENU_DEFINE_ID) {
                    lookupSelectedWord()
                    mode.finish()
                    return true
                }
                if (item.itemId == MENU_QUOTE_ID) {
                    saveSelectionQuote(mode)
                    return true
                }
                if (item.itemId == MENU_FIX_TEXT_ID) {
                    fixSelectedText(mode)
                    return true
                }
                if (item.itemId == MENU_TRANSLATE_ID) {
                    if (ThemePrefs.isOfflineTranslationEnabled(this@ReaderActivity) && TranslationRuntime.isAvailable()) {
                        translateSelection(mode)
                    } else {
                        mode.finish()
                    }
                    return true
                }
                return false
            }

            override fun onDestroyActionMode(mode: ActionMode) {}
        }

        // Marking the book started happens once, when it is first opened;
        // attachNavigator runs again for a theme change and must not re-mark
        // it, nor pay for the write.
        if (!navigatorAttached) {
            navigatorAttached = true
            viewScope.launch(Dispatchers.IO) {
                AppDatabase.getInstance(this@ReaderActivity).bookDao().markStarted(bookUri.toString())
            }
        }

        // The final reading-order resource, not the last TOC entry or an approximate
        // positions/progress value, includes any back matter in the EPUB spine.
        val lastHref = ShelfEndDetector.uniqueLastHref(pub.readingOrder.map { it.href.toString() })
        val fixedLayout = pub.metadata.presentation.layout == EpubLayout.FIXED
        var endCheck: Job? = null

        fun isLastResource(locator: Locator): Boolean =
            ShelfEndDetector.isLastResource(lastHref, locator.href.toString())

        fun finishOnce() {
            if (finishedHereState) return
            finishedHereState = true
            showFinishedCard = true
            lifecycleScope.launch(Dispatchers.IO) {
                AppDatabase.getInstance(this@ReaderActivity).bookDao().markFinished(bookUri.toString())
            }
        }

        val paginationListener = object : EpubNavigatorFragment.PaginationListener {
            override fun onPageChanged(pageIndex: Int, totalPages: Int, locator: Locator) {
                if (fixedLayout) return
                endCheck?.cancel()
                if (!isLastResource(locator)) {
                    finishedHereState = false
                    return
                }
                val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment ?: return
                val config = nav.settings.value
                // Readium's page index is physical, so RTL ends at index zero.
                // Vertical writing uses a different axis; fail closed for that case.
                if (config.verticalText) return
                if (!config.scroll) {
                    val lastPage = ShelfEndDetector.isLastPage(
                        pageIndex, totalPages, config.readingProgression == ReadingProgression.RTL
                    )
                    if (!lastPage) {
                        finishedHereState = false
                        return
                    }
                }
                endCheck = viewScope.launch {
                    // Give Readium's location and layout time to settle, then ensure the
                    // currently rendered resource is still the one from this callback.
                    delay(200)
                    if (nav.currentLocator.value != locator || nav.settings.value != config) return@launch
                    val script = if (config.scroll) END_SCROLL_SCRIPT else READY_SCRIPT
                    val rendered = try {
                        nav.evaluateJavascript(script)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (rendered != "true") {
                        if (config.scroll) finishedHereState = false
                        return@launch
                    }
                    val visible = try {
                        nav.firstVisibleElementLocator()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    } ?: return@launch
                    if (isLastResource(visible) && nav.currentLocator.value == locator && nav.settings.value == config) {
                        finishOnce()
                    }
                }
            }
        }

        val navigatorFactory = EpubNavigatorFactory(pub)
        supportFragmentManager.fragmentFactory = navigatorFactory.createFragmentFactory(
            initialLocator = initialLocator,
            initialPreferences = settings.toEpubPreferences(),
            listener = object : EpubNavigatorFragment.Listener {
                override fun onExternalLinkActivated(url: AbsoluteUrl) {
                    this@ReaderActivity.runOnUiThread { pendingExternalLink = url.toString() }
                }
            },
            paginationListener = paginationListener,
            configuration = EpubNavigatorFragment.Configuration(
                readiumCssRsProperties = RsProperties(
                    // Translucent so the page's own text colour stays readable
                    // on light, sepia and dark reader themes alike.
                    selectionBackgroundColor = ReadiumColor.Int(0x663B82F6)
                ),
                selectionActionModeCallback = selectionCallback
            )
        )
        supportFragmentManager.beginTransaction()
            .replace(containerId, EpubNavigatorFragment::class.java, Bundle(), NAV_TAG)
            .commitNowAllowingStateLoss()

        val navigator = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
        navigator?.apply {
            // Edge taps are the main way a page is turned, so e-ink has
            // to reach this too: Readium's adapter animates by default
            // and reads its switch once, at construction.
            // Qualified: unqualified, `settings` here is the navigator's
            // own preferences flow and has no pageTheme of ours.
            edgeTapAdapter = EInkEdgeTapAdapter(this).also { it.animated = this@ReaderActivity.settings.pageTheme != ReaderPageTheme.EINK }
            addInputListener(edgeTapAdapter!!)
            addInputListener(object : InputListener {
                override fun onTap(event: TapEvent): Boolean {
                    // An edge tap is a page turn, not a request for the
                    // controls: handling it here made the bars flash up
                    // on every page turned by tapping. TapEvent.point is
                    // in pixels relative to this view, so it has to be
                    // turned into a fraction before it means anything.
                    val width = view?.width ?: 0
                    val fraction = if (width > 0) event.point.x / width else 0.5f
                    if (fraction < 0.32f || fraction > 0.68f) return false
                    showControls = !showControls
                    if (showControls) interactionTick++
                    applyImmersiveSystemBars()
                    return true
                }
            })

            // Saved quotes are drawn in the page text through Readium's
            // decorations. A quote whose stored locator has no precise range
            // simply draws nothing, which is the safe failure.
            (this as? DecorableNavigator)?.let { decorable ->
                val decorationDao = AppDatabase.getInstance(this@ReaderActivity).bookDao()
                viewScope.launch {
                    decorationDao.observeQuotes(bookEntity?.id ?: -1L).collect { savedQuotes ->
                        val decorations = savedQuotes.mapNotNull { quote ->
                            val locator = quote.locatorJson
                                ?.let { json -> runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull() }
                                ?: return@mapNotNull null
                            Decoration(
                                id = "quote-${quote.id}",
                                locator = locator,
                                style = Decoration.Style.Highlight(tint = HighlightColor.tintOf(quote.highlightColor))
                            )
                        }
                        runCatching { decorable.applyDecorations(decorations, "quotes") }
                    }
                }
            }

            // Seed the indicator before the first page change arrives.
            currentLoc = currentLocator.value
            viewScope.launch {
                currentLocator.drop(1).collect { locator ->
                    currentLoc = locator
                    bookmarkOverride = null
                    if (fixedLayout) {
                        // Fixed-layout resources are pages. Readium reports the left
                        // resource of a spread, so a final right-hand page may be missed.
                        if (isLastResource(locator)) finishOnce() else finishedHereState = false
                    }
                    val recentlyChangedPrefs =
                        System.currentTimeMillis() - lastPreferenceChangeAt < 1000L
                    if (showControls && !recentlyChangedPrefs) {
                        showControls = false
                        applyImmersiveSystemBars()
                    }
                    val (_, progressRatio) = updateProgressState(locator, pub)
                    saveLocatorNow(locator, progressRatio)
                }
            }
        }

        isLoading = false
        showControls = false
        applyImmersiveSystemBars()
    }

    // Rebuilds the navigator so every page — the one open and its neighbours
    // in the pager — is served afresh with the current preferences. Readium
    // injects a page's CSS variables at load time and updates an open page
    // in place only for the font size, so navigating to the same locator
    // (which only scrolls) left the text on the old theme while the window,
    // bars and warm tint had already changed. Carrying the locator as the
    // new fragment's initial locator both keeps the reader's place and
    // sidesteps the race with its own saved-state restore.
    private fun reloadNavigatorWithCurrentTheme() {
        val pub = publication ?: return
        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
        val locator = nav?.currentLocator?.value ?: currentLoc
        isLoading = true
        attachNavigator(pub, locator, readerFileUri ?: return)
    }

    private fun scheduleAppearanceReload() {
        appearanceReloadJob?.cancel()
        appearanceReloadJob = lifecycleScope.launch {
            delay(400)
            if (!isFinishing && !isDestroyed) reloadNavigatorWithCurrentTheme()
        }
    }

    private fun updateProgressState(locator: Locator, pub: Publication): Pair<Int, Double> {
        val pos = locator.locations.position ?: 0
        val rawTotal = locator.locations.totalProgression ?: 0.0
        val lastIndex = pub.readingOrder.lastIndex
        val curResIdx = pub.readingOrder.indexOfFirst { it.href.toString() == locator.href.toString() }
        val chapterProg = locator.locations.progression ?: 0.0

        val atEnd = (totalPositions > 0 && pos >= totalPositions) ||
            rawTotal >= 0.992 ||
            (lastIndex >= 0 && curResIdx == lastIndex && chapterProg >= 0.85)

        val pct = if (atEnd) 100 else (rawTotal * 100).roundToInt().coerceIn(0, 99)
        val ratio = if (atEnd) 1.0 else rawTotal.coerceIn(0.0, 0.99)

        currentPosition = if (atEnd && totalPositions > 0) totalPositions else pos
        progressPercent = pct
        chapterTitle = locator.title?.takeIf { it.isNotBlank() }
            ?: tocEntries.firstOrNull { it.link.href.toString().substringBefore('#') == locator.href.toString().substringBefore('#') }?.title
            ?: ""

        return pct to ratio
    }

    private fun seekToFraction(fraction: Float) {
        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment ?: return
        if (allPositions.isNotEmpty()) {
            val idx = (fraction * (allPositions.size - 1)).roundToInt().coerceIn(0, allPositions.lastIndex)
            nav.go(allPositions[idx], animated = false)
        }
    }

    private fun runInBookSearch(query: String) {
        val pub = publication ?: return
        val trimmed = query.trim()
        if (trimmed.isBlank()) return

        isSearchingBook = true
        searchResults = emptyList()

        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                val collected = mutableListOf<Locator>()
                runCatching {
                    val iter = pub.search(trimmed) ?: return@runCatching
                    try {
                        while (collected.size < 60) {
                            val page = iter.next().getOrNull() ?: break
                            collected.addAll(page.locators)
                        }
                    } finally {
                        iter.close()
                    }
                }
                collected
            }
            isSearchingBook = false
            searchResults = found
        }
    }

    private fun jumpToQuote(quote: QuoteEntity) {
        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment ?: return
        val locator = quote.locatorJson?.let { json ->
            runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull()
        } ?: return
        nav.go(locator, animated = settings.pageTheme != ReaderPageTheme.EINK)
        showControls = false
        applyImmersiveSystemBars()
    }

    /** Two locators are the same place when they share a resource and a position in it. */
    private fun Locator.samePlaceAs(other: Locator?): Boolean {
        if (other == null) return false
        if (href.toString() != other.href.toString()) return false
        val here = locations.progression
        val there = other.locations.progression
        if (here != null && there != null) return kotlin.math.abs(here - there) < 0.002
        return locations.position != null && locations.position == other.locations.position
    }

    private fun currentBookmark(): BookmarkEntity? {
        val locator = currentLoc ?: return null
        return bookmarks.firstOrNull { bookmark ->
            bookmark.locatorJson?.let { json ->
                runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull()?.samePlaceAs(locator)
            } ?: false
        }
    }


    private fun applyPendingQuote(pending: PendingQuote, color: HighlightColor) {
        pendingQuote = null
        lifecycleScope.launch {
            val message = withContext(Dispatchers.IO) {
                val dao = AppDatabase.getInstance(this@ReaderActivity).bookDao()
                val existing = dao.getQuotesForBookOnce(pending.bookId)
                    .firstOrNull { QuoteIdentity.samePassage(it.locatorJson, pending.locatorJson) }
                if (existing != null) {
                    dao.setQuoteColor(existing.id, color.name)
                    "Colour updated"
                } else {
                    dao.insertQuote(
                        QuoteEntity(
                            bookId = pending.bookId,
                            text = pending.text,
                            locatorJson = pending.locatorJson,
                            label = pending.label,
                            highlightColor = color.name
                        )
                    )
                    "Highlight saved"
                }
            }
            android.widget.Toast.makeText(this@ReaderActivity, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** A bookmark is the current position, labelled with the chapter it falls in. */
    /**
     * One tap marks the page, a second tap takes the mark away. Before this the
     * icon only ever added, so tapping it twice left two bookmarks on the same
     * page and no way to undo from the reader.
     */
    private fun toggleBookmark() {
        val existing = currentBookmark()
        bookmarkOverride = existing == null
        if (existing != null) {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    AppDatabase.getInstance(applicationContext).bookDao().deleteBookmark(existing.id)
                }
                bookmarkOverride = null
                android.widget.Toast.makeText(this@ReaderActivity, "Bookmark removed", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        addBookmark()
    }

    private fun addBookmark() {
        val book = bookEntity ?: return
        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment ?: return
        val locator = nav.currentLocator.value ?: return
        val label = chapterTitle.takeIf { it.isNotBlank() }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                AppDatabase.getInstance(applicationContext).bookDao().insertBookmark(
                    BookmarkEntity(
                        bookId = book.id,
                        locatorJson = locator.toJSON().toString(),
                        label = label
                    )
                )
            }
            bookmarkOverride = null
            android.widget.Toast.makeText(this@ReaderActivity, "Bookmark saved", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun jumpToBookmark(bookmark: BookmarkEntity) {
        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment ?: return
        val locator = bookmark.locatorJson?.let { json ->
            runCatching { Locator.fromJSON(JSONObject(json)) }.getOrNull()
        } ?: return
        nav.go(locator, animated = settings.pageTheme != ReaderPageTheme.EINK)
        showControls = false
        applyImmersiveSystemBars()
    }

    /** Opens the correction dialog on the passage under the selection. */
    private fun fixSelectedText(mode: ActionMode) {
        lifecycleScope.launch {
            val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
            val locator = try {
                nav?.currentSelection()?.locator
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                mode.finish()
            }
            if (locator == null) {
                android.widget.Toast.makeText(
                    this@ReaderActivity, "Could not read the selected text.", android.widget.Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            nav?.clearSelection()
            val fresh = locator.text?.highlight?.trim().orEmpty()
            // Fall back to the copy taken when the action mode appeared.
            textFixFind = fresh.ifEmpty { cachedSelectionText }
            textFixHref = locator.href.toString().ifEmpty { cachedSelectionHref }
            textFixWholeBook = false
            showTextFix = true
        }
    }

    private fun saveSelectionQuote(mode: ActionMode) {
        lifecycleScope.launch {
            val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
            val locator = try {
                nav?.currentSelection()?.locator
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                mode.finish()
            }
            val text = QuoteText.normalize(locator?.text?.highlight ?: "")
            if (locator == null || text == null) {
                android.widget.Toast.makeText(this@ReaderActivity, "Could not read the selected text.", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            nav?.clearSelection()
            val json = locator.toJSON().toString()
            val pending = withContext(Dispatchers.IO) {
                val dao = AppDatabase.getInstance(this@ReaderActivity).bookDao()
                val book = currentBookUriString?.let { dao.getByUri(it) } ?: return@withContext null
                PendingQuote(
                    bookId = book.id,
                    text = text,
                    locatorJson = json,
                    label = locator.title?.takeIf { it.isNotBlank() } ?: chapterTitle.takeIf { it.isNotBlank() },
                    alreadySaved = dao.getQuotesForBookOnce(book.id)
                        .any { QuoteIdentity.samePassage(it.locatorJson, json) }
                )
            }
            if (pending == null) {
                android.widget.Toast.makeText(
                    this@ReaderActivity,
                    "This book is not in the library anymore.",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            pendingQuote = pending
        }
    }

    private fun translateSelection(mode: ActionMode) {
        lifecycleScope.launch {
            val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
            val selected = try {
                nav?.currentSelection()?.locator?.text?.highlight?.trim()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                mode.finish()
            }
            if (selected.isNullOrBlank()) {
                android.widget.Toast.makeText(this@ReaderActivity, "Could not read the selected text.", android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            nav?.clearSelection()
            if (!ThemePrefs.isOfflineTranslationEnabled(this@ReaderActivity) || !TranslationRuntime.isAvailable()) return@launch
            ReaderTranslationDialog(this@ReaderActivity, forceDark = settings.pageTheme.isDarkChrome).show(selected)
        }
    }

    private fun copySelection(mode: ActionMode) {
        lifecycleScope.launch {
            val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
            val fresh = try {
                nav?.currentSelection()?.locator?.text?.highlight?.trim()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                mode.finish()
            }
            // The live selection can disappear with the action mode; the copy
            // taken when the menu opened is the fallback.
            val text = fresh?.takeIf { it.isNotBlank() }
                ?: cachedSelectionText.trim().takeIf { it.isNotBlank() }
            if (text == null) {
                android.widget.Toast.makeText(
                    this@ReaderActivity, "Could not read the selected text.", android.widget.Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            nav?.clearSelection()
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Selected text", text))
            android.widget.Toast.makeText(this@ReaderActivity, "Copied", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** Shares the file on disk, so a book just fixed in the reader goes out corrected. */
    private fun shareBook() {
        val book = bookEntity ?: run {
            android.widget.Toast.makeText(
                this@ReaderActivity, "This book is not in the library anymore.", android.widget.Toast.LENGTH_LONG
            ).show()
            return
        }
        lifecycleScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                runCatching { FileOpener.prepareShareIntent(this@ReaderActivity, listOf(book)) }
            }
            prepared.onSuccess { chooser ->
                runCatching { startActivity(chooser) }.onFailure {
                    android.widget.Toast.makeText(
                        this@ReaderActivity, "No app can share this book.", android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }.onFailure { error ->
                android.widget.Toast.makeText(
                    this@ReaderActivity,
                    "Could not prepare this book to share: ${error.localizedMessage ?: "unknown error"}",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun lookupSelectedWord() {
        lifecycleScope.launch {
            val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment ?: return@launch
            val selected = nav.currentSelection()?.locator?.text?.highlight?.trim()
            nav.clearSelection()
            if (selected.isNullOrBlank()) return@launch

            dictWord = selected
            dictLoading = true
            dictEntry = null

            val result = withContext(Dispatchers.IO) {
                WordDictionary.lookup(selected, bookLanguage)
            }
            dictLoading = false
            dictEntry = result
        }
    }

    // The edge-tap listener. Readium's adapter takes its animation switch at
    // construction, so it cannot follow a theme change made mid-book; this one
    // carries the switch as a field that applyAllSettings keeps current.
    private class EInkEdgeTapAdapter(
        private val navigator: EpubNavigatorFragment
    ) : InputListener {
        var animated: Boolean = true

        override fun onTap(event: TapEvent): Boolean {
            if (navigator.overflow.value.scroll) return false
            val width = navigator.publicationView.width.toDouble()
            if (width <= 0) return false
            val edge = maxOf(80.0, 0.3 * width)
            val forward = navigator.overflow.value.readingProgression == ReadingProgression.LTR
            return when {
                event.point.x >= width - edge ->
                    if (forward) navigator.goForward(animated = animated) else navigator.goBackward(animated = animated)
                event.point.x <= edge ->
                    if (forward) navigator.goBackward(animated = animated) else navigator.goForward(animated = animated)
                else -> false
            }
        }
    }

    private var edgeTapAdapter: EInkEdgeTapAdapter? = null

    private fun applyAllSettings(reloadPage: Boolean = false) {
        lastPreferenceChangeAt = System.currentTimeMillis()
        // Readium's edge-tap adapter takes its animation switch once, at
        // construction, so keep ours in step with the live theme instead.
        edgeTapAdapter?.animated = settings.pageTheme != ReaderPageTheme.EINK
        applyWindowSettings()
        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
        // Recording the preferences is what the next page load will use,
        // because Readium serves each document through its CSS injector at
        // load time. An open page keeps the variables it was loaded with —
        // submitPreferences alone never repaints it, and go() to the same
        // locator only scrolls — so an appearance change also rebuilds the
        // navigator after a pause, which re-serves the current page and its
        // neighbours with the new styles. Doing it here, straight away,
        // would rebuild on every tick of the appearance sliders.
        nav?.submitPreferences(settings.toEpubPreferences())
        if (reloadPage) scheduleAppearanceReload()
    }

    /** One theme for the whole reader, page colours included: see toEpubPreferences. */
    private fun ReaderSettings.isAppearanceChange(other: ReaderSettings): Boolean =
        pageTheme != other.pageTheme || font != other.font ||
            fontSize != other.fontSize || lineHeight != other.lineHeight ||
            pageMargins != other.pageMargins || originalBookStyle != other.originalBookStyle ||
            scrollMode != other.scrollMode || twoPage != other.twoPage

    private fun applyWindowSettings() {
        // The window is painted underneath everything, warm tint included, so
        // the page colour itself is set here; the tint goes on top of the page
        // and is re-set from the one slider value every time, never added to
        // whatever was there before.
        rootLayout.setBackgroundColor(settings.pageTheme.windowBgInt)

        @Suppress("DEPRECATION")
        window.statusBarColor = settings.pageTheme.windowBgInt
        @Suppress("DEPRECATION")
        window.navigationBarColor = settings.pageTheme.windowBgInt
        window.decorView.setBackgroundColor(settings.pageTheme.windowBgInt)

        val alpha = (settings.warmTint * 165).roundToInt().coerceIn(0, 120)
        warmTintView.setBackgroundColor(AndroidColor.argb(alpha, 255, 145, 35))

        val lp = window.attributes
        lp.screenBrightness = if (settings.brightness >= 0f) {
            settings.brightness.coerceIn(0.05f, 1.0f)
        } else {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        window.attributes = lp

        if (settings.keepScreenAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        requestedOrientation = settings.orientation.androidMode
        applyTouchLock()
        applyImmersiveSystemBars()
    }

    private fun applyTouchLock() {
        val locked = settings.touchLocked
        touchLockView?.visibility = if (locked) View.VISIBLE else View.GONE
        if (locked) {
            showControls = false
            lastCenterTapAt = 0L
        }
    }

    private fun showTouchLockHint() {
        val now = SystemClock.uptimeMillis()
        if (now - lastTouchLockHintAt > 3000L) {
            lastTouchLockHintAt = now
            android.widget.Toast.makeText(
                this,
                TouchLockEscape.LOCKED_HINT,
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun unlockTouchFromGesture() {
        val updated = settings.copy(touchLocked = false)
        settings = updated
        ReaderSettingsStore.save(this, updated)
        applyTouchLock()
        showControls = true
        interactionTick++
        applyImmersiveSystemBars()
        android.widget.Toast.makeText(
            this,
            TouchLockEscape.UNLOCKED_MESSAGE,
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    private fun canToggleTouchByGesture(): Boolean =
        !isLoading && errorMessage == null && touchLockPrompt == null &&
            !showToc && !showAppearance && !showSearch && dictWord == null &&
            !showQuotes && !showBookmarks && !showTextFix && !showHealthCheck &&
            !showChapters && !showStyles && !showSplitBook && pendingQuote == null &&
            pendingExternalLink == null && !showFinishedCard

    private fun requestTouchLockToggleFromGesture() {
        if (!canToggleTouchByGesture()) return
        touchLockPrompt = if (settings.touchLocked) TouchLockPrompt.Disable else TouchLockPrompt.Enable
    }

    private fun lockTouchFromGesture() {
        if (settings.touchLocked) return
        val updated = settings.copy(touchLocked = true)
        settings = updated
        ReaderSettingsStore.save(this, updated)
        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
        runCatching { nav?.clearSelection() }
        applyTouchLock()
        applyImmersiveSystemBars()
        android.widget.Toast.makeText(
            this,
            TouchLockEscape.LOCKED_HINT,
            android.widget.Toast.LENGTH_LONG
        ).show()
    }

    private fun applyImmersiveSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !settings.pageTheme.isDarkChrome
        controller.isAppearanceLightNavigationBars = !settings.pageTheme.isDarkChrome

        val anySheet = showToc || showAppearance || showSearch || dictWord != null || touchLockPrompt != null
        if (settings.immersiveMode && !showControls && !anySheet && !isLoading) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP && volumeKeyGuard.consumeUp(event.keyCode)) return true
        // Intercept before the Readium WebView can turn an arrow, Page Down or
        // Space into its own scrolling: a Boox side button or page-turner often
        // sends exactly those keys.
        if (settings.touchLocked && event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (event.action == KeyEvent.ACTION_DOWN) finish()
            return true
        }
        if (handlePageKey(event)) {
            if (event.action == KeyEvent.ACTION_DOWN) volumeKeyGuard.onConsumedDown(event.keyCode)
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) volumeKeyGuard.onDownPassedThrough(event.keyCode)
        return super.dispatchKeyEvent(event)
    }

    private fun handlePageKey(event: KeyEvent): Boolean {
        val anySheet = showToc || showAppearance || showSearch || dictWord != null || touchLockPrompt != null ||
            showQuotes || showBookmarks || pendingExternalLink != null || showTextFix ||
            showHealthCheck || showChapters || showStyles || showSplitBook ||
            pendingQuote != null || showFinishedCard
        // While read-aloud is active the keys must change the volume, not the page.
        if (settings.volumeKeysTurnPages && !anySheet && !isLoading && ttsState == TtsState.IDLE) {
            if (PageKeys.isPageTurn(event.keyCode)) {
                // One press, one page: holding a key must not run through a
                // chapter and overshoot the place the reader wanted. Key-up
                // is consumed too so it cannot become a click elsewhere.
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
                    val animate = settings.pageTheme != ReaderPageTheme.EINK
                    if (PageKeys.isForward(event.keyCode)) {
                        nav?.goForward(animated = animate)
                    } else {
                        nav?.goBackward(animated = animate)
                    }
                    if (showControls) showControls = false
                }
                return true
            }
        }
        return false
    }

    private fun openExternalLink(url: String) {
        val uri = runCatching { Uri.parse(url) }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        if (uri == null || (scheme != "http" && scheme != "https" && scheme != "mailto")) {
            android.widget.Toast.makeText(this, "This link cannot be opened: $url", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "No app can open this link.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun flattenToc(links: List<Link>, depth: Int = 0): List<TocEntry> {
        val result = mutableListOf<TocEntry>()
        for (link in links) {
            val label = link.title?.takeIf { it.isNotBlank() } ?: "Chapter"
            result.add(TocEntry(link = link, title = label, depth = depth))
            if (link.children.isNotEmpty()) {
                result.addAll(flattenToc(link.children, depth + 1))
            }
        }
        return result
    }

    /**
     * Opens the book again from scratch. The navigator holds the text it parsed
     * at open time, so an edited chapter stays stale until the publication is
     * read from disk once more; the saved position is reloaded with it.
     */
    private fun reopenAfterEdit() {
        val uri = currentBookUriString ?: return
        startActivity(
            Intent(this, ReaderActivity::class.java).apply { putExtra("book_uri", uri) }
        )
        finish()
    }

    private fun saveLocatorNow(locator: Locator, progressRatio: Double) {
        val uriStr = currentBookUriString ?: return
        val json = locator.toJSON().toString()
        val now = System.currentTimeMillis()
        val appCtx = applicationContext

        CoroutineScope(Dispatchers.IO).launch {
            AppDatabase.getInstance(appCtx).bookDao()
                .updateReadingPosition(uriStr, json, progressRatio, now)
            BookHistoryStore.saveLocator(appCtx, uriStr, json, progressRatio)
        }
    }

    override fun onResume() {
        super.onResume()
        startReadingSession()
    }

    override fun onPause() {
        super.onPause()
        touchLockHoldDetector.clear()
        volumeKeyGuard.clear()
        closeReadingSession()
        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment
        val pub = publication
        val loc = nav?.currentLocator?.value
        if (loc != null && pub != null) {
            val (_, ratio) = updateProgressState(loc, pub)
            saveLocatorNow(loc, ratio)
        }
    }

    private fun startReadingSession() {
        val book = bookEntity ?: return
        if (readingSessionId != null) return
        val start = System.currentTimeMillis()
        readingSessionStart = start
        lifecycleScope.launch {
            readingSessionId = withContext(Dispatchers.IO) {
                AppDatabase.getInstance(applicationContext).bookDao()
                    .insertReadingSession(ReadingSessionEntity(bookId = book.id, startedAt = start, endedAt = start))
            }
        }
    }

    private fun closeReadingSession() {
        val id = readingSessionId ?: return
        val start = readingSessionStart
        readingSessionId = null
        val end = System.currentTimeMillis()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val dao = AppDatabase.getInstance(applicationContext).bookDao()
                // Half a minute or less is an accidental open, not reading.
                if (end - start < 30_000L) dao.deleteReadingSession(id)
                else dao.closeReadingSession(id, start, end)
            }
        }
    }

    private fun toggleTts() {
        val nav = supportFragmentManager.findFragmentByTag(NAV_TAG) as? EpubNavigatorFragment ?: return
        val pub = publication ?: return
        val controller = ttsController ?: TtsController(
            context = this,
            publication = pub,
            scope = lifecycleScope,
            onStateChanged = { state ->
                ttsState = state
                TtsPlayback.state = state
                syncTtsService(state)
            },
            onTurnPage = { nav.goForward(animated = false) },
            onBottomText = {
                runCatching {
                    val raw = nav.evaluateJavascript(BOTTOM_TEXT_SCRIPT).orEmpty().trim().trim('"')
                    if (raw.isEmpty()) null else java.net.URLDecoder.decode(raw, "UTF-8")
                }.getOrNull()
            },
            onChapterChanged = { link -> nav.go(link, animated = false) },
            onHighlight = { locator ->
                val decorations = locator?.let {
                    listOf(
                        org.readium.r2.navigator.Decoration(
                            "tts-highlight",
                            it,
                            org.readium.r2.navigator.Decoration.Style.Highlight(tint = 0x55FFC107)
                        )
                    )
                } ?: emptyList()
                lifecycleScope.launch {
                    runCatching { nav.applyDecorations(decorations, "tts") }
                }
            },
            onError = { message ->
                ttsState = TtsState.IDLE
                TtsPlayback.state = TtsState.IDLE
                syncTtsService(TtsState.IDLE)
                android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
            }
        ).also { ttsController = it }
        TtsPlayback.controller = controller
        TtsPlayback.title = bookTitle
        TtsPlayback.author = bookEntity?.author.orEmpty()
        TtsPlayback.coverPath = bookEntity?.coverPath
        TtsPlayback.bookUri = currentBookUriString
        when (controller.currentState) {
            TtsState.PLAYING -> controller.pause()
            TtsState.PAUSED -> controller.resume()
            TtsState.IDLE -> controller.start(nav.currentLocator.value)
        }
    }

    private fun syncTtsService(state: TtsState) {
        if (state == TtsState.IDLE) {
            if (TtsPlayback.serviceRunning) TtsService.stop(this)
        } else if (TtsPlayback.serviceRunning) {
            startService(Intent(this, TtsService::class.java).setAction(TtsService.ACTION_UPDATE))
        } else {
            TtsService.start(this)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        touchLockHoldDetector.clear()
        TtsPlayback.controller = null
        TtsPlayback.state = TtsState.IDLE
        if (TtsPlayback.serviceRunning) TtsService.stop(this)
        ttsController?.release()
        ttsController = null
        publication?.close()
    }
}
