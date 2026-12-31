package com.example.myebookapp
import android.content.Intent
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.paging.*
import androidx.paging.compose.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LibraryTab(val title: String, val sourceFormat: String? = null) {
    ALL("All Books"), RECENT("Recent"), FAV("Favorites"), READING("Reading"),
    TBR("To Read"), DONE("Finished"), CONV("To Convert"),
    EPUB("EPUB"), COMICS("Comics (CBR/CBZ)"), PDFS("PDF"),
    TXT("TXT", "TXT"), HTML("HTML", "HTML"), FB2("FB2", "FB2"),
    DOC("DOC", "DOC"), DOCX("DOCX", "DOCX"), RTF("RTF", "RTF"), ODT("ODT", "ODT"),
    CREATED("Created", "CREATED"),
    LOCALSEND("Received via LocalSend"),
    UNFILED("Not in a custom shelf")
}
data class PendingConvertTarget(val uri: Uri, val fileName: String, val existingBookId: Long? = null)
data class ConversionFailure(val book: BookEntity, val reason: String)

class MainActivity : ComponentActivity() {
companion object {
    var didAutoOpen = false
    var didAutoOpenLastBook = false
    var pendingArticleUrl by mutableStateOf<String?>(null)
}
override fun onCreate(s: Bundle?) {
    super.onCreate(s)
    if (s == null) {
        didAutoOpen = false
        didAutoOpenLastBook = false
        handleI(intent)
    }
    setContent {
val c = LocalContext.current; var m by remember { mutableStateOf(ThemePrefs.getMode(c)) }
var a by remember { mutableStateOf(ThemePrefs.getAccent(c)) }; var am by remember { mutableStateOf(ThemePrefs.isAmoled(c)) }
MyEbookTheme(mode=m, accent=a, amoledDark=am) {
LibraryScreen(m, a, am, { m=it; ThemePrefs.saveMode(c,it) }, { a=it; ThemePrefs.saveAccent(c,it) }, { am=it; ThemePrefs.saveAmoled(c,it) })
}
}
}
override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); handleI(i) }

private fun handleI(i: Intent?) {
    when (i?.action) {
        Intent.ACTION_VIEW -> i.data?.let { importAndOpen(listOf(it)) }
        Intent.ACTION_SEND -> {
            val files = sentFiles(i)
            if (files.isNotEmpty()) {
                importAndOpen(files)
            } else {
                val text = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
                if (text.isNotBlank()) importSharedText(text)
            }
        }
        Intent.ACTION_SEND_MULTIPLE -> {
            val files = sentFiles(i)
            if (files.isNotEmpty()) importAndOpen(files)
        }
    }
}

