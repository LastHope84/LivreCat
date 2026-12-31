package com.example.myebookapp

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private enum class JournalView { PAGES, GRID }

/**
 * A reading journal laid out like a little book of its own: each book you add
 * sits on a page with its cover, a star rating, room for notes, personal
 * thoughts and opinions, and the passages saved for it. Swiping turns the page; Grid picks a cover to jump to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingJournalScreen(
    dao: BookDao,
    onClose: () -> Unit,
    onOpenBook: (BookEntity) -> Unit,
    onOpenQuote: (BookEntity, QuoteEntity) -> Unit,
    onAddBooks: () -> Unit,
    initialBookId: Long? = null
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val visibilityPrefs = remember { ctx.getSharedPreferences("library_visibility", Context.MODE_PRIVATE) }
    val showConverted = remember { visibilityPrefs.getBoolean("show_converted_originals", false) }
    val books by remember(showConverted) { dao.observeJournalBooks(showConverted) }.collectAsState(initial = emptyList())
    var view by remember { mutableStateOf(JournalView.PAGES) }
    var pendingJump by remember { mutableStateOf<Int?>(null) }
    var startApplied by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    val pagerState = rememberPagerState { books.size }

    LaunchedEffect(books, initialBookId, startApplied) {
        if (!startApplied && books.isNotEmpty()) {
            initialBookId?.let { id ->
                val index = books.indexOfFirst { it.id == id }
                if (index > 0) pendingJump = index
            }
            startApplied = true
        }
    }
    LaunchedEffect(view, pendingJump, books.size) {
        val target = pendingJump
        if (view == JournalView.PAGES && target != null && books.isNotEmpty()) {
            pagerState.scrollToPage(target.coerceIn(0, books.lastIndex))
            pendingJump = null
        }
    }
    BackHandler { onClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Reading journal",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1
                    )
                },
                navigationIcon = { TextButton(onClick = onClose) { Text("Back") } },
                actions = {
                    TextButton(onClick = onAddBooks) { Text("+ Add") }
                    if (books.isNotEmpty()) {
                        Box {
                            TextButton(
                                enabled = !exporting,
                                onClick = { showExportMenu = true }
                            ) { Text(if (exporting) "Preparing…" else "Export") }
                            DropdownMenu(expanded = showExportMenu, onDismissRequest = { showExportMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("CSV · for the data") },
                                    onClick = {
                                        showExportMenu = false
                                        exporting = true
                                        scope.launch {
                                            try {
                                                JournalExport.shareCsv(ctx, dao)
                                            } catch (e: Exception) {
                                                Toast.makeText(ctx, "Could not export CSV: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
                                            } finally {
                                                exporting = false
                                            }
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("PDF · cream paper (keepsake)") },
                                    onClick = {
                                        showExportMenu = false
                                        exporting = true
                                        scope.launch {
                                            try {
                                                JournalExport.sharePdf(ctx, dao, darkPaper = false)
                                            } catch (e: Exception) {
                                                Toast.makeText(ctx, "Could not export PDF: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
                                            } finally {
                                                exporting = false
                                            }
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("PDF · dark paper (keepsake)") },
                                    onClick = {
                                        showExportMenu = false
                                        exporting = true
                                        scope.launch {
                                            try {
                                                JournalExport.sharePdf(ctx, dao, darkPaper = true)
                                            } catch (e: Exception) {
                                                Toast.makeText(ctx, "Could not export PDF: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
                                            } finally {
                                                exporting = false
                                            }
                                        }
                                    }
                                )
                            }
                        }
                        TextButton(onClick = {
                            view = if (view == JournalView.PAGES) JournalView.GRID else JournalView.PAGES
                        }) { Text(if (view == JournalView.PAGES) "Covers" else "Pages") }
                    }
                }
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (books.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Your reading journal is waiting", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Tap + Add above and pick a book from your library; it gets a page here for its cover, a star rating, your notes, thoughts and favorite quotes.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onAddBooks) { Text("Add books") }
                }
            } else when (view) {
                JournalView.PAGES -> JournalPages(
                    books = books,
                    pagerState = pagerState,
                    dao = dao,
                    scope = scope,
                    onOpenBook = onOpenBook,
                    onOpenQuote = onOpenQuote
                )
                JournalView.GRID -> JournalGrid(
                    books = books,
                    onPick = { index ->
                        pendingJump = index
                        view = JournalView.PAGES
                    }
                )
            }
        }
    }
}

@Composable
private fun JournalPages(
    books: List<BookEntity>,
    pagerState: PagerState,
    dao: BookDao,
    scope: CoroutineScope,
    onOpenBook: (BookEntity) -> Unit,
    onOpenQuote: (BookEntity, QuoteEntity) -> Unit
) {
    val ctx = LocalContext.current
    LaunchedEffect(books.size) {
        if (books.isNotEmpty() && pagerState.currentPage > books.lastIndex) {
            pagerState.scrollToPage(books.lastIndex)
        }
    }
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize().padding(bottom = 38.dp)
        ) { page ->
            val book = books.getOrNull(page) ?: return@HorizontalPager
            key(book.id) {
                JournalPage(
                    book = book,
                    dao = dao,
                    scope = scope,
                    onOpenBook = { onOpenBook(book) },
                    onOpenQuote = { quote -> onOpenQuote(book, quote) },
                    onRemove = {
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    if (book.journalOnly) {
                                        // The book file is already gone; removing the journal page removes it entirely.
                                        val cover = book.coverPath
                                        val exportCover = book.exportCoverPath
                                        dao.deleteById(book.id)
                                        if (!cover.isNullOrBlank() && dao.countCoverReferences(cover) == 0) {
                                            runCatching { File(cover).delete() }
                                        }
                                        exportCover?.let { runCatching { File(it).delete() } }
                                    } else {
                                        dao.setInJournal(book.id, false)
                                    }
                                }
                                Toast.makeText(ctx, "Removed from reading journal.", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(ctx, "Could not remove from the journal: ${e.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                )
            }
        }
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.secondaryContainer,
            tonalElevation = 2.dp
        ) {
            Text(
                "${pagerState.currentPage + 1} of ${books.size}  ·  swipe to turn the page",
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun JournalGrid(books: List<BookEntity>, onPick: (Int) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 108.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(books, key = { _, book -> book.id }) { index, book ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .clickable { onPick(index) }
                    .padding(2.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shadowElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth().aspectRatio(0.68f)
                ) {
                    BookCover(book, Modifier.fillMaxSize())
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    book.title,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (book.rating > 0) {
                    Text(
                        "★".repeat(book.rating),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFD97706)
                    )
                } else {
                    Text(
                        "Not rated",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun BookCover(book: BookEntity, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val ctx = LocalContext.current
    if (!book.coverPath.isNullOrBlank()) {
        val coverRequest = remember(book.coverPath) {
            ImageRequest.Builder(ctx).data(File(book.coverPath)).crossfade(true).build()
        }
        AsyncImage(
            model = coverRequest,
            contentDescription = null,
            contentScale = contentScale,
            modifier = modifier
        )
    } else {
        Column(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(book.title, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
            Text(book.author, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal fun journalStatusLabel(book: BookEntity): String {
    val pct = displayedProgressPercent(book)
    return when (book.readingStatus) {
        "FINISHED" -> "Finished reading"
        "READING" -> if (pct > 0) "Reading · $pct%" else "Reading"
        "TBR" -> "To read"
        else -> if (pct > 0) "In progress · $pct%" else "Unclassified"
    }
}

@Composable
private fun JournalPage(
    book: BookEntity,
    dao: BookDao,
    scope: CoroutineScope,
    onOpenBook: () -> Unit,
    onOpenQuote: (QuoteEntity) -> Unit,
    onRemove: () -> Unit
) {
    val quotes by remember(book.id) { dao.observeQuotes(book.id) }.collectAsState(initial = emptyList())
    var notes by remember(book.id) { mutableStateOf(book.journalNotes.orEmpty()) }
    var saveJob by remember(book.id) { mutableStateOf<Job?>(null) }
    var opinion by remember(book.id) { mutableStateOf(book.journalOpinion.orEmpty()) }
    var opinionSaveJob by remember(book.id) { mutableStateOf<Job?>(null) }
    var rating by remember(book.id) { mutableStateOf(book.rating) }
    val ratingLock = remember(book.id) { Mutex() }
    var showAddQuote by remember(book.id) { mutableStateOf(false) }
    var addQuoteText by remember(book.id) { mutableStateOf("") }
    var quoteToDelete by remember(book.id) { mutableStateOf<QuoteEntity?>(null) }
    var confirmRemove by remember(book.id) { mutableStateOf(false) }

    LaunchedEffect(book.rating) { rating = book.rating }

    fun updateNotes(text: String) {
        notes = text
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(500)
            withContext(Dispatchers.IO) { dao.setJournalNotes(book.id, text.trim().ifEmpty { null }) }
        }
    }

    fun updateOpinion(text: String) {
        opinion = text
        opinionSaveJob?.cancel()
        opinionSaveJob = scope.launch {
            delay(500)
            withContext(Dispatchers.IO) { dao.setJournalOpinion(book.id, text.trim().ifEmpty { null }) }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        shadowElevation = 4.dp
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                shadowElevation = 10.dp,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.width(150.dp).height(220.dp)
            ) {
                BookCover(book, Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(14.dp))
            Text(
                book.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                book.author,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Text(
                journalStatusLabel(book),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                (1..5).forEach { star ->
                    Text(
                        if (star <= rating) "★" else "☆",
                        fontSize = 30.sp,
                        color = if (star <= rating) Color(0xFFD97706) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .semantics { contentDescription = "Rate $star out of 5 stars" }
                            .clickable {
                                val next = if (rating == star) 0 else star
                                rating = next
                                scope.launch {
                                    ratingLock.withLock {
                                        withContext(Dispatchers.IO) { dao.setJournalRating(book.id, next) }
                                    }
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                if (rating > 0) "$rating of 5 stars · tap the same star to clear" else "Tap a star to rate this book",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))

            Column(Modifier.fillMaxWidth()) {
                Text("Notes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = notes,
                    onValueChange = ::updateNotes,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                    placeholder = { Text("What did this book leave with you?") },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(16.dp))

                Text("Thoughts & opinions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = opinion,
                    onValueChange = ::updateOpinion,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                    placeholder = { Text("What did you think? Your reactions and opinions") },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(16.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Favorite quotes",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { addQuoteText = ""; showAddQuote = true }) { Text("+ Add") }
                }
                if (quotes.isEmpty()) {
                    Text(
                        "Passages you highlight in the reader will gather here, or add a line you love by hand.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    quotes.forEach { quote ->
                        QuoteCard(
                            quote = quote,
                            onOpen = if (book.journalOnly) null else ({ onOpenQuote(quote) }),
                            onDelete = { quoteToDelete = quote }
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            if (book.journalOnly) {
                Text(
                    "The book file is no longer in your library. This journal page keeps its cover and everything you wrote.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                OutlinedButton(onClick = onOpenBook, modifier = Modifier.fillMaxWidth()) { Text("Open book") }
            }
            TextButton(
                onClick = { confirmRemove = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Remove from journal", color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(6.dp))
        }
    }

    if (showAddQuote) {
        AlertDialog(
            onDismissRequest = { showAddQuote = false },
            title = { Text("Add a favorite quote") },
            text = {
                OutlinedTextField(
                    value = addQuoteText,
                    onValueChange = { addQuoteText = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
                    placeholder = { Text("Type a line you want to keep") },
                    textStyle = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    enabled = addQuoteText.isNotBlank(),
                    onClick = {
                        val text = addQuoteText.trim()
                        if (text.isNotEmpty()) {
                            scope.launch(Dispatchers.IO) { dao.insertQuote(QuoteEntity(bookId = book.id, text = text)) }
                        }
                        showAddQuote = false
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddQuote = false }) { Text("Cancel") } }
        )
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(if (book.journalOnly) "Remove this journal page?" else "Remove from journal?") },
            text = {
                Text(
                    if (book.journalOnly) {
                        "This page is no longer tied to a book file. Removing it deletes its cover, rating, notes, thoughts, opinions and quotes."
                    } else {
                        "\"${book.title}\" will leave your journal. Your rating, notes, thoughts and quotes are kept, and the book stays in your library."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        onRemove()
                    }
                ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } }
        )
    }

    quoteToDelete?.let { quote ->
        AlertDialog(
            onDismissRequest = { quoteToDelete = null },
            title = { Text("Remove this quote?") },
            text = { Text("It will be removed from the journal and from the book's saved highlights.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch(Dispatchers.IO) { dao.deleteQuote(quote.id) }
                    quoteToDelete = null
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { quoteToDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun QuoteCard(quote: QuoteEntity, onOpen: (() -> Unit)?, onDelete: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f))
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                "\u201C${quote.text}\u201D",
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = FontStyle.Italic,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis
            )
            if (!quote.note.isNullOrBlank()) {
                Text(
                    "Note: ${quote.note}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onOpen != null) {
                    TextButton(onClick = onOpen) {
                        Text(if (quote.locatorJson != null || quote.pageIndex != null) "Open passage" else "Open book")
                    }
                }
                TextButton(onClick = onDelete) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}