private fun importAndOpen(uris: List<Uri>) {
    if (uris.isEmpty()) return
    didAutoOpen = true
    lifecycleScope.launch {
        try {
            val books = ArrayList<BookEntity>()
            val shelves = LinkedHashSet<String>()
            val errors = ArrayList<String>()
            for (uri in uris) {
                try {
                    val batch = withContext(Dispatchers.IO) { ExternalImport.importBatch(applicationContext, uri) }
                    books += batch.books
                    batch.shelfName?.let { shelves += it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errors += e.localizedMessage ?: "Could not open the file."
                }
            }
            val book = books.singleOrNull()
            if (book != null && uris.size == 1 && errors.isEmpty() && shelves.isEmpty()) {
                when (book.format) {
                    "EPUB", "CBZ", "CBR", "PDF" -> openInReader(this@MainActivity, book)
                    else -> Toast.makeText(
                        this@MainActivity,
                        "${book.title} added to your library.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } else if (books.isNotEmpty()) {
                val shelfText = if (shelves.size == 1) " to shelf \"${shelves.first()}\"" else ""
                val suffix = if (errors.isEmpty()) "" else " ${errors.size} could not be opened."
                Toast.makeText(
                    this@MainActivity,
                    "Added ${books.size} ${if (books.size == 1) "book" else "books"} to your library$shelfText.$suffix",
                    Toast.LENGTH_LONG
                ).show()
            } else if (errors.isNotEmpty()) {
                Toast.makeText(this@MainActivity, errors.first(), Toast.LENGTH_LONG).show()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Toast.makeText(
                this@MainActivity,
                e.localizedMessage ?: "Could not open the file.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}

private fun importSharedText(text: String) {
    if (ThemePrefs.isArticleToEpubEnabled(this)) {
        val link = ArticleToEpub.linkFromSharedText(text)
        if (link != null) {
            pendingArticleUrl = link
            return
        }
    }
    didAutoOpen = true
    lifecycleScope.launch {
        try {
            val book = withContext(Dispatchers.IO) { ExternalImport.importSharedText(applicationContext, text) }
            openInReader(this@MainActivity, book)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Toast.makeText(this@MainActivity, e.localizedMessage ?: "Could not save the shared text.", Toast.LENGTH_LONG).show()
        }
    }
}

@Suppress("DEPRECATION")
private fun sentFiles(i: Intent): List<Uri> {
    val uris = ArrayList<Uri>()
    if (i.action == Intent.ACTION_SEND_MULTIPLE) {
        val list = if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        if (list != null) uris.addAll(list)
    } else {
        val single = if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else i.getParcelableExtra(Intent.EXTRA_STREAM)
        if (single != null) uris.add(single)
    }
    return uris
}
}

@Composable
private fun LibrarySearchField(onCommit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    LaunchedEffect(text) {
        delay(300)
        val q = text.trim()
        // A one-letter prefix would scan a huge part of the search index.
        onCommit(if (q.length >= 2) q else "")
    }
    Column {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text("Search...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (text.trim().length == 1) {
            Text(
                "Type at least 2 letters",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DrawerSectionHeader(title: String, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(top = 12.dp, bottom = 4.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Icon(
            imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = if (expanded) "Collapse $title" else "Expand $title"
        )
    }
}

/**
 * A top-level drawer entry, lined up with the section titles above it. Settings
 * and the guide are the same rank as "Custom shelves" and "Add & scan", so they
 * share their left edge rather than the deeper indent used for the items inside
 * a section.
 */
@Composable
private fun DrawerAction(title: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(top = 12.dp, bottom = 4.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerShelfItem(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    badge: String? = null,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    val container = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    val content = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = container, shape = RoundedCornerShape(28.dp), modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    color = content,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = content,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (badge != null) {
                Spacer(Modifier.width(8.dp))
                Text(badge, style = MaterialTheme.typography.labelMedium, color = content)
            }
        }
    }
}

@Composable
private fun DrawerTabItem(tab: LibraryTab, count: Int, selected: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    DrawerShelfItem(
        title = tab.title,
        badge = "$count",
        selected = selected,
        onClick = onClick,
        onLongClick = onLongClick
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(tm: AppThemeMode, acc: AppAccent, am: Boolean, onT: (AppThemeMode)->Unit, onA: (AppAccent)->Unit, onAm: (Boolean)->Unit) {
val ctx = LocalContext.current; val scp = rememberCoroutineScope(); val dao = remember { AppDatabase.getInstance(ctx).bookDao() }
LaunchedEffect(Unit) {
    LibraryScanner.logEvent(ctx, "Library screen shown ${SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()} ms after app start")
}
val visibilityPrefs = remember { ctx.getSharedPreferences("library_visibility", Context.MODE_PRIVATE) }
var showConvertedOriginals by remember { mutableStateOf(visibilityPrefs.getBoolean("show_converted_originals", false)) }
val drw = rememberDrawerState(DrawerValue.Closed); val total by remember(showConvertedOriginals) { dao.observeTotalCount(showConvertedOriginals) }.collectAsState(0)
val toConv by remember(showConvertedOriginals) { dao.observeToConvertCount(showConvertedOriginals) }.collectAsState(0); val scanS by LibraryScanner.status.collectAsState()
val epubCount by remember(showConvertedOriginals) { dao.observeFormatCount(listOf("EPUB"), showConvertedOriginals) }.collectAsState(0)
val comicsCount by remember(showConvertedOriginals) { dao.observeFormatCount(listOf("CBZ", "CBR"), showConvertedOriginals) }.collectAsState(0)
val pdfCount by remember(showConvertedOriginals) { dao.observeFormatCount(listOf("PDF"), showConvertedOriginals) }.collectAsState(0)
val sourceFormatCounts by remember(showConvertedOriginals) {
    dao.observeSourceFormatCounts(showConvertedOriginals)
}.collectAsState(initial = emptyList<SourceFormatCount>())
val receivedViaLocalSendCount by remember(showConvertedOriginals) {
    dao.observeReceivedViaLocalSendCount(showConvertedOriginals)
}.collectAsState(0)
val unshelvedCount by remember(showConvertedOriginals) { dao.observeUnshelvedCount(showConvertedOriginals) }.collectAsState(0)
val recentCount by remember(showConvertedOriginals) { dao.observeRecentCount(showConvertedOriginals) }.collectAsState(0)
val favoriteCount by remember(showConvertedOriginals) { dao.observeFavoriteCount(showConvertedOriginals) }.collectAsState(0)
val readingCount by remember(showConvertedOriginals) { dao.observeStatusCount("READING", showConvertedOriginals) }.collectAsState(0)
val toReadCount by remember(showConvertedOriginals) { dao.observeStatusCount("TBR", showConvertedOriginals) }.collectAsState(0)
val finishedCount by remember(showConvertedOriginals) { dao.observeStatusCount("FINISHED", showConvertedOriginals) }.collectAsState(0)
var tab by remember { mutableStateOf(LibraryTab.ALL) }; var dbQry by remember { mutableStateOf("") }
var selB by remember { mutableStateOf<BookEntity?>(null) }; var edtB by remember { mutableStateOf<BookEntity?>(null) }
var deleteFileBook by remember { mutableStateOf<BookEntity?>(null) }
var quotesBook by remember { mutableStateOf<BookEntity?>(null) }
var bookmarksBook by remember { mutableStateOf<BookEntity?>(null) }
// Browsing the library as a collection: "series", "tags" or "publishers".
var browseMode by remember { mutableStateOf<String?>(null) }
var browseSelection by remember { mutableStateOf<String?>(null) }
var browseEntries by remember { mutableStateOf<List<NameCount>>(emptyList()) }
var browseBooks by remember { mutableStateOf<List<BookEntity>>(emptyList()) }
var showStats by remember { mutableStateOf(false) }
var showTextSearch by remember { mutableStateOf(false) }
var indexedBookCount by remember { mutableStateOf(0) }
var showSet by remember { mutableStateOf(false) }; var showVisibility by remember { mutableStateOf(false) }; var showFolders by remember { mutableStateOf(false) }; var showRemoved by remember { mutableStateOf(false) }; var showJournal by remember { mutableStateOf(false) }; var journalBookId by remember { mutableStateOf<Long?>(null) }; var journalPickMode by remember { mutableStateOf(false) }; var showGuide by rememberSaveable { mutableStateOf(false) }; var guideTopic by remember { mutableStateOf<String?>(null) }; var guideOpenedFromSettings by rememberSaveable { mutableStateOf(false) }; var selMode by remember { mutableStateOf(false) }; var selIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
var showTutorial by rememberSaveable { mutableStateOf(!ThemePrefs.hasSeenTutorial(ctx)) }
var emptyStarterDismissed by remember { mutableStateOf(ThemePrefs.isEmptyStarterDismissed(ctx)) }
var tipSeen by remember { mutableStateOf(ThemePrefs.hasSeenLibraryTip(ctx)) }
var showCreateBook by remember { mutableStateOf(false) }
var showArticleToEpub by remember { mutableStateOf(false) }
var articleInitialUrl by remember { mutableStateOf("") }
var articleMode by remember { mutableStateOf(ArticleInputMode.AUTO) }
var articleToEpubEnabled by remember { mutableStateOf(ThemePrefs.isArticleToEpubEnabled(ctx)) }
var localsendEnabled by remember { mutableStateOf(ThemePrefs.isLocalSendEnabled(ctx)) }
var journalEnabled by remember { mutableStateOf(ThemePrefs.isReadingJournalEnabled(ctx)) }
var showLocalSendReceive by remember { mutableStateOf(false) }
var localSendBook by remember { mutableStateOf<BookEntity?>(null) }
LaunchedEffect(MainActivity.pendingArticleUrl) {
    val pending = MainActivity.pendingArticleUrl
    if (pending != null) {
        MainActivity.pendingArticleUrl = null
        if (ThemePrefs.isArticleToEpubEnabled(ctx)) {
            articleInitialUrl = pending
            articleMode = ArticleInputMode.AUTO
            showArticleToEpub = true
        }
    }
}
var showBulkActions by remember { mutableStateOf(false) }
var showScanLog by remember { mutableStateOf(false) }
var showBulkMove by remember { mutableStateOf(false) }
var showBulkShelves by remember { mutableStateOf(false) }
var bulkFavoriteAction by remember { mutableStateOf<Boolean?>(null) }
var selectedFavoriteCount by remember { mutableStateOf<Int?>(null) }
var selectedJournalCount by remember { mutableStateOf<Int?>(null) }
var selectedConvertibleCount by remember { mutableStateOf<Int?>(null) }
var selectedEpubCount by remember { mutableStateOf<Int?>(null) }
var showMergeDialog by remember { mutableStateOf(false) }
var mergeCandidates by remember { mutableStateOf<List<BookEntity>>(emptyList()) }
var mergeTitle by remember { mutableStateOf("") }
var mergeAuthor by remember { mutableStateOf("") }
var mergeWorking by remember { mutableStateOf(false) }
var mergeError by remember { mutableStateOf<String?>(null) }
var showBulkMetadata by remember { mutableStateOf(false) }
var showBulkEmbed by remember { mutableStateOf(false) }
var bulkEmbedWorking by remember { mutableStateOf(false) }
var showAllBookmarks by remember { mutableStateOf(false) }
var smartShelves by remember { mutableStateOf(SmartShelves.load(ctx)) }
var activeSmartId by remember { mutableStateOf<String?>(null) }
var showSmartDialog by remember { mutableStateOf(false) }
var smartEditing by remember { mutableStateOf<SmartShelf?>(null) }
var smartToDelete by remember { mutableStateOf<SmartShelf?>(null) }
var smartExpanded by rememberSaveable { mutableStateOf(true) }
var bookmarksExpanded by rememberSaveable { mutableStateOf(true) }
var showBulkShareConfirm by remember { mutableStateOf(false) }
var bulkRemoveConfirm by remember { mutableStateOf(false) }
var removingSelected by remember { mutableStateOf(false) }
var preparingBulkShare by remember { mutableStateOf(false) }
var preparingShare by remember { mutableStateOf(false) }
var showShelfShareConfirm by remember { mutableStateOf(false) }
var preparingShelfShare by remember { mutableStateOf(false) }
var shelfShareLoading by remember { mutableStateOf(false) }
var shelfShareIds by remember { mutableStateOf<List<Long>>(emptyList()) }
var shelfShareName by remember { mutableStateOf("") }
var sortMode by remember { mutableStateOf(ThemePrefs.getSort(ctx)) }
var sortReversed by remember { mutableStateOf(ThemePrefs.isSortReversed(ctx)) }
var showSortMenu by remember { mutableStateOf(false) }
var statusExpanded by rememberSaveable { mutableStateOf(false) }
var formatsExpanded by rememberSaveable { mutableStateOf(true) }
var customExpanded by rememberSaveable { mutableStateOf(true) }
var browseExpanded by rememberSaveable { mutableStateOf(false) }
var addExpanded by rememberSaveable { mutableStateOf(true) }
var newExpanded by rememberSaveable { mutableStateOf(true) }
var listMode by remember { mutableStateOf(ThemePrefs.getLibraryView(ctx) == "list") }
var bulkSaving by remember { mutableStateOf(false) }
var selectingAll by remember { mutableStateOf(false) }
var selectAllJob by remember { mutableStateOf<Job?>(null) }
var selectAllGeneration by remember { mutableIntStateOf(0) }
var selectAllPrevious by remember { mutableStateOf<Set<Long>?>(null) }
fun cancelSelectAll() {
    selectAllGeneration++
    selectAllJob?.cancel()
    selectAllJob = null
    selectingAll = false
    selectAllPrevious = null
}
val customShelves by dao.observeCustomShelves().collectAsState(initial = emptyList())
val customShelvesWithCounts by remember(showConvertedOriginals) { dao.observeCustomShelvesWithCounts(showConvertedOriginals) }.collectAsState(initial = emptyList())
val allBookmarks by dao.observeAllBookmarks().collectAsState(initial = emptyList())
val activeSmart = smartShelves.firstOrNull { it.id == activeSmartId }
var selectedCustomId by remember { mutableStateOf<Long?>(null) }
var showCleanDuplicates by remember { mutableStateOf(false) }
var cleaningDuplicates by remember { mutableStateOf(false) }
var convertedOutput by remember { mutableStateOf(ThemePrefs.getConvertedOutputUri(ctx)) }
var showBackupOptions by remember { mutableStateOf(false) }
var backupIncludeBooks by remember { mutableStateOf(false) }
var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
var pendingRestoreInfo by remember { mutableStateOf<BackupInfo?>(null) }
var backupBusy by remember { mutableStateOf<String?>(null) }
var showCreateShelf by remember { mutableStateOf(false) }
var shelfToDelete by remember { mutableStateOf<CustomShelf?>(null) }
var membershipBook by remember { mutableStateOf<BookEntity?>(null) }
var customSaving by remember { mutableStateOf(false) }
var shelfSaving by remember { mutableStateOf(false) }
fun updateShelf(bookId: Long, favorite: Boolean? = null, status: String? = null) {
if (shelfSaving) return
if ((favorite == null) == (status == null)) return
if (status != null && status !in setOf("NEW", "TBR", "READING", "FINISHED")) return
shelfSaving = true
scp.launch {
try {
val count = withContext(Dispatchers.IO) {
if (favorite != null) dao.setFavorite(bookId, favorite)
else dao.setReadingStatus(bookId, status!!)
}
check(count == 1) { "Book is no longer in the library." }
} catch (e: CancellationException) {
throw e
} catch (e: Exception) {
Toast.makeText(ctx, "Could not update shelf: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
} finally { shelfSaving = false }
}
}
fun pickJournalBook(book: BookEntity) {
    if (!journalEnabled) return
    selB = null
    journalBookId = book.id
    journalPickMode = false
    scp.launch {
        runCatching { withContext(Dispatchers.IO) { dao.setInJournal(book.id, true) } }
        showJournal = true
    }
}
fun setJournalForSelection(add: Boolean) {
if (bulkSaving) return
val ids = selIds.toList()
if (ids.isEmpty()) return
showBulkActions = false
bulkSaving = true
scp.launch {
try {
withContext(Dispatchers.IO) { dao.setInJournalForIds(ids, add) }
Toast.makeText(ctx, if (add) "Added to reading journal." else "Removed from reading journal.", Toast.LENGTH_SHORT).show()
selIds = emptySet(); selMode = false
} catch (e: CancellationException) {
throw e
} catch (e: Exception) {
Toast.makeText(ctx, "Could not update reading journal: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
} finally { bulkSaving = false }
}
}
var translatingBook by remember { mutableStateOf<BookEntity?>(null) }
var translationJob by remember { mutableStateOf<Job?>(null) }
var translationProgress by remember { mutableStateOf<String?>(null) }
var translationError by remember { mutableStateOf<String?>(null) }
var translatingSource by remember { mutableStateOf("") }
var translatingTarget by remember { mutableStateOf("") }
var converting by remember { mutableStateOf(false) }
var bulkConversionFailures by remember { mutableStateOf<List<ConversionFailure>>(emptyList()) }
var preparingKindle by remember { mutableStateOf(false) }
val folders = LibraryScanner.getSavedFolders(ctx)
LaunchedEffect(Unit) { LibraryScanner.restore(ctx) }
LaunchedEffect(Unit) {
    // Optimising the search index here contended with the library's first queries;
    // scans optimise it after they finish instead.
    val dbStart = SystemClock.uptimeMillis()
    withContext(Dispatchers.IO) { runCatching { dao.getByIdOnce(-1L) } }
    LibraryScanner.logEvent(ctx, "Database answered in ${SystemClock.uptimeMillis() - dbStart} ms")
    if (ThemePrefs.isAutoScanOnOpen(ctx)) {
        val folders = LibraryScanner.getSavedFolders(ctx)
        val now = System.currentTimeMillis()
        if (folders.isNotEmpty() && now - ThemePrefs.lastAutoScan(ctx) > 24L * 60L * 60L * 1000L) {
            // Let the library draw before a background scan competes for IO.
            delay(1200)
            ThemePrefs.saveLastAutoScan(ctx, now)
            LibraryScanner.scanFolders(ctx, folders.map(Uri::parse))
        }
    }
}
LaunchedEffect(Unit) {
    // Once a day, and never on the critical path of the first screens.
    if (!ThemePrefs.isUpdateCheckEnabled(ctx)) return@LaunchedEffect
    val now = System.currentTimeMillis()
    if (now - ThemePrefs.lastUpdateCheck(ctx) < 24L * 60L * 60L * 1000L) return@LaunchedEffect
    delay(2500)
    UpdateChecker.check(ctx, includeExperimental = ThemePrefs.isExperimentalUpdatesEnabled(ctx))
    ThemePrefs.saveLastUpdateCheck(ctx, System.currentTimeMillis())
}
LaunchedEffect(Unit) {
    if (MainActivity.didAutoOpen || MainActivity.didAutoOpenLastBook) return@LaunchedEffect
    if (!ThemePrefs.isAutoOpenLastBook(ctx)) return@LaunchedEffect
    MainActivity.didAutoOpenLastBook = true
    delay(350)
    val last = withContext(Dispatchers.IO) { dao.getLastOpenedOnce(showConvertedOriginals) }
    if (last != null && last.format in setOf("EPUB", "CBZ", "CBR", "PDF")) openInReader(ctx, last)
}
fun sendToKindle(book: BookEntity) {
if (preparingKindle) return
val email = ThemePrefs.getKindleEmail(ctx)
if (email.isBlank()) {
Toast.makeText(ctx, "Add your Kindle email in Settings first.", Toast.LENGTH_LONG).show()
return
}
preparingKindle = true
scp.launch {
try {
val intent = withContext(Dispatchers.IO) {
FileOpener.prepareKindleEmailIntent(ctx, listOf(book), email)
}
ctx.startActivity(intent)
} catch (e: CancellationException) {
throw e
} catch (e: Exception) {
Toast.makeText(ctx, "Could not prepare email: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
} finally {
preparingKindle = false
}
}
}

fun convertBooks(books: List<BookEntity>, showConverted: Boolean) {
if (converting || books.isEmpty()) return
// A conversion can hide an original; never leave an invisible book selected.
cancelSelectAll(); selIds = emptySet(); selMode = false
showBulkActions = false; showBulkMove = false; showBulkShelves = false
bulkFavoriteAction = null; showBulkShareConfirm = false; bulkRemoveConfirm = false
converting = true
if (showConverted) selB = null
Toast.makeText(ctx, if (showConverted) "Converting ${books.first().fileName}..." else "Converting ${books.size} book${if (books.size == 1) "" else "s"}...", Toast.LENGTH_SHORT).show()
scp.launch {
var convertedCount = 0
val failures = mutableListOf<ConversionFailure>()
try {
for (book in books) {
    try {
        val (converted, savedToCustom) = withContext(Dispatchers.IO) {
            val folder = ThemePrefs.getConvertedOutputUri(ctx)?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
            val out = MobiConverter.convertToEpubOutput(ctx, Uri.parse(book.uriString), book.fileName, folder)
            val meta = EpubParser.parseEpub(ctx, out.uri, out.fileName)
            // A unique cover key cannot overwrite a cover belonging to an existing output.
            val cover = LibraryScanner.saveWebpThumbnail(ctx, out.uri.toString() + "|conversion|" + java.util.UUID.randomUUID(), meta.coverBitmap)
            val entry = BookEntity(uriString = out.uri.toString(), fileName = out.fileName, format = "EPUB", fileSize = out.size, lastModified = out.lastModified, title = meta.title, author = meta.author, publishingDate = meta.publishingDate, publisher = meta.publisher, language = meta.language, coverPath = cover, lastLocatorJson = null, progressPercent = 0.0, lastOpenedAt = 0L, metadataExtracted = true, series = meta.series, seriesIndex = meta.seriesIndex, tags = meta.tags)
            val converted = try {
                // The DAO resolves the exact URIs and commits indexing, shelf state and link together.
                dao.indexConvertedOutput(book.id, book.uriString, entry)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                throw IllegalStateException("EPUB was created, but could not be indexed and linked; original visibility was not changed.", e)
            }
            converted to out.savedToCustomFolder
        }
        convertedCount++
        if (showConverted) {
            selB = converted
            val location = if (savedToCustom) "chosen folder" else "app storage"
            Toast.makeText(ctx, "Converted to EPUB and saved in $location. Original kept.", Toast.LENGTH_LONG).show()
        }
    } catch (e: CancellationException) { throw e
    } catch (e: Exception) {
        val reason = e.localizedMessage ?: "unknown error"
        if (showConverted) { selB = book; Toast.makeText(ctx, "Conversion failed: $reason", Toast.LENGTH_LONG).show() }
        else failures.add(ConversionFailure(book, reason))
    } catch (e: LinkageError) {
        if (showConverted) { selB = book; Toast.makeText(ctx, "Conversion engine could not be loaded.", Toast.LENGTH_LONG).show() }
        else failures.add(ConversionFailure(book, "Conversion engine could not be loaded."))
    }
}
if (!showConverted) {
    bulkConversionFailures = failures.toList()
    Toast.makeText(ctx, "Converted $convertedCount book${if (convertedCount == 1) "" else "s"}. Original files kept.", Toast.LENGTH_LONG).show()
}
} finally { converting = false }
}
}
fun convertBook(book: BookEntity) = convertBooks(listOf(book), true)

suspend fun idsOnShelf(tab: LibraryTab, custom: Long?, f: String?, smart: SmartShelf? = null, rawSearch: String = ""): List<Long> {
    return when {
        smart != null -> {
            val q = listOfNotNull(smart.query?.takeIf { it.isNotBlank() }, rawSearch.takeIf { it.isNotBlank() }).joinToString(" ")
            dao.getSmartIds(smart.status, smart.format, smart.series, smart.tag, q, showConvertedOriginals)
        }
        custom != null -> if (f == null) dao.getCustomShelfBookIds(custom, showConvertedOriginals) else dao.searchCustomShelfIds(custom, f, showConvertedOriginals)
        tab == LibraryTab.ALL -> if (f == null) dao.getAllIds(showConvertedOriginals) else dao.searchAllIds(f, showConvertedOriginals)
        tab == LibraryTab.RECENT -> if (f == null) dao.getRecentlyAddedIds(showConvertedOriginals) else dao.searchRecentlyAddedIds(f, showConvertedOriginals)
        tab == LibraryTab.FAV -> if (f == null) dao.getFavoriteIds(showConvertedOriginals) else dao.searchFavoriteIds(f, showConvertedOriginals)
        tab in listOf(LibraryTab.READING, LibraryTab.TBR, LibraryTab.DONE) -> {
            val status = when (tab) { LibraryTab.READING -> "READING"; LibraryTab.TBR -> "TBR"; else -> "FINISHED" }
            if (f == null) dao.getStatusIds(status, showConvertedOriginals) else dao.searchStatusIds(status, f, showConvertedOriginals)
        }
        tab == LibraryTab.EPUB -> {
            val formats = listOf("EPUB")
            if (f == null) dao.getFormatIds(formats, showConvertedOriginals) else dao.searchFormatIds(f, formats, showConvertedOriginals)
        }
        tab == LibraryTab.COMICS -> {
            val formats = listOf("CBZ", "CBR")
            if (f == null) dao.getFormatIds(formats, showConvertedOriginals) else dao.searchFormatIds(f, formats, showConvertedOriginals)
        }
        tab == LibraryTab.PDFS -> {
            val formats = listOf("PDF")
            if (f == null) dao.getFormatIds(formats, showConvertedOriginals) else dao.searchFormatIds(f, formats, showConvertedOriginals)
        }
        tab == LibraryTab.LOCALSEND -> if (f == null) dao.getReceivedViaLocalSendIds(showConvertedOriginals) else dao.searchReceivedViaLocalSendIds(f, showConvertedOriginals)
        tab.sourceFormat != null -> {
            val source = tab.sourceFormat ?: ""
            if (f == null) dao.getSourceFormatIds(source, showConvertedOriginals) else dao.searchSourceFormatIds(f, source, showConvertedOriginals)
        }
        tab == LibraryTab.UNFILED -> if (f == null) dao.getUnshelvedIds(showConvertedOriginals) else dao.searchUnshelvedIds(f, showConvertedOriginals)
        else -> if (f == null) dao.getToConvertIds(showConvertedOriginals) else dao.searchToConvertIds(f, showConvertedOriginals)
    }
}

suspend fun initialCountsOnShelf(tab: LibraryTab, custom: Long?, byAuthor: Boolean): List<InitialCount> {
    return when {
        custom != null -> dao.initialCountsCustomShelf(custom, byAuthor, showConvertedOriginals)
        tab == LibraryTab.ALL -> dao.initialCountsAll(byAuthor, showConvertedOriginals)
        tab == LibraryTab.FAV -> dao.initialCountsFavorite(byAuthor, showConvertedOriginals)
        tab in listOf(LibraryTab.READING, LibraryTab.TBR, LibraryTab.DONE) -> {
            val status = when (tab) { LibraryTab.READING -> "READING"; LibraryTab.TBR -> "TBR"; else -> "FINISHED" }
            dao.initialCountsStatus(status, byAuthor, showConvertedOriginals)
        }
        tab == LibraryTab.EPUB -> dao.initialCountsFormat(listOf("EPUB"), byAuthor, showConvertedOriginals)
        tab == LibraryTab.COMICS -> dao.initialCountsFormat(listOf("CBZ", "CBR"), byAuthor, showConvertedOriginals)
        tab == LibraryTab.PDFS -> dao.initialCountsFormat(listOf("PDF"), byAuthor, showConvertedOriginals)
        tab == LibraryTab.LOCALSEND -> dao.initialCountsReceivedViaLocalSend(byAuthor, showConvertedOriginals)
        tab.sourceFormat != null -> dao.initialCountsSourceFormat(tab.sourceFormat ?: "", byAuthor, showConvertedOriginals)
        tab == LibraryTab.UNFILED -> dao.initialCountsUnshelved(byAuthor, showConvertedOriginals)
        tab == LibraryTab.RECENT -> emptyList()
        else -> dao.initialCountsToConvert(byAuthor, showConvertedOriginals)
    }
}

fun selectAllOnShelf() {
    cancelSelectAll()
    val previous = selIds
    val generation = selectAllGeneration
    val selectedTab = tab
    val custom = selectedCustomId
    val search = toFtsQuery(dbQry)
    val smart = activeSmart
    val rawSearch = dbQry
    selectingAll = true
    selectAllJob = scp.launch {
        try {
            val ids = withContext(Dispatchers.IO) { idsOnShelf(selectedTab, custom, search, smart, rawSearch) }
            if (generation == selectAllGeneration && selMode) {
                selIds = ids.toSet()
                selectAllPrevious = previous
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (generation == selectAllGeneration) Toast.makeText(ctx, "Could not select books on this shelf.", Toast.LENGTH_LONG).show()
        } finally {
            if (generation == selectAllGeneration) { selectingAll = false; selectAllJob = null }
        }
    }
}

var savingMetadata by remember { mutableStateOf(false) }
fun runSave(b: BookEntity, r: EpubEditRequest) {
if (savingMetadata) return
savingMetadata = true
scp.launch {
try {
val updated = withContext(Dispatchers.IO) {
val changeCover = r.removeCover || r.newCoverBitmap != null
val cover = r.newCoverBitmap?.let {
    LibraryScanner.saveWebpThumbnail(ctx, b.uriString + "|edit|" + java.util.UUID.randomUUID(), it)
        ?: error("Could not save the cover.")
}
val exportCover = r.newCoverBitmap?.let {
    LibraryScanner.saveExportCover(ctx, it) ?: error("Could not save the cover.")
}
val previousExportCover = b.exportCoverPath
val count = dao.saveEditedMetadata(b.id, r.title, r.author, r.publishingDate, r.publisher, r.language, changeCover, cover, exportCover, r.series, r.seriesIndex, r.tags)
check(count == 1) { "Book is no longer in the library." }
if (changeCover && previousExportCover != null && previousExportCover != exportCover) {
    runCatching { java.io.File(previousExportCover).delete() }
}
dao.getByUri(b.uriString)
}
// The corrections belong in the book as well as on the shelf, so the file
// itself is updated instead of waiting for an export. Placeholders are
// refused inside this writer: the book keeps its own values for anything
// the shelf does not really know.
val inFile = if (b.format == "EPUB") {
    withContext(Dispatchers.IO) {
        runCatching { EpubMetadataEditor.writeMetadataToEpub(ctx, Uri.parse(b.uriString), r) }.getOrNull()
    }
} else null
edtB = null
selB = updated
val message = when {
    inFile is EpubWriteResult.WrittenToFile -> "Saved in the app and inside the book."
    inFile is EpubWriteResult.ReadOnlyFallback -> "Saved in the app. The book file is read-only, so it was not changed."
    else -> "Saved in the app. Original file unchanged."
}
Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
} catch (e: CancellationException) {
throw e
} catch (e: Exception) {
Toast.makeText(ctx, "Could not save: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
} finally {
savingMetadata = false
}
}
}

// Save values rather than closures so the permission result can survive recreation.
var pendingScanAction by rememberSaveable { mutableStateOf<String?>(null) }
var pendingScanFolder by rememberSaveable { mutableStateOf<String?>(null) }
fun runScanAction(action: String, folder: String?) {
    when (action) {
        "folder" -> if (folder != null) LibraryScanner.scanFolders(ctx, listOf(Uri.parse(folder)))
        "rescan" -> LibraryScanner.scanFolders(ctx, LibraryScanner.getSavedFolders(ctx).map { Uri.parse(it) })
        "resume" -> LibraryScanner.resumeScan(ctx)
    }
}
val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (!granted) {
        Toast.makeText(
            ctx,
            "Allow notifications for MyEbookApp, or Android may stop the scan in the background.",
            Toast.LENGTH_LONG
        ).show()
    }
    val action = pendingScanAction
    val folder = pendingScanFolder
    pendingScanAction = null
    pendingScanFolder = null
    if (action != null) runScanAction(action, folder)
}
fun requestScan(action: String, folder: String? = null) {
    if (android.os.Build.VERSION.SDK_INT >= 33 &&
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) {
        pendingScanAction = action
        pendingScanFolder = folder
        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    } else runScanAction(action, folder)
}
val folderP = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
    if (u != null) {
        try {
            ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            LibraryScanner.addFolder(ctx, u)
            requestScan("folder", u.toString())
        } catch (e: Exception) {
            Toast.makeText(ctx, "Could not save folder permission: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
        }
    }
}
val convertedFolderP = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
    if (u != null) {
        try {
            ctx.contentResolver.takePersistableUriPermission(
                u,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            ThemePrefs.saveConvertedOutputUri(ctx, u.toString())
            convertedOutput = u.toString()
            Toast.makeText(ctx, "Converted EPUBs will be saved in the chosen folder.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(ctx, "Could not save that folder: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
        }
    }
}
val backupCreateP = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u ->
    if (u == null) return@rememberLauncherForActivityResult
    val includeBooks = backupIncludeBooks
    backupBusy = "Backing up library…"
    // Export runs on the IO dispatcher; progress text has to land on the main thread.
    val mainHandler = Handler(Looper.getMainLooper())
    scp.launch {
        try {
            val summary = withContext(Dispatchers.IO) {
                BackupRestore.export(ctx, AppDatabase.getInstance(ctx), u, includeBooks) { text ->
                    mainHandler.post { backupBusy = text }
                }
            }
            Toast.makeText(
                ctx,
                "Backup saved: ${summary.books} books, ${summary.shelves} shelves" +
                    (if (summary.bookFiles > 0) ", ${summary.bookFiles} book files" else "") + ".",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Toast.makeText(ctx, "Backup failed: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
        } finally {
            backupBusy = null
        }
    }
}
val restorePickP = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
    if (u == null) return@rememberLauncherForActivityResult
    backupBusy = "Reading backup…"
    scp.launch {
        try {
            val info = withContext(Dispatchers.IO) { BackupRestore.inspect(ctx, u) }
            pendingRestoreUri = u
            pendingRestoreInfo = info
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Toast.makeText(ctx, "That file is not a valid backup: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
        } finally {
            backupBusy = null
        }
    }
}
var importingFiles by remember { mutableStateOf(false) }
val fileP = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
    if (uris.isNullOrEmpty() || importingFiles) return@rememberLauncherForActivityResult
    importingFiles = true
    scp.launch {
        val added = mutableListOf<BookEntity>()
        val shelves = LinkedHashSet<String>()
        var failed = 0
        try {
            for (uri in uris) {
                try {
                    val batch = withContext(Dispatchers.IO) { ExternalImport.importBatch(ctx, uri) }
                    added += batch.books
                    batch.shelfName?.let { shelves += it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                }
            }
            when {
                added.isEmpty() -> Toast.makeText(ctx, "No files could be added.", Toast.LENGTH_LONG).show()
                else -> {
                    val shelfText = if (shelves.size == 1) " to shelf \"${shelves.first()}\"" else ""
                    Toast.makeText(
                        ctx,
                        "Added ${added.size} ${if (added.size == 1) "book" else "books"} to your library$shelfText${if (failed > 0) "; $failed failed" else ""}.",
                        Toast.LENGTH_LONG
                    ).show()
                    if (added.size == 1 && shelves.isEmpty()) {
                        val book = added.first()
                        if (book.format in setOf("EPUB", "CBZ", "CBR", "PDF")) openInReader(ctx, book) else selB = book
                    }
                }
            }
        } finally {
            importingFiles = false
        }
    }
}
if (showFolders) {
    FolderManagementScreen(onClose = { showFolders = false; scp.launch { drw.open() } })
    return
}
if (showJournal && journalEnabled) {
    ReadingJournalScreen(
        dao = dao,
        initialBookId = journalBookId,
        onClose = { showJournal = false; journalBookId = null; scp.launch { drw.open() } },
        onOpenBook = { book -> openInReader(ctx, book) },
        onOpenQuote = { book, quote -> openInReader(ctx, book, quote) },
        onAddBooks = {
            showJournal = false
            journalBookId = null
            cancelSelectAll()
            selIds = emptySet()
            selMode = false
            tab = LibraryTab.ALL
            selectedCustomId = null
            activeSmartId = null
            browseMode = null
            browseSelection = null
            dbQry = ""
            journalPickMode = true
        }
    )
    return
}
if (showRemoved) {
    RemovedBooksScreen(onClose = { showRemoved = false })
    return
}
if (showGuide) {
    UserGuideScreen(
        initialTopic = guideTopic,
        openedFromSettings = guideOpenedFromSettings,
        onClose = {
            showGuide = false
            guideTopic = null
            if (guideOpenedFromSettings) {
                guideOpenedFromSettings = false
                showSet = true
            }
        }
    )
    return
}
BackHandler(drw.isOpen || journalPickMode || selMode || selectedCustomId != null || activeSmartId != null || tab != LibraryTab.ALL) {
    if (!bulkSaving) when {
        journalPickMode -> { journalPickMode = false; showJournal = true }
        drw.isOpen -> scp.launch { drw.close() }
        selMode -> { cancelSelectAll(); selIds = emptySet(); selMode = false }
        activeSmartId != null -> { cancelSelectAll(); activeSmartId = null; selectedCustomId = null; tab = LibraryTab.ALL; selIds = emptySet(); selMode = false }
        else -> { cancelSelectAll(); selectedCustomId = null; tab = LibraryTab.ALL; selIds = emptySet(); selMode = false }
    }
}

val customId = selectedCustomId
val paged = remember(activeSmart, dbQry, tab, customId, showConvertedOriginals, sortMode, sortReversed, scp) {
val config = PagingConfig(pageSize = 60, prefetchDistance = 180, enablePlaceholders = true, maxSize = 600, jumpThreshold = 60)
val pager = if (activeSmart != null) {
    val smartQuery = listOfNotNull(activeSmart.query?.takeIf { it.isNotBlank() }, dbQry.takeIf { it.isNotBlank() }).joinToString(" ")
    Pager(config) { dao.smartPaged(activeSmart.status, activeSmart.format, activeSmart.series, activeSmart.tag, smartQuery, showConvertedOriginals, sortMode, sortReversed) }
} else Pager(config) {
val f = toFtsQuery(dbQry)
if (customId != null) {
if (f == null) dao.customShelfPaged(customId, showConvertedOriginals, sortMode, sortReversed) else dao.searchCustomShelfPaged(customId, f, showConvertedOriginals, sortMode, sortReversed)
} else when (tab) {
LibraryTab.ALL -> if (f == null) dao.allPaged(showConvertedOriginals, sortMode, sortReversed) else dao.searchAllPaged(f, showConvertedOriginals, sortMode, sortReversed)
LibraryTab.RECENT -> if (f == null) dao.recentPaged(showConvertedOriginals, sortReversed) else dao.searchRecentPaged(f, showConvertedOriginals, sortReversed)
LibraryTab.FAV -> if (f == null) dao.favoritePaged(showConvertedOriginals, sortMode, sortReversed) else dao.searchFavoritePaged(f, showConvertedOriginals, sortMode, sortReversed)
LibraryTab.READING -> if (f == null) dao.statusPaged("READING", showConvertedOriginals, sortMode, sortReversed) else dao.searchStatusPaged("READING", f, showConvertedOriginals, sortMode, sortReversed)
LibraryTab.TBR -> if (f == null) dao.statusPaged("TBR", showConvertedOriginals, sortMode, sortReversed) else dao.searchStatusPaged("TBR", f, showConvertedOriginals, sortMode, sortReversed)
LibraryTab.DONE -> if (f == null) dao.statusPaged("FINISHED", showConvertedOriginals, sortMode, sortReversed) else dao.searchStatusPaged("FINISHED", f, showConvertedOriginals, sortMode, sortReversed)
LibraryTab.CONV -> if (f == null) dao.toConvertPaged(showConvertedOriginals, sortMode, sortReversed) else dao.searchToConvertPaged(f, showConvertedOriginals, sortMode, sortReversed)
LibraryTab.EPUB -> { val formats = listOf("EPUB"); if (f == null) dao.formatPaged(formats, showConvertedOriginals, sortMode, sortReversed) else dao.searchFormatPaged(f, formats, showConvertedOriginals) }
LibraryTab.COMICS -> { val formats = listOf("CBZ", "CBR"); if (f == null) dao.formatPaged(formats, showConvertedOriginals, sortMode, sortReversed) else dao.searchFormatPaged(f, formats, showConvertedOriginals, sortMode, sortReversed) }
LibraryTab.PDFS -> { val formats = listOf("PDF"); if (f == null) dao.formatPaged(formats, showConvertedOriginals, sortMode, sortReversed) else dao.searchFormatPaged(f, formats, showConvertedOriginals, sortMode, sortReversed) }
LibraryTab.LOCALSEND -> if (f == null) dao.receivedViaLocalSendPaged(showConvertedOriginals, sortMode, sortReversed) else dao.searchReceivedViaLocalSendPaged(f, showConvertedOriginals, sortMode, sortReversed)
LibraryTab.UNFILED -> if (f == null) dao.unshelvedPaged(showConvertedOriginals, sortMode, sortReversed) else dao.searchUnshelvedPaged(f, showConvertedOriginals, sortMode, sortReversed)
else -> {
    val source = tab.sourceFormat ?: ""
    if (f == null) dao.sourceFormatPaged(source, showConvertedOriginals, sortMode, sortReversed)
    else dao.searchSourceFormatPaged(f, source, showConvertedOriginals, sortMode, sortReversed)
}
}
}
pager.flow.cachedIn(scp)
}.collectAsLazyPagingItems()

// Startup timing, recorded in Settings → Activity log.
var startupLogged by remember { mutableStateOf(false) }
LaunchedEffect(paged.loadState.refresh, paged.itemCount) {
    if (!startupLogged && paged.itemCount > 0 && paged.loadState.refresh is LoadState.NotLoading) {
        startupLogged = true
        val elapsed = SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()
        LibraryScanner.logEvent(ctx, "Library ready ${elapsed} ms after app start")
    }
}

fun tabCount(t: LibraryTab): Int = when (t) {
    LibraryTab.ALL -> total; LibraryTab.RECENT -> recentCount
    LibraryTab.FAV -> favoriteCount; LibraryTab.READING -> readingCount
    LibraryTab.TBR -> toReadCount; LibraryTab.DONE -> finishedCount
    LibraryTab.CONV -> toConv; LibraryTab.EPUB -> epubCount; LibraryTab.COMICS -> comicsCount
    LibraryTab.PDFS -> pdfCount; LibraryTab.LOCALSEND -> receivedViaLocalSendCount
    LibraryTab.UNFILED -> unshelvedCount
    else -> sourceFormatCounts.firstOrNull { it.sourceFormat == t.sourceFormat }?.bookCount ?: 0
}
fun selectTab(t: LibraryTab) {
    cancelSelectAll(); selectedCustomId = null; activeSmartId = null; tab = t
    selIds = emptySet(); selMode = false
    scp.launch { drw.close() }
}

// Sharing a shelf lives behind a long press on the shelf itself in the drawer,
// keeping the library top bar uncluttered. When the shelf being shared is the
// one currently open, its active search is honoured just as before.
fun shareShelfFromDrawer(targetTab: LibraryTab, targetCustom: Long? = null, targetSmart: SmartShelf? = null, name: String) {
    if (shelfShareLoading || preparingShelfShare) return
    val rawSearch = when {
        targetSmart != null -> if (targetSmart.id == activeSmartId && selectedCustomId == null) dbQry else ""
        targetCustom != null -> if (targetCustom == selectedCustomId && activeSmartId == null) dbQry else ""
        else -> if (selectedCustomId == null && activeSmartId == null && tab == targetTab) dbQry else ""
    }
    val search = toFtsQuery(rawSearch)
    shelfShareName = name
    shelfShareIds = emptyList()
    shelfShareLoading = true
    scp.launch {
        try {
            val ids = withContext(Dispatchers.IO) { idsOnShelf(targetTab, targetCustom, search, targetSmart, rawSearch) }
            if (ids.isEmpty()) {
                Toast.makeText(ctx, "This shelf has no books to share.", Toast.LENGTH_SHORT).show()
            } else {
                shelfShareIds = ids
                showShelfShareConfirm = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Toast.makeText(ctx, "Could not read this shelf: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
        } finally {
            shelfShareLoading = false
        }
    }
}

val listState = rememberLazyListState()
val gridState = rememberLazyGridState()
var alphabetIndex by remember { mutableStateOf<AlphabetIndex?>(null) }
var indexRevision by remember { mutableIntStateOf(0) }
var pendingJump by remember { mutableStateOf<Int?>(null) }
val railContext = activeSmartId == null && !selMode && dbQry.isBlank() && sortMode in setOf("title", "author") && (selectedCustomId != null || tab != LibraryTab.RECENT)
val showRail = railContext && (alphabetIndex?.total ?: 0) >= 100 && paged.itemCount > 0 && paged.loadState.refresh !is LoadState.Error
// Keep the rail's margin while selecting so the grid does not re-lay-out on
// every selection toggle, which made hiding and showing the rail feel slow.
val railSpace = showRail || (activeSmartId == null && selMode && (alphabetIndex?.total ?: 0) >= 100 && dbQry.isBlank() &&
    sortMode in setOf("title", "author") && (selectedCustomId != null || tab != LibraryTab.RECENT))

LaunchedEffect(paged, railContext) {
    if (!railContext) return@LaunchedEffect
    snapshotFlow { paged.itemCount to (paged.loadState.refresh is LoadState.NotLoading) }
        .collectLatest { (count, settled) ->
            if (count > 0 && settled) { delay(400); indexRevision++ }
        }
}
// Keep the last built index while the rail is hidden (selection, search) so
// showing it again is instant; it is refreshed here whenever it is visible.
LaunchedEffect(railContext, tab, selectedCustomId, sortMode, showConvertedOriginals, indexRevision) {
    if (!railContext) return@LaunchedEffect
    val counts = withContext(Dispatchers.IO) { initialCountsOnShelf(tab, selectedCustomId, sortMode == "author") }
    alphabetIndex = AlphabetIndex.build(counts)
}
LaunchedEffect(activeSmartId, tab, selectedCustomId, dbQry, sortMode, sortReversed, showConvertedOriginals) {
    pendingJump = null
    listState.requestScrollToItem(0)
    gridState.requestScrollToItem(0)
}
LaunchedEffect(listMode) {
    if (listMode) listState.requestScrollToItem(gridState.firstVisibleItemIndex)
    else gridState.requestScrollToItem(listState.firstVisibleItemIndex)
}
LaunchedEffect(pendingJump, paged.loadState.refresh, listMode) {
    val target = pendingJump ?: return@LaunchedEffect
    if (paged.loadState.refresh !is LoadState.Loading) {
        pendingJump = null
        if (listMode) listState.scrollToItem(target) else gridState.scrollToItem(target)
    }
}
fun jumpTo(letter: Char) {
    val idx = alphabetIndex ?: return
    val count = paged.itemCount
    if (count <= 0) return
    val target = idx.target(letter, sortReversed).coerceIn(0, count - 1)
    if (paged.loadState.refresh is LoadState.Loading) pendingJump = target
    else scp.launch {
        // scrollToItem, unlike requestScrollToItem, runs Paging's placeholder jump
        // so a far letter actually loads the books around it.
        if (listMode) listState.scrollToItem(target) else gridState.scrollToItem(target)
    }
}

ModalNavigationDrawer(drawerState=drw, gesturesEnabled=!selMode, drawerContent={
ModalDrawerSheet(Modifier.width(300.dp)) {
Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp)) {
Text("LivreCat", style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold); Text("$total books", style=MaterialTheme.typography.labelMedium)
Spacer(Modifier.height(12.dp)); LibrarySearchField(onCommit = { q -> cancelSelectAll(); dbQry = q })
if (dbQry.isNotBlank()) {
    TextButton(onClick = {
        scp.launch {
            indexedBookCount = TextIndex.indexedBooks(ctx)
            showTextSearch = true
        }
    }) {
        Text("Search inside books for \u201C$dbQry\u201D", maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
Spacer(Modifier.height(12.dp))
listOf(LibraryTab.ALL, LibraryTab.RECENT, LibraryTab.FAV).forEach { t ->
    DrawerTabItem(t, tabCount(t), selectedCustomId == null && activeSmartId == null && tab == t, onLongClick = { shareShelfFromDrawer(t, name = t.title) }) { selectTab(t) }
}
if (tabCount(LibraryTab.CREATED) > 0) {
    DrawerTabItem(LibraryTab.CREATED, tabCount(LibraryTab.CREATED), selectedCustomId == null && activeSmartId == null && tab == LibraryTab.CREATED, onLongClick = { shareShelfFromDrawer(LibraryTab.CREATED, name = LibraryTab.CREATED.title) }) { selectTab(LibraryTab.CREATED) }
}
if (tabCount(LibraryTab.LOCALSEND) > 0) {
    DrawerTabItem(LibraryTab.LOCALSEND, tabCount(LibraryTab.LOCALSEND), selectedCustomId == null && activeSmartId == null && tab == LibraryTab.LOCALSEND, onLongClick = { shareShelfFromDrawer(LibraryTab.LOCALSEND, name = LibraryTab.LOCALSEND.title) }) { selectTab(LibraryTab.LOCALSEND) }
}

if (journalEnabled) {
    Spacer(Modifier.height(8.dp)); HorizontalDivider()
    DrawerAction("Reading journal") { scp.launch { drw.close() }; journalBookId = null; journalPickMode = false; showJournal = true }
}

Spacer(Modifier.height(8.dp)); HorizontalDivider()
DrawerSectionHeader("Reading status", statusExpanded) { statusExpanded = !statusExpanded }
if (statusExpanded) listOf(LibraryTab.READING, LibraryTab.TBR, LibraryTab.DONE).forEach { t ->
    DrawerTabItem(t, tabCount(t), selectedCustomId == null && activeSmartId == null && tab == t, onLongClick = { shareShelfFromDrawer(t, name = t.title) }) { selectTab(t) }
}


Spacer(Modifier.height(8.dp)); HorizontalDivider()
DrawerSectionHeader("Formats", formatsExpanded) { formatsExpanded = !formatsExpanded }
if (formatsExpanded) {
    val sourceTabs = LibraryTab.entries.filter { it.sourceFormat != null && it != LibraryTab.CREATED && tabCount(it) > 0 }
    (listOf(LibraryTab.EPUB, LibraryTab.PDFS, LibraryTab.COMICS) + sourceTabs + listOf(LibraryTab.CONV)).forEach { t ->
        DrawerTabItem(t, tabCount(t), selectedCustomId == null && activeSmartId == null && tab == t, onLongClick = { shareShelfFromDrawer(t, name = t.title) }) { selectTab(t) }
    }
}

Spacer(Modifier.height(8.dp)); HorizontalDivider()
DrawerSectionHeader("Custom shelves", customExpanded) { customExpanded = !customExpanded }
if (customExpanded) {
    NavigationDrawerItem(label={Text("+ Create shelf")}, selected=false, onClick={showCreateShelf=true})
    customShelvesWithCounts.forEach { shelf ->
    Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
        DrawerShelfItem(
            title = shelf.name,
            badge = "${shelf.bookCount}",
            selected = selectedCustomId == shelf.id && activeSmartId == null,
            onClick = { cancelSelectAll(); selectedCustomId = shelf.id; activeSmartId = null; selIds = emptySet(); selMode = false; scp.launch { drw.close() } },
            onLongClick = { shareShelfFromDrawer(LibraryTab.ALL, targetCustom = shelf.id, name = shelf.name) },
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick={shelfToDelete=CustomShelf(shelf.id, shelf.name)}) { Text("Delete") }
    }
    }
    DrawerTabItem(LibraryTab.UNFILED, unshelvedCount, selectedCustomId == null && tab == LibraryTab.UNFILED && activeSmartId == null, onLongClick = { shareShelfFromDrawer(LibraryTab.UNFILED, name = LibraryTab.UNFILED.title) }) { selectTab(LibraryTab.UNFILED) }
}
Spacer(Modifier.height(8.dp)); HorizontalDivider()
DrawerSectionHeader("Smart shelves", smartExpanded) { smartExpanded = !smartExpanded }
if (smartExpanded) {
    DrawerAction("+ New smart shelf") { scp.launch { drw.close() }; smartEditing = null; showSmartDialog = true }
    smartShelves.forEach { shelf ->
        Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
            DrawerShelfItem(
                title = shelf.name,
                subtitle = shelf.summary(),
                selected = activeSmartId == shelf.id,
                onClick = { cancelSelectAll(); selectedCustomId = null; tab = LibraryTab.ALL; activeSmartId = shelf.id; dbQry = ""; selIds = emptySet(); selMode = false; scp.launch { drw.close() } },
                onLongClick = { shareShelfFromDrawer(LibraryTab.ALL, targetSmart = shelf, name = shelf.name) },
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick={ smartEditing=shelf; showSmartDialog=true },
                contentPadding=PaddingValues(horizontal=6.dp)
            ) { Text("Edit") }
            TextButton(
                onClick={ smartToDelete=shelf },
                contentPadding=PaddingValues(horizontal=6.dp)
            ) { Text("Delete") }
        }
    }
}
Spacer(Modifier.height(8.dp)); HorizontalDivider()
DrawerSectionHeader("Bookmarks", bookmarksExpanded) { bookmarksExpanded = !bookmarksExpanded }
if (bookmarksExpanded) {
    DrawerAction("All bookmarks (${allBookmarks.size})") { scp.launch { drw.close() }; showAllBookmarks = true }
}
Spacer(Modifier.height(8.dp)); HorizontalDivider()
DrawerSectionHeader("New & import", newExpanded) { newExpanded = !newExpanded }
if (newExpanded) {
    NavigationDrawerItem(label={Text("New EPUB file")}, selected=false, onClick={scp.launch{drw.close()}; showCreateBook=true})
    if (articleToEpubEnabled) {
        NavigationDrawerItem(label={Text("Article import")}, selected=false, onClick={scp.launch{drw.close()}; articleInitialUrl=""; articleMode=ArticleInputMode.ARTICLE; showArticleToEpub=true})
        NavigationDrawerItem(label={Text("RSS feed")}, selected=false, onClick={scp.launch{drw.close()}; articleInitialUrl=""; articleMode=ArticleInputMode.FEED; showArticleToEpub=true})
    }
    if (localsendEnabled) {
        NavigationDrawerItem(label={Text("Receive via LocalSend")}, selected=false, onClick={scp.launch{drw.close()}; showLocalSendReceive=true})
    }
}
Spacer(Modifier.height(8.dp)); HorizontalDivider()
DrawerSectionHeader("Add & scan", addExpanded) { addExpanded = !addExpanded }
if (addExpanded) {
    NavigationDrawerItem(label={Text("Add folder")}, selected=false, onClick={scp.launch{drw.close()}; folderP.launch(null)})
    NavigationDrawerItem(label={Text("Add file")}, selected=false, onClick={scp.launch{drw.close()}; fileP.launch(arrayOf("*/*"))})
    NavigationDrawerItem(label={Text("Manage folders")}, selected=false, onClick={scp.launch{drw.close()}; showFolders=true})
    if (folders.isNotEmpty()) NavigationDrawerItem(label={Text("Rescan folders")}, selected=false, onClick={scp.launch{drw.close()}; requestScan("rescan")})
}
DrawerAction("Settings") { scp.launch { drw.close() }; showSet = true }
DrawerAction("User Guide") { scp.launch { drw.close(); guideTopic = null; guideOpenedFromSettings = false; showGuide = true } }
// The installed version belongs here rather than buried at the end of Settings:
// it is the first thing asked for when something misbehaves.
Spacer(Modifier.height(12.dp))
val versionName = remember {
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
}
Text(
    "Version ${versionName ?: "unknown"}",
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)
}
}
}) {
Scaffold(topBar={ TopAppBar(navigationIcon={ IconButton(enabled=!bulkSaving, onClick={ if (journalPickMode) { journalPickMode = false; showJournal = true } else if (selMode) { cancelSelectAll(); selIds=emptySet(); selMode=false } else scp.launch{drw.open()} }) { if (journalPickMode || selMode) Text("×", style=MaterialTheme.typography.headlineSmall) else HamburgerIcon() } }, title={ Text(if (journalPickMode) "Add to journal" else if (selMode) "${selIds.size} selected" else (customShelves.firstOrNull { it.id == selectedCustomId }?.name ?: activeSmart?.name ?: tab.title)) }, actions={ if (journalPickMode) {
    TextButton(onClick = { journalPickMode = false; showJournal = true }) { Text("Cancel") }
} else if (selMode) {
    IconButton(enabled=!bulkSaving && !selectingAll, onClick={
        val previous = selectAllPrevious
        if (previous != null) {
            cancelSelectAll()
            selIds = previous
            if (selIds.isEmpty()) selMode = false
        } else selectAllOnShelf()
    }) {
        if (selectingAll) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else SelectAllIcon(if (selectAllPrevious != null) "Restore previous selection" else "Select all")
    }
    TextButton(enabled=!bulkSaving && !selectingAll && selIds.isNotEmpty(), onClick={
        showBulkActions=true
        selectedFavoriteCount=null
        selectedJournalCount=null
        selectedConvertibleCount=null
        selectedEpubCount=null
        val ids = selIds.toList()
        scp.launch {
            val selected = withContext(Dispatchers.IO) { dao.getByIds(ids) }
            selectedFavoriteCount = selected.count { it.isFavorite }
            selectedJournalCount = selected.count { it.inJournal }
            selectedConvertibleCount = selected.count { it.format == "MOBI" || it.format == "AZW3" }
            selectedEpubCount = selected.count { it.format == "EPUB" }
        }
    }) { Text("Actions") }
} else {
    IconButton(onClick = {
        listMode = !listMode
        ThemePrefs.saveLibraryView(ctx, if (listMode) "list" else "grid")
    }) {
        if (listMode) {
            GridViewIcon()
        } else {
            Icon(Icons.Filled.List, contentDescription = "List view")
        }
    }
    Box {
        val sortLabel = when (sortMode) { "author" -> "Author"; "recent" -> "Recent"; else -> "Title" }
        val sortDescending = if (sortMode == "recent") !sortReversed else sortReversed
        // One door for how the shelves are shown: what to sort by, which way,
        // and what to browse by. The arrow that used to sit beside it is now a
        // choice inside, so the bar has one control instead of two.
        TextButton(onClick = { showSortMenu = true }) {
            Text(sortLabel)
            Icon(
                imageVector = if (sortDescending) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                contentDescription = if (sortDescending) "Sort descending" else "Sort ascending",
                modifier = Modifier.size(18.dp)
            )
        }
        DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
            // Tapping the mode that is already active turns it around, which is
            // what everyone tries first; the arrow on that line says which way it
            // is going, so the separate Ascending/Descending line is not needed.
            listOf("title" to "Title", "author" to "Author", "recent" to "Recently opened").forEach { (key, label) ->
                val active = sortMode == key
                DropdownMenuItem(
                    text = { Text("Sort by ${label.lowercase()}") },
                    trailingIcon = {
                        if (active) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("✓", color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    imageVector = if (sortDescending) Icons.Filled.KeyboardArrowDown
                                    else Icons.Filled.KeyboardArrowUp,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    onClick = {
                        if (active) {
                            sortReversed = !sortReversed
                            ThemePrefs.saveSortReversed(ctx, sortReversed)
                        } else {
                            sortMode = key
                            sortReversed = false
                            ThemePrefs.saveSort(ctx, key)
                            ThemePrefs.saveSortReversed(ctx, false)
                        }
                        showSortMenu = false
                    }
                )
            }
            HorizontalDivider()
            listOf("Author", "Series", "Tags", "Publishers").forEach { label ->
                DropdownMenuItem(
                    text = { Text("Browse by ${label.lowercase()}") },
                    trailingIcon = { if (browseMode == label.lowercase()) Text("✓", color = MaterialTheme.colorScheme.primary) },
                    onClick = {
                        showSortMenu = false
                        browseMode = label.lowercase()
                    }
                )
            }
        }
    }
} }) }) { p ->
Column(Modifier.fillMaxSize().padding(p)) {
if (journalPickMode) {
    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth().padding(8.dp)) {
        Text(
            "Pick a book from your library. It joins your journal and opens its page so you can rate it and save your notes.",
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
if (scanS.isScanning || scanS.canResume || scanS.warning != null || scanS.error != null) {
    Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth().padding(8.dp)) {
        Column(Modifier.padding(8.dp)) {
            Text(scanS.phaseLabel, style = MaterialTheme.typography.labelLarge)
            Text(
                "${scanS.filesFoundInPass} books added • ${scanS.metadataProcessed} details read • ${scanS.metadataLeft} pending • ${scanS.queuedFolders} folders queued",
                style = MaterialTheme.typography.bodySmall
            )
            if (scanS.isScanning && !scanS.isPaused) {
                val progressTotal = scanS.metadataProcessed + scanS.metadataLeft
                if (scanS.phaseLabel.startsWith("Reading") && progressTotal > 0) {
                    LinearProgressIndicator(progress = { scanS.metadataProcessed.toFloat() / progressTotal }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                }
            }
            scanS.warning?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            scanS.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row {
                if (scanS.isScanning && !scanS.isPaused) TextButton(onClick = { LibraryScanner.pauseScan(ctx) }) { Text("Pause") }
                if (scanS.canResume) TextButton(onClick = { requestScan("resume") }) { Text("Resume") }
                TextButton(onClick = { LibraryScanner.stopScan(ctx) }) { Text("Stop") }
                if (scanS.error != null || scanS.warning != null) {
                    TextButton(onClick = { showScanLog = true }) { Text("Scan details") }
                }
            }
        }
    }
}
if (total > 0 && dbQry.isBlank() && tab == LibraryTab.ALL && selectedCustomId == null && activeSmartId == null && !tipSeen && !showTutorial) {
    LibraryTipCard(onDismiss = {
        tipSeen = true
        ThemePrefs.saveSeenLibraryTip(ctx, true)
    })
}
if (showScanLog) {
    val logText = remember(showScanLog) { LibraryScanner.readLog(ctx) }
    AlertDialog(
        onDismissRequest = { showScanLog = false },
        title = { Text("Activity log") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(logText, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { showScanLog = false }) { Text("Close") } }
    )
}
if (paged.loadState.refresh is LoadState.Loading && paged.itemCount == 0) {
LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
} else if (paged.loadState.refresh is LoadState.Error && paged.itemCount == 0) {
Column(Modifier.fillMaxWidth().padding(20.dp)) {
    Text("Could not load this shelf.")
    TextButton(onClick = { paged.retry() }) { Text("Try again") }
}
} else if (paged.itemCount == 0) {
val showStarter = total == 0 && dbQry.isBlank() && tab == LibraryTab.ALL && selectedCustomId == null && activeSmart == null && !emptyStarterDismissed
if (showStarter) {
    EmptyLibraryStarterCard(
        onAddFolder = { folderP.launch(null) },
        onAddFile = { fileP.launch(arrayOf("*/*")) },
        onRestore = { restorePickP.launch(arrayOf("*/*")) },
        onDismiss = {
            emptyStarterDismissed = true
            ThemePrefs.saveEmptyStarterDismissed(ctx, true)
        }
    )
} else {
    val message = if (dbQry.isNotBlank()) "No books match this search on this shelf."
        else if (activeSmart != null) "No books match this smart shelf yet. Try loosening its filter."
        else if (selectedCustomId != null) "No books on this shelf yet. Open a book in All Books and choose Custom shelves."
        else if (tab == LibraryTab.FAV) "No favorites yet. Open a book to add it to Favorites."
        else if (tab == LibraryTab.CREATED) "Books you make with New EPUB file will appear here."
        else if (tab == LibraryTab.LOCALSEND) "Books you receive with Receive via LocalSend will appear here."
        else if (tab in listOf(LibraryTab.READING, LibraryTab.TBR, LibraryTab.DONE)) "No books on this shelf yet. Open a book in All Books to choose its shelf."
        else "No books here yet."
    Text(message, modifier = Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium)
}
} else {
Box(Modifier.fillMaxSize()) {
if (listMode) {
LazyColumn(contentPadding = PaddingValues(top = 6.dp, bottom = 6.dp, end = if (railSpace) 44.dp else 0.dp), state = listState, modifier = Modifier.fillMaxSize()) {
items(paged.itemCount, key=paged.itemKey{it.id}) { i ->
    val b = paged[i]
    if (b != null) {
        BookListRow(b, selMode, selIds.contains(b.id),
            { if (!bulkSaving && !converting) { cancelSelectAll(); if (journalPickMode) pickJournalBook(b) else if (selMode) { selIds = if (selIds.contains(b.id)) selIds - b.id else selIds + b.id; if (selIds.isEmpty()) selMode=false } else selB = b } },
            { if (!bulkSaving && !converting && !journalPickMode) { cancelSelectAll(); selMode=true; selIds = selIds + b.id } },
            { if (!bulkSaving && !converting) scp.launch { withContext(Dispatchers.IO) { dao.setFavorite(b.id, !b.isFavorite) } } })
    } else {
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).height(92.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)))
    }
}
}
} else {
LazyVerticalGrid(columns = GridCells.Fixed(3), contentPadding = PaddingValues(start = 12.dp, top = 12.dp, bottom = 12.dp, end = if (railSpace) 44.dp else 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp), state = gridState, modifier = Modifier.fillMaxSize()) {
items(paged.itemCount, key=paged.itemKey{it.id}) { i ->
    val b = paged[i]; if (b != null) BookGridTile(b, selMode, selIds.contains(b.id), { if (!bulkSaving && !converting) { cancelSelectAll(); if (journalPickMode) pickJournalBook(b) else if (selMode) { selIds = if (selIds.contains(b.id)) selIds - b.id else selIds + b.id; if (selIds.isEmpty()) selMode=false } else selB = b } }, { if (!bulkSaving && !converting && !journalPickMode) { cancelSelectAll(); selMode=true; selIds = selIds + b.id } }, { if (!bulkSaving && !converting) scp.launch { withContext(Dispatchers.IO) { dao.setFavorite(b.id, !b.isFavorite) } } }) else BookPlaceholderTile()
}
}
}
if (showRail) alphabetIndex?.let { idx ->
    AlphabetIndexRailHost(idx, listState, gridState, listMode, sortReversed, onJump = { jumpTo(it) }, modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(28.dp).padding(end = 4.dp))
}
}
}
}
}
}
if (showSet) AppSettingsBottomSheet(
    tm, acc, am,
    ThemePrefs.isAutoOpenLastBook(ctx),
    ThemePrefs.getKindleEmail(ctx),
    convertedOutput,
    onT, onA, onAm,
    { ThemePrefs.saveAutoOpenLastBook(ctx, it) },
    { ThemePrefs.saveKindleEmail(ctx, it) },
    { convertedFolderP.launch(null) },
    {
        ThemePrefs.saveConvertedOutputUri(ctx, null)
        convertedOutput = null
        Toast.makeText(ctx, "Converted EPUBs will be saved in app storage.", Toast.LENGTH_LONG).show()
    },
    { showSet = false; showCleanDuplicates = true },
    { showSet = false; showScanLog = true },
    { showSet = false; showRemoved = true },
    { showSet = false; showVisibility = true },
    { showSet = false; showBackupOptions = true },
    { showSet = false; restorePickP.launch(arrayOf("*/*")) },
    { showSet = false; guideTopic = "licenses"; guideOpenedFromSettings = true; showGuide = true },
    { showSet = false; showStats = true },
    { showSet = false; showTutorial = true },
    { articleToEpubEnabled = it },
    { localsendEnabled = it },
    { journalEnabled = it },
    { showSet = false }
)
if (showTutorial) WelcomeTutorialDialog(
    onAddFolder = {
        showTutorial = false
        ThemePrefs.saveTutorialSeen(ctx, true)
        folderP.launch(null)
    },
    onAddFile = {
        showTutorial = false
        ThemePrefs.saveTutorialSeen(ctx, true)
        fileP.launch(arrayOf("*/*"))
    },
    onRestore = {
        showTutorial = false
        ThemePrefs.saveTutorialSeen(ctx, true)
        restorePickP.launch(arrayOf("*/*"))
    },
    onDismiss = {
        showTutorial = false
        ThemePrefs.saveTutorialSeen(ctx, true)
    }
)
if (showCreateBook) CreateBookDialog(
    onDismiss = { showCreateBook = false },
    onCreated = { created ->
        showCreateBook = false
        selectedCustomId = null
        activeSmartId = null
        tab = LibraryTab.ALL
        dbQry = ""
        Toast.makeText(ctx, "Created \"${created.title}\" and added it to your library.", Toast.LENGTH_LONG).show()
    }
)
if (showArticleToEpub) ArticleToEpubDialog(
    initialUrl = articleInitialUrl,
    mode = articleMode,
    onDismiss = { showArticleToEpub = false; articleInitialUrl = ""; articleMode = ArticleInputMode.AUTO },
    onCreated = { created, warning ->
        showArticleToEpub = false
        articleInitialUrl = ""
        articleMode = ArticleInputMode.AUTO
        selectedCustomId = null
        activeSmartId = null
        tab = LibraryTab.ALL
        dbQry = ""
        val added = if (created.size == 1) "\"${created.first().title}\"" else "${created.size} books"
        val suffix = if (warning == null) "" else " $warning"
        Toast.makeText(ctx, "Added $added to your library.$suffix", Toast.LENGTH_LONG).show()
    }
)
if (showLocalSendReceive) LocalSendReceiveDialog(
    onDismiss = { showLocalSendReceive = false }
)
localSendBook?.let { sendingBook ->
    LocalSendSendDialog(
        book = sendingBook,
        onDismiss = { localSendBook = null }
    )
}
if (showVisibility) AlertDialog(
    onDismissRequest={showVisibility=false},
    title={Text("Converted original visibility")},
    text={Column {
        Text("Successfully converted MOBI and AZW3 originals are hidden by default. Their files are never deleted. Older conversions cannot be linked automatically.")
        Row(Modifier.fillMaxWidth().padding(top=12.dp), verticalAlignment=Alignment.CenterVertically) {
            Text("Show converted originals", modifier=Modifier.weight(1f))
            Switch(checked=showConvertedOriginals, onCheckedChange={ visible ->
                cancelSelectAll(); selIds=emptySet(); selMode=false
                visibilityPrefs.edit().putBoolean("show_converted_originals", visible).apply()
                showConvertedOriginals=visible
            })
        }
    }},
    confirmButton={TextButton(onClick={showVisibility=false}) { Text("Done") }}
)
if (showCleanDuplicates) AlertDialog(
    onDismissRequest = { if (!cleaningDuplicates) showCleanDuplicates = false },
    title = { Text("Clean duplicates?") },
    text = {
        Text(
            "This removes duplicate library entries that have the same file name and size, " +
                "keeping the copy with the most recent reading activity. " +
                "No ebook files are deleted."
        )
    },
    confirmButton = {
        TextButton(
            enabled = !cleaningDuplicates,
            onClick = {
                cleaningDuplicates = true
                scp.launch {
                    try {
                        val removed = withContext(Dispatchers.IO) { removeDuplicateBooks(dao) }
                        Toast.makeText(
                            ctx,
                            if (removed == 0) "No duplicates found."
                            else "Removed $removed duplicate ${if (removed == 1) "entry" else "entries"}.",
                            Toast.LENGTH_LONG
                        ).show()
                        showCleanDuplicates = false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "Could not clean duplicates: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
                    } finally {
                        cleaningDuplicates = false
                    }
                }
            }
        ) { Text("Clean") }
    },
    dismissButton = {
        TextButton(enabled = !cleaningDuplicates, onClick = { showCleanDuplicates = false }) { Text("Cancel") }
    }
)
if (showBackupOptions) AlertDialog(
    onDismissRequest = { showBackupOptions = false },
    title = { Text("Back up library") },
    text = {
        Column {
            Text("The backup includes library entries, reading progress, favorites, shelves, covers and settings.")
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = backupIncludeBooks,
                    onCheckedChange = { backupIncludeBooks = it }
                )
                Text("Include book files stored in the app (larger)", modifier = Modifier.padding(start = 4.dp))
            }
            Text(
                "Books in your own folders are not copied; only their library entries are backed up.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    },
    confirmButton = {
        TextButton(onClick = {
            showBackupOptions = false
            backupCreateP.launch("LivreCat-backup-${java.time.LocalDate.now()}.zip")
        }) { Text("Choose file…") }
    },
    dismissButton = {
        TextButton(onClick = { showBackupOptions = false }) { Text("Cancel") }
    }
)
pendingRestoreInfo?.let { info ->
    val closeRestore = {
        pendingRestoreUri = null
        pendingRestoreInfo = null
    }
    val whenText = if (info.createdAt > 0) {
        SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(info.createdAt))
    } else "unknown date"
    AlertDialog(
        onDismissRequest = closeRestore,
        title = { Text("Restore library?") },
        text = {
            Column {
                Text("Backup from $whenText" + (if (info.appVersion.isNotBlank()) " (app ${info.appVersion})" else "") + ".")
                Text(
                    "It contains ${info.bookCount} book ${if (info.bookCount == 1) "entry" else "entries"} " +
                        "and ${info.shelfCount} ${if (info.shelfCount == 1) "shelf" else "shelves"}."
                )
                Spacer(Modifier.height(8.dp))
                Text("This replaces the library on this device. Source files in your folders are not touched. This cannot be undone.")
                if (!info.includeBooks) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "This backup does not include books stored in the app. On a new phone, those entries will show but their files must be added again.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (info.translationPacks.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "It was made with ${info.translationPacks.size} language " +
                            "${if (info.translationPacks.size == 1) "pack" else "packs"}. " +
                            "Pack files are never included in a backup, so any this device lacks must be downloaded again.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val u = pendingRestoreUri
                closeRestore()
                if (u != null) {
                    backupBusy = "Restoring library…"
                    val mainHandler = Handler(Looper.getMainLooper())
                    scp.launch {
                        try {
                            LibraryScanner.stopScan(ctx)
                            val summary = withContext(Dispatchers.IO) {
                                BackupRestore.restore(ctx, AppDatabase.getInstance(ctx), u) { text ->
                                    mainHandler.post { backupBusy = text }
                                }
                            }
                            Toast.makeText(
                                ctx,
                                "Library restored: ${summary.books} books, ${summary.shelves} shelves.",
                                Toast.LENGTH_LONG
                            ).show()
                            if (summary.missingTranslationPacks.isNotEmpty()) {
                                // Packs are device state and never travel in a backup.
                                val names = summary.missingTranslationPacks.take(3)
                                    .joinToString { TranslationPacks.label(it) }
                                val more = summary.missingTranslationPacks.size - 3
                                Toast.makeText(
                                    ctx,
                                    "Language packs are not included in backups. " +
                                        "Missing on this device: $names" +
                                        (if (more > 0) " and $more more" else "") +
                                        ". Open Settings → Language packs to download them.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            MainActivity.didAutoOpenLastBook = true
                            (ctx as? MainActivity)?.recreate()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Toast.makeText(ctx, "Restore failed: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
                        } finally {
                            backupBusy = null
                        }
                    }
                }
            }) { Text("Restore") }
        },
        dismissButton = { TextButton(onClick = closeRestore) { Text("Cancel") } }
    )
}
backupBusy?.let { msg ->
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Please wait") },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Text(msg)
            }
        },
        confirmButton = {}
    )
}
selB?.let { selected ->
key(selected.id) {
val liveBook by remember(selected.id) { dao.observeById(selected.id) }.collectAsState(initial = selected)
val quoteCount by remember(selected.id) { dao.observeQuoteCount(selected.id) }.collectAsState(initial = 0)
val bookmarkCount by remember(selected.id) { dao.observeBookmarkCount(selected.id) }.collectAsState(initial = 0)
liveBook?.let { b ->
BookDetailsBottomSheet(
b = b, hasK = ThemePrefs.getKindleEmail(ctx).isNotBlank(),
onD = { selB = null },
onR = { selB = null; openInReader(ctx, b) },
onE = { if (!b.metadataExtracted) { Toast.makeText(ctx, "Wait for this book's metadata scan to finish before editing.", Toast.LENGTH_LONG).show() } else { selB = null; edtB = b } },
onS = {
    if (!preparingShare) {
        preparingShare = true
        scp.launch {
            try {
                val i = withContext(Dispatchers.IO) { FileOpener.prepareShareIntent(ctx, listOf(b)) }
                ctx.startActivity(i)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(ctx, "Could not prepare this book to share: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
            } finally {
                preparingShare = false
            }
        }
    }
},
onK = { sendToKindle(b) }, onC = { convertBook(b) },
onDel = {
    scp.launch(Dispatchers.IO) {
        if (b.inJournal) AppFiles.preserveJournalCover(ctx, b)?.let { dao.setCoverPath(b.id, it) }
        dao.removeBooks(
            listOf(RemovedBook(b.uriString, bookIdentity(b.uriString), b.fileName, System.currentTimeMillis())),
            listOf(b.id)
        )
    }
    selB = null
},
onFavoriteChange = { updateShelf(b.id, favorite = it) },
onStatusChange = { updateShelf(b.id, status = it) },
onCustomShelves = { membershipBook = b },
statusChangeEnabled = !shelfSaving,
hasCustomShelves = customShelves.isNotEmpty(),
translationEnabled = ThemePrefs.isOfflineTranslationEnabled(ctx) && translationJob == null,
onTranslate = { translatingSource = ""; translatingTarget = ""; translatingBook = b },
canDeleteFile = AppFiles.isAppOwned(ctx, b.uriString),
onDeleteFile = { selB = null; deleteFileBook = b },
quoteCount = quoteCount,
onQuotes = { selB = null; quotesBook = b },
bookmarkCount = bookmarkCount,
onBookmarks = { selB = null; bookmarksBook = b },
journalAdded = b.inJournal,
onJournal = if (journalEnabled) {
    {
        selB = null
        journalBookId = b.id
        scp.launch {
            if (!b.inJournal) runCatching { withContext(Dispatchers.IO) { dao.setInJournal(b.id, true) } }
            showJournal = true
        }
    }
} else null,
onLocalSend = if (localsendEnabled) {
    { selB = null; localSendBook = b }
} else null
)
}
}
}
quotesBook?.let { qb ->
    val quotes by remember(qb.id) { dao.observeQuotes(qb.id) }.collectAsState(initial = emptyList())
    QuotesBottomSheet(
        book = qb,
        quotes = quotes,
        onOpen = { q -> quotesBook = null; openInReader(ctx, qb, q) },
        onDelete = { q -> scp.launch(Dispatchers.IO) { dao.deleteQuote(q.id) } },
        onDismiss = { quotesBook = null },
        onSetNote = { q, note -> scp.launch(Dispatchers.IO) { dao.setQuoteNote(q.id, note) } },
        onSetColor = { q, color -> scp.launch(Dispatchers.IO) { dao.setQuoteColor(q.id, color) } }
    )
}
if (showTextSearch) {
    TextSearchSheet(
        indexedBooks = indexedBookCount,
        onOpenBook = { bookId ->
            showTextSearch = false
            scp.launch {
                val target = withContext(Dispatchers.IO) { dao.getByIdOnce(bookId) }
                target?.let { openInReader(ctx, it) }
            }
        },
        onDismiss = { showTextSearch = false },
        initialQuery = dbQry
    )
}
if (showStats) {
    val totalMillis by remember { dao.observeTotalReadingMillis() }.collectAsState(initial = 0L)
    val weekMillis by remember {
        dao.observeReadingMillisSince(System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000)
    }.collectAsState(initial = 0L)
    val booksRead by remember { dao.observeBooksReadCount() }.collectAsState(initial = 0)
    val topBooks by remember { dao.observeTopBooks() }.collectAsState(initial = emptyList())
    ReadingStatsSheet(
        totalMillis = totalMillis,
        weekMillis = weekMillis,
        booksRead = booksRead,
        topBooks = topBooks,
        onDismiss = { showStats = false }
    )
}
browseMode?.let { mode ->
    LaunchedEffect(mode) {
        browseSelection = null
        browseBooks = emptyList()
        browseEntries = withContext(Dispatchers.IO) {
            when (mode) {
                "author" -> dao.authorCounts()
                "series" -> dao.seriesCounts()
                "publishers" -> dao.publisherCounts()
                else -> tagCounts(dao.booksWithTags())
            }
        }
    }
    LaunchedEffect(mode, browseSelection) {
        val selection = browseSelection ?: return@LaunchedEffect
        browseBooks = withContext(Dispatchers.IO) {
            when (mode) {
                "author" -> dao.booksByAuthor(selection)
                "series" -> dao.booksInSeries(selection)
                "publishers" -> dao.booksByPublisher(selection)
                else -> booksWithTag(dao.booksWithTags(), selection)
            }
        }
    }
    val selection = browseSelection
    if (selection == null) {
        BrowseListSheet(
            title = when (mode) {
                "author" -> "Authors"
                "series" -> "Series"
                "tags" -> "Tags"
                else -> "Publishers"
            },
            emptyMessage = when (mode) {
                "author" -> "No named authors in the library yet."
                "series" -> "No series in the library yet."
                "tags" -> "No tags in the library yet."
                else -> "No publishers in the library yet."
            },
            entries = browseEntries,
            onSelect = { browseSelection = it },
            onDismiss = { browseMode = null }
        )
    } else {
        BrowseBooksSheet(
            title = selection,
            books = browseBooks,
            onOpen = { book ->
                browseMode = null
                browseSelection = null
                openInReader(ctx, book)
            },
            onDismiss = { browseSelection = null },
            seriesMode = mode == "series"
        )
    }
}
bookmarksBook?.let { mb ->
    val marks by remember(mb.id) { dao.observeBookmarks(mb.id) }.collectAsState(initial = emptyList())
    BookmarksBottomSheet(
        book = mb,
        bookmarks = marks,
        onOpen = { mark -> bookmarksBook = null; openInReader(ctx, mb, bookmark = mark) },
        onDelete = { mark -> scp.launch(Dispatchers.IO) { dao.deleteBookmark(mark.id) } },
        onDismiss = { bookmarksBook = null }
    )
}
deleteFileBook?.let { target ->
    AlertDialog(
        onDismissRequest = { deleteFileBook = null },
        title = { Text("Delete file?") },
        text = {
            Text(
                (if (target.inJournal) {
                    "This permanently deletes the app's working copy of \"${target.title}\" and removes its library entry. " +
                        "Its reading journal page, cover, rating, notes, thoughts, opinions and quotes stay in the journal. " +
                        "A copy saved in Downloads/MyEbookApp is not removed. Your original download or source folder file is not touched. This cannot be undone."
                } else {
                    "This permanently deletes the app's working copy of \"${target.title}\" and removes its library entry. " +
                        "A copy saved in Downloads/MyEbookApp is not removed. Your original download or source folder file is not touched. This cannot be undone."
                })
            )
        },
        confirmButton = {
            TextButton(onClick = {
                deleteFileBook = null
                scp.launch {
                    val deleted = withContext(Dispatchers.IO) {
                        val journalCover = if (target.inJournal) AppFiles.preserveJournalCover(ctx, target) else null
                        if (!AppFiles.delete(ctx, target, keepCover = target.inJournal && journalCover == null)) {
                            false
                        } else {
                            try {
                                if (journalCover != null) dao.setCoverPath(target.id, journalCover)
                                dao.deleteOrDetachBook(target.id)
                                true
                            } catch (e: Exception) {
                                false
                            }
                        }
                    }
                    Toast.makeText(
                        ctx,
                        if (deleted) "File deleted." else "Could not delete the file.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            TextButton(onClick = { deleteFileBook = null }) { Text("Cancel") }
        }
    )
}
translatingBook?.let { book ->
    AlertDialog(onDismissRequest = { translatingBook = null }, title = { Text("Translate EPUB offline") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("The original stays unchanged; a separate copy is added to your library. Enter the source and target language codes for installed packs (for example en and it).")
            OutlinedTextField(value = translatingSource, onValueChange = { translatingSource = it.trim() }, label = { Text("Source language code") }, singleLine = true)
            OutlinedTextField(value = translatingTarget, onValueChange = { translatingTarget = it.trim() }, label = { Text("Target language code") }, singleLine = true)
            Text("Text is translated one markup segment at a time, so context and quality can vary. Text in images, CSS-generated text, code/preformatted text and book metadata other than language are not translated. SVG, scripts, embedded multimedia, encrypted or signed EPUBs and DOCTYPEs are unsupported. Some valid EPUBs may be refused.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
        } }, confirmButton = { TextButton(enabled = translatingSource.isNotBlank() && translatingTarget.isNotBlank(), onClick = {
            val src = translatingSource.trim(); val dst = translatingTarget.trim()
            translatingBook = null
            translationProgress = "Preparing…"
            translationJob = scp.launch {
                try {
                    val result = WholeEpubTranslation.translate(ctx.applicationContext, book, src, dst) { status ->
                        withContext(Dispatchers.Main) { translationProgress = status }
                    }
                    selB = result
                    Toast.makeText(ctx, "Translated copy added. Original kept.", Toast.LENGTH_LONG).show()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { translationError = e.localizedMessage ?: "Unknown error." }
                catch (e: LinkageError) { translationError = "Translation engine could not be loaded." }
                finally { translationProgress = null; translationJob = null }
            }
        }) { Text("Translate") } }, dismissButton = { TextButton(onClick = { translatingBook = null }) { Text("Cancel") } })
}
translationProgress?.let { progress ->
    AlertDialog(onDismissRequest = {}, title = { Text("Translating EPUB") }, text = { Column { Text(progress); LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp)) } },
        confirmButton = { TextButton(enabled = progress != "Saving translated copy…" && progress != "Cancelling…", onClick = { translationProgress = "Cancelling…"; translationJob?.cancel() }) { Text("Cancel") } })
}
translationError?.let { reason ->
    AlertDialog(onDismissRequest = { translationError = null }, title = { Text("Translation not completed") },
        text = { Text("$reason\n\nNo partial copy was added. The original remains unchanged.") },
        confirmButton = { TextButton(onClick = { translationError = null }) { Text("Close") } })
}
if (showCreateShelf) CreateShelfDialog(onDismiss = { showCreateShelf = false }, onCreate = { name ->
    if (!customSaving) {
        customSaving = true
        scp.launch {
            try {
                val id = withContext(Dispatchers.IO) { dao.createCustomShelf(CustomShelf(name = name)) }
                if (id == -1L) Toast.makeText(ctx, "A shelf with that name already exists.", Toast.LENGTH_LONG).show()
                else { showCreateShelf = false; selectedCustomId = id; drw.close() }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Toast.makeText(ctx, "Could not create shelf: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show() }
            finally { customSaving = false }
        }
    }
}, saving = customSaving)
shelfToDelete?.let { shelf ->
    AlertDialog(onDismissRequest = { if (!customSaving) shelfToDelete = null },
        title = { Text("Delete ${shelf.name}?") },
        text = { Text("This removes the shelf, not its books or their reading progress.") },
        confirmButton = { TextButton(enabled = !customSaving, onClick = {
            customSaving = true
            scp.launch {
                try {
                    withContext(Dispatchers.IO) { dao.deleteCustomShelf(shelf.id) }
                    if (selectedCustomId == shelf.id) { selectedCustomId = null; tab = LibraryTab.ALL }
                    shelfToDelete = null
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Toast.makeText(ctx, "Could not delete shelf: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show() }
                finally { customSaving = false }
            }
        }) { Text("Delete") } },
        dismissButton = { TextButton(enabled = !customSaving, onClick = { shelfToDelete = null }) { Text("Cancel") } })
}
showBulkActions.let { if (it) {
    AlertDialog(onDismissRequest={showBulkActions=false}, title={Text("${selIds.size} selected")}, text={ Column {
        TextButton(onClick={showBulkActions=false; showBulkMove=true}, modifier=Modifier.fillMaxWidth()) { Text("Change reading status") }
        if (customShelves.isNotEmpty()) TextButton(onClick={showBulkActions=false; showBulkShelves=true}, modifier=Modifier.fillMaxWidth()) { Text("Move to custom shelf") }
        val favCount = selectedFavoriteCount
        when {
            favCount == null -> TextButton(enabled=false, onClick={}, modifier=Modifier.fillMaxWidth()) { Text("Checking favorites…") }
            favCount == 0 -> TextButton(onClick={showBulkActions=false; bulkFavoriteAction=true}, modifier=Modifier.fillMaxWidth()) { Text("Add to favorites") }
            favCount == selIds.size -> TextButton(onClick={showBulkActions=false; bulkFavoriteAction=false}, modifier=Modifier.fillMaxWidth()) { Text("Remove from favorites") }
            else -> {
                TextButton(onClick={showBulkActions=false; bulkFavoriteAction=true}, modifier=Modifier.fillMaxWidth()) { Text("Add all to favorites") }
                TextButton(onClick={showBulkActions=false; bulkFavoriteAction=false}, modifier=Modifier.fillMaxWidth()) { Text("Remove all from favorites") }
            }
        }
        if (journalEnabled) {
            val journalCount = selectedJournalCount
            when {
                journalCount == null -> TextButton(enabled=false, onClick={}, modifier=Modifier.fillMaxWidth()) { Text("Checking reading journal…") }
                journalCount == 0 -> TextButton(onClick={setJournalForSelection(true)}, modifier=Modifier.fillMaxWidth()) { Text("Add to reading journal") }
                journalCount == selIds.size -> TextButton(onClick={setJournalForSelection(false)}, modifier=Modifier.fillMaxWidth()) { Text("Remove from reading journal") }
                else -> {
                    TextButton(onClick={setJournalForSelection(true)}, modifier=Modifier.fillMaxWidth()) { Text("Add all to reading journal") }
                    TextButton(onClick={setJournalForSelection(false)}, modifier=Modifier.fillMaxWidth()) { Text("Remove all from reading journal") }
                }
            }
        }
        TextButton(onClick={showBulkActions=false; showBulkShareConfirm=true}, modifier=Modifier.fillMaxWidth()) { Text("Share selected files") }
        TextButton(onClick={showBulkActions=false; bulkRemoveConfirm=true}, modifier=Modifier.fillMaxWidth()) { Text("Remove from library", color=MaterialTheme.colorScheme.error) }
        if ((selectedConvertibleCount ?: 0) > 0) TextButton(enabled=!converting,onClick={
            val ids=selIds.toList(); showBulkActions=false; bulkSaving=true
            scp.launch {
                try {
                    val books=withContext(Dispatchers.IO) {
                        val selected=dao.getByIds(ids)
                        check(selected.isNotEmpty() && selected.size == ids.size) { "Some selected books are no longer in the library. No books were converted." }
                        selected.filter { it.format == "MOBI" || it.format == "AZW3" }
                    }
                    if (books.isEmpty()) Toast.makeText(ctx,"The selected books are already readable in the app.",Toast.LENGTH_SHORT).show()
                    else { selIds=emptySet(); selMode=false; convertBooks(books, false) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Toast.makeText(ctx,"Could not load selected books: ${e.localizedMessage ?: "unknown error"}",Toast.LENGTH_LONG).show() }
                finally { bulkSaving=false }
            }
        }, modifier=Modifier.fillMaxWidth()) { Text("Convert MOBI / AZW3 books") }
        if (selIds.size >= 2) TextButton(enabled=!bulkSaving, onClick={
            showBulkActions=false; showBulkMetadata=true
        }, modifier=Modifier.fillMaxWidth()) { Text("Edit metadata for ${selIds.size} books…") }
        if (selIds.size >= 2 && selectedEpubCount == selIds.size) TextButton(enabled=!bulkEmbedWorking, onClick={
            showBulkActions=false; showBulkEmbed=true
        }, modifier=Modifier.fillMaxWidth()) { Text("Write metadata into EPUB files…") }
        if (selIds.size >= 2 && selectedEpubCount == selIds.size) TextButton(enabled=!mergeWorking, onClick={
            showBulkActions=false
            val ids=selIds.toList()
            mergeWorking=true
            scp.launch {
                try {
                    val selected=withContext(Dispatchers.IO) { dao.getByIds(ids) }
                    check(selected.size == ids.size) { "Some selected books are no longer in the library. Nothing was merged." }
                    val ordered=selected.sortedWith(compareBy<BookEntity> { it.seriesIndex ?: Double.MAX_VALUE }.thenBy { it.title.lowercase() }.thenBy { it.id })
                    val authors=ordered.map { it.author.trim() }.filter { it.isNotBlank() && !it.equals("Unknown", true) }.distinct()
                    mergeCandidates=ordered
                    mergeTitle=if (ordered.size == 1) ordered[0].title else "${ordered[0].title} & ${ordered.size - 1} more"
                    mergeAuthor=if (authors.size == 1) authors[0] else "Various Authors"
                    mergeError=null
                    showMergeDialog=true
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Toast.makeText(ctx, "Could not load selected books: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show() }
                finally { mergeWorking=false }
            }
        }, modifier=Modifier.fillMaxWidth()) { Text(if (mergeWorking) "Loading…" else "Merge into one book…") }
    } }, confirmButton={TextButton(onClick={showBulkActions=false}){Text("Done")}})
} }
showMergeDialog.let { if (it) {
    AlertDialog(onDismissRequest={ if (!mergeWorking) showMergeDialog=false }, title={Text("Merge into one book")}, text={ Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
        Text("The selected EPUBs are joined in this order into a new library entry. The original books stay in your library; highlights, bookmarks and the reading position come along.", style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        mergeCandidates.forEachIndexed { index, b ->
            Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                Text("${index + 1}. ${b.title}", modifier=Modifier.weight(1f), maxLines=2, overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.bodySmall)
                TextButton(enabled=!mergeWorking && index > 0, onClick={ mergeCandidates = mergeCandidates.toMutableList().apply { add(index - 1, removeAt(index)) } }) { Text("↑") }
                TextButton(enabled=!mergeWorking && index < mergeCandidates.lastIndex, onClick={ mergeCandidates = mergeCandidates.toMutableList().apply { add(index + 1, removeAt(index)) } }) { Text("↓") }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value=mergeTitle, onValueChange={ mergeTitle=it }, label={ Text("Title") }, singleLine=true, enabled=!mergeWorking, modifier=Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(value=mergeAuthor, onValueChange={ mergeAuthor=it }, label={ Text("Author") }, singleLine=true, enabled=!mergeWorking, modifier=Modifier.fillMaxWidth())
        mergeError?.let { Text(it, color=MaterialTheme.colorScheme.error, style=MaterialTheme.typography.bodySmall, modifier=Modifier.padding(top=8.dp)) }
    } }, confirmButton={ TextButton(enabled=!mergeWorking && mergeTitle.isNotBlank() && mergeCandidates.size >= 2, onClick={
        mergeWorking=true; mergeError=null
        val books=mergeCandidates
        scp.launch {
            try {
                val outcome=withContext(Dispatchers.IO) { EpubMergeSplit.merge(ctx, books, mergeTitle, mergeAuthor) }
                if (outcome.succeeded) {
                    showMergeDialog=false; selIds=emptySet(); selMode=false
                    Toast.makeText(ctx, outcome.message, Toast.LENGTH_LONG).show()
                } else mergeError=outcome.message
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mergeError=e.localizedMessage ?: "The books could not be merged." }
            finally { mergeWorking=false }
        }
    }) { Text(if (mergeWorking) "Merging…" else "Merge") } }, dismissButton={ TextButton(enabled=!mergeWorking, onClick={showMergeDialog=false}) { Text("Cancel") } })
} }
if (showBulkMetadata) {
    val metadataIds = selIds.toList()
    BulkMetadataDialog(
        bookCount = metadataIds.size,
        onDismiss = { showBulkMetadata = false },
        onApply = { changes ->
            val count = withContext(Dispatchers.IO) {
                val books = dao.getByIds(metadataIds)
                check(books.size == metadataIds.size) { "Some selected books are no longer in the library." }
                var changed = 0
                for (b in books) {
                    val nb = changes.apply(b)
                    if (nb != b) {
                        val rows = dao.saveEditedMetadata(
                            b.id, nb.title, nb.author, b.publishingDate, b.publisher, nb.language,
                            false, null, null, nb.series, nb.seriesIndex, nb.tags
                        )
                        if (rows > 0) changed++
                    }
                }
                changed
            }
            showBulkMetadata = false; selIds = emptySet(); selMode = false
            Toast.makeText(ctx, "Updated $count ${if (count == 1) "book" else "books"}.", Toast.LENGTH_SHORT).show()
        }
    )
}
showBulkEmbed.let { if (it) {
    AlertDialog(onDismissRequest={ if (!bulkEmbedWorking) showBulkEmbed=false }, title={Text("Write metadata into EPUB files?")},
        text={Text("The current library title, author, series, tags, language, date, publisher and cover will be written into each selected EPUB file itself. The files are changed in place; read-only files are reported and left unchanged.")},
        confirmButton={ TextButton(enabled=!bulkEmbedWorking, onClick={
            bulkEmbedWorking=true
            val ids = selIds.toList()
            scp.launch {
                try {
                    val (written, readOnly, skipped) = withContext(Dispatchers.IO) {
                        val books = dao.getByIds(ids)
                        var written=0; var readOnly=0; var skipped=0
                        for (b in books) {
                            if (b.format != "EPUB" || !b.metadataExtracted) { skipped++; continue }
                            val cover = b.exportCoverPath?.let { File(it) }?.takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }
                                ?: b.coverPath?.let { File(it) }?.takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }
                            val req = EpubEditRequest(b.title, b.author, b.publishingDate, b.publisher, b.language, cover, false, b.series, b.seriesIndex, b.tags)
                            when (runCatching { EpubMetadataEditor.writeMetadataToEpub(ctx, Uri.parse(b.uriString), req) }.getOrNull()) {
                                is EpubWriteResult.WrittenToFile -> written++
                                is EpubWriteResult.ReadOnlyFallback -> readOnly++
                                else -> skipped++
                            }
                        }
                        Triple(written, readOnly, skipped)
                    }
                    showBulkEmbed=false; selIds=emptySet(); selMode=false
                    val parts = buildList {
                        if (written > 0) add("wrote $written file${if (written == 1) "" else "s"}")
                        if (readOnly > 0) add("$readOnly read-only")
                        if (skipped > 0) add("$skipped skipped")
                    }
                    Toast.makeText(ctx, "Metadata embedded: ${parts.joinToString(", ")}.", Toast.LENGTH_LONG).show()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Toast.makeText(ctx, "Could not embed metadata: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show() }
                finally { bulkEmbedWorking=false }
            }
        }) { Text(if (bulkEmbedWorking) "Writing…" else "Write") } },
        dismissButton={ TextButton(enabled=!bulkEmbedWorking, onClick={showBulkEmbed=false}) { Text("Cancel") } })
} }
if (showSmartDialog) {
    val editing = smartEditing
    SmartShelfDialog(
        initial = editing,
        onDismiss = { showSmartDialog = false; smartEditing = null },
        onSave = { shelf ->
            val updated = SmartShelves.add(ctx, shelf)
            SmartShelves.save(ctx, updated)
            smartShelves = updated
            smartEditing = null
            showSmartDialog = false
            Toast.makeText(ctx, if (editing != null) "Smart shelf updated." else "Smart shelf saved.", Toast.LENGTH_SHORT).show()
        }
    )
}
smartToDelete?.let { shelf ->
    AlertDialog(
        onDismissRequest = { smartToDelete = null },
        title = { Text("Delete smart shelf?") },
        text = { Text("\"${shelf.name}\" will be removed. No books are deleted or moved.") },
        confirmButton = { TextButton(onClick = {
            val updated = SmartShelves.remove(ctx, shelf.id)
            SmartShelves.save(ctx, updated)
            smartShelves = updated
            if (activeSmartId == shelf.id) activeSmartId = null
            smartToDelete = null
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { smartToDelete = null }) { Text("Cancel") } }
    )
}
if (showAllBookmarks) {
    AllBookmarksSheet(
        bookmarks = allBookmarks,
        onOpen = { mark ->
            showAllBookmarks = false
            scp.launch {
                val book = withContext(Dispatchers.IO) { dao.getByIdOnce(mark.bookId) }
                if (book == null) Toast.makeText(ctx, "That book is no longer in the library.", Toast.LENGTH_LONG).show()
                else openInReader(
                    ctx, book,
                    bookmark = BookmarkEntity(
                        id = mark.bookmarkId, bookId = mark.bookId, locatorJson = mark.locatorJson,
                        pageIndex = mark.pageIndex, label = mark.label, createdAt = mark.createdAt
                    )
                )
            }
        },
        onDelete = { mark -> scp.launch(Dispatchers.IO) { dao.deleteBookmark(mark.bookmarkId) } },
        onDismiss = { showAllBookmarks = false }
    )
}
showBulkMove.let { if (it) {
    AlertDialog(onDismissRequest={ if (!bulkSaving) showBulkMove=false }, title={Text("Change reading status")}, text={ Column {
        Text("Choose a status for the ${selIds.size} selected books. This keeps files, progress and custom-shelf memberships unchanged.", style=MaterialTheme.typography.bodySmall)
        listOf("NEW" to "Unclassified", "TBR" to "To Read", "READING" to "Reading", "FINISHED" to "Finished").forEach { (status,label) ->
            TextButton(enabled=!bulkSaving, onClick={ val ids=selIds.toList(); bulkSaving=true; scp.launch { try { withContext(Dispatchers.IO){dao.setReadingStatusForIds(ids,status)}; showBulkMove=false; selIds=emptySet(); selMode=false } catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.makeText(ctx,"Could not update reading shelf.",Toast.LENGTH_LONG).show() } finally { bulkSaving=false } } }, modifier=Modifier.fillMaxWidth()) { Text(label) }
        }
    } }, confirmButton={ TextButton(enabled=!bulkSaving,onClick={showBulkMove=false}){Text("Cancel")} })
} }
showBulkShelves.let { if (it) {
    AlertDialog(onDismissRequest={ if (!bulkSaving) showBulkShelves=false }, title={Text("Custom shelves")}, text={
        Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())) {
            if (customShelves.isEmpty()) {
                Text("Create a custom shelf first.")
            } else {
                Text("Add the ${selIds.size} selected books to a shelf. Books can belong to more than one custom shelf.", style=MaterialTheme.typography.bodySmall)
                customShelves.forEach { shelf -> Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                    Text(shelf.name, modifier=Modifier.weight(1f))
                    TextButton(enabled=!bulkSaving,onClick={ val ids=selIds.toList(); bulkSaving=true; scp.launch { try { withContext(Dispatchers.IO) { dao.addBooksToCustomShelf(shelf.id, ids) }; Toast.makeText(ctx,"Added to ${shelf.name}.",Toast.LENGTH_SHORT).show() } catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.makeText(ctx,"Could not update ${shelf.name}.",Toast.LENGTH_LONG).show() } finally { bulkSaving=false } } }) { Text("Add") }
                    if (selectedCustomId == shelf.id) TextButton(enabled=!bulkSaving,onClick={ val ids=selIds.toList(); bulkSaving=true; scp.launch { try { withContext(Dispatchers.IO) { dao.removeBooksFromCustomShelf(shelf.id, ids) }; showBulkShelves=false; selIds=emptySet(); selMode=false } catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.makeText(ctx,"Could not remove books from ${shelf.name}.",Toast.LENGTH_LONG).show() } finally { bulkSaving=false } } }) { Text("Remove") }
                } }
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.End) {
                TextButton(enabled=!bulkSaving, onClick={ showBulkShelves=false }) { Text("Done") }
            }
        }
    }, confirmButton={})
} }
bulkFavoriteAction?.let { add ->
    AlertDialog(onDismissRequest={ if (!bulkSaving) bulkFavoriteAction=null },
        title={Text(if (add) "Add to favorites" else "Remove from favorites")},
        text={Text(if (add) "Add all ${selIds.size} selected books to Favorites?" else "Remove all ${selIds.size} selected books from Favorites?")},
        confirmButton={
            TextButton(enabled=!bulkSaving,onClick={ val ids=selIds.toList(); bulkSaving=true; scp.launch { try { withContext(Dispatchers.IO){dao.setFavoriteForIds(ids, add)}; bulkFavoriteAction=null; selIds=emptySet(); selMode=false } catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.makeText(ctx,"Could not update favorites.",Toast.LENGTH_LONG).show() } finally { bulkSaving=false } } }) {Text(if (add) "Add" else "Remove")}
        },
        dismissButton={ TextButton(enabled=!bulkSaving,onClick={bulkFavoriteAction=null}) {Text("Cancel")} })
}
if (bulkConversionFailures.isNotEmpty()) {
    AlertDialog(onDismissRequest={ if (!converting) bulkConversionFailures=emptyList() },
        title={Text("${bulkConversionFailures.size} conversion${if (bulkConversionFailures.size == 1) "" else "s"} failed")},
        text={ Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())) {
            Text("Original files were kept. Retry the failed books or close this report.")
            bulkConversionFailures.forEach { failure ->
                Text(failure.book.fileName, fontWeight=FontWeight.Bold, modifier=Modifier.padding(top=8.dp))
                Text(failure.reason, style=MaterialTheme.typography.bodySmall)
            }
        } },
        confirmButton={ TextButton(enabled=!converting, onClick={ convertBooks(bulkConversionFailures.map { it.book }, false) }) { Text(if (converting) "Converting…" else "Retry failed") } },
        dismissButton={ TextButton(enabled=!converting, onClick={bulkConversionFailures=emptyList()}) { Text("Close") } })
}
showBulkShareConfirm.let { if (it) {
    AlertDialog(onDismissRequest={if (!preparingBulkShare) showBulkShareConfirm=false}, title={Text("Share ${selIds.size} books?")}, text={Text("The selected book files will be attached to a share request.")}, confirmButton={
        TextButton(enabled=!preparingBulkShare, onClick={
            if (!preparingBulkShare) {
                preparingBulkShare=true
                val ids = selIds.toList()
                scp.launch {
                    try {
                        val intent = withContext(Dispatchers.IO) {
                            val books = dao.getByIds(ids)
                            check(books.isNotEmpty() && books.size == ids.size) { "Some selected books are no longer in the library." }
                            FileOpener.prepareShareIntent(ctx, books)
                        }
                        ctx.startActivity(intent)
                        showBulkShareConfirm=false
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { Toast.makeText(ctx,"Could not prepare sharing: ${e.localizedMessage ?: "unknown error"}",Toast.LENGTH_LONG).show() }
                    finally { preparingBulkShare=false }
                }
            }
        }) {Text(if (preparingBulkShare) "Preparing…" else "Share")}
    }, dismissButton={TextButton(enabled=!preparingBulkShare,onClick={showBulkShareConfirm=false}){Text("Cancel")}})
} }
if (showShelfShareConfirm) {
    val count = shelfShareIds.size
    val shelfLabel = shelfShareName.ifBlank { "Shelf" }
    val zipName = BookBundle.zipName(shelfLabel)
    AlertDialog(
        onDismissRequest = { if (!preparingShelfShare) { showShelfShareConfirm = false; shelfShareIds = emptyList() } },
        title = { Text("Share shelf as ZIP?") },
        text = {
            Text(
                (if (count == 1) "1 book on \"$shelfLabel\""
                else "All $count books on \"$shelfLabel\"") +
                    " will be packed into one ZIP archive named \"$zipName\". Edited books and annotated PDFs are included with those changes; originals stay untouched."
            )
        },
        confirmButton = {
            TextButton(enabled = !preparingShelfShare && count > 0, onClick = {
                if (!preparingShelfShare) {
                    preparingShelfShare = true
                    val ids = shelfShareIds
                    scp.launch {
                        try {
                            val intent = withContext(Dispatchers.IO) {
                                val books = dao.getByIds(ids)
                                check(books.isNotEmpty() && books.size == ids.size) { "Some books on this shelf are no longer in the library." }
                                FileOpener.prepareShelfZipShareIntent(ctx, shelfLabel, books)
                            }
                            ctx.startActivity(intent)
                            showShelfShareConfirm = false
                            shelfShareIds = emptyList()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { Toast.makeText(ctx, "Could not prepare the shelf ZIP: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show() }
                        finally { preparingShelfShare = false }
                    }
                }
            }) { Text(if (preparingShelfShare) "Preparing…" else "Share ZIP") }
        },
        dismissButton = { TextButton(enabled = !preparingShelfShare, onClick = { showShelfShareConfirm = false; shelfShareIds = emptyList() }) { Text("Cancel") } }
    )
}
bulkRemoveConfirm.let { if (it) {
    AlertDialog(
        onDismissRequest={ if (!removingSelected) bulkRemoveConfirm=false },
        title={Text("Remove ${selIds.size} books from the library?")},
        text={Text("This removes their library entries, not the ebook files. Books in the reading journal keep their journal page, cover, rating, notes, thoughts, opinions and quotes. Other reading progress, edits, favorites, shelf membership and saved quotes for these entries are removed too. You can restore them later in Settings, under Removed books.")},
        confirmButton={
            TextButton(enabled=!removingSelected, onClick={
                if (!removingSelected) {
                    removingSelected=true
                    val ids = selIds.toList()
                    scp.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                val books = dao.getByIds(ids)
                                check(books.isNotEmpty() && books.size == ids.size) { "Some selected books are no longer in the library." }
                                val now = System.currentTimeMillis()
                                books.filter { it.inJournal }.forEach { book ->
                                    AppFiles.preserveJournalCover(ctx, book)?.let { dao.setCoverPath(book.id, it) }
                                }
                                dao.removeBooks(
                                    books.map { RemovedBook(it.uriString, bookIdentity(it.uriString), it.fileName, now) },
                                    ids
                                )
                            }
                            bulkRemoveConfirm=false
                            selIds=emptySet(); selMode=false
                            Toast.makeText(ctx, "Removed ${ids.size} ${if (ids.size == 1) "book" else "books"} from the library.", Toast.LENGTH_LONG).show()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { Toast.makeText(ctx,"Could not remove the selected books: ${e.localizedMessage ?: "unknown error"}",Toast.LENGTH_LONG).show() }
                        finally { removingSelected=false }
                    }
                }
            }) { Text(if (removingSelected) "Removing…" else "Remove", color=MaterialTheme.colorScheme.error) }
        },
        dismissButton={ TextButton(enabled=!removingSelected,onClick={bulkRemoveConfirm=false}){Text("Cancel")} }
    )
} }
membershipBook?.let { book ->
    val shelfIds by remember(book.id) { dao.observeShelfIdsForBook(book.id) }.collectAsState(initial = null)
    CustomShelfMembershipDialog(shelves = customShelves, shelfIds = shelfIds?.toSet() ?: emptySet(), saving = customSaving || shelfIds == null,
        onDismiss = { if (!customSaving) membershipBook = null }, onChange = { shelf, checked ->
            if (!customSaving) {
                customSaving = true
                scp.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (checked) dao.addBookToCustomShelf(CustomShelfBook(shelf.id, book.id))
                            else dao.removeBookFromCustomShelf(shelf.id, book.id)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { Toast.makeText(ctx, "Could not update shelf: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show() }
                    finally { customSaving = false }
                }
            }
        })
}
edtB?.let { b -> MetadataEditorBottomSheet(b, {edtB=null}, {r -> runSave(b,r)}) }
}
