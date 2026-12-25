package com.example.myebookapp

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which kind of link the Article → EPUB screen was opened for. */
internal enum class ArticleInputMode { AUTO, ARTICLE, FEED }

/**
 * Article → EPUB: paste one link (or share it into LivreCat) and fetch that
 * page or feed as a book. Opt-in in Settings; while it is off nothing here is
 * reachable and no network request is made. Every fetch is started by a tap.
 */
@Composable
internal fun ArticleToEpubDialog(
    initialUrl: String = "",
    mode: ArticleInputMode = ArticleInputMode.AUTO,
    onDismiss: () -> Unit,
    onCreated: (List<BookEntity>, String?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dialogTitle = when (mode) {
        ArticleInputMode.FEED -> "RSS feed"
        ArticleInputMode.ARTICLE -> "Article import"
        ArticleInputMode.AUTO -> "Article to EPUB"
    }
    val introText = when (mode) {
        ArticleInputMode.FEED ->
            "Paste an RSS or Atom feed link. LivreCat reads the feed and lets you fetch its latest articles as one book or separate books, saved to read offline."
        ArticleInputMode.ARTICLE ->
            "Paste a link to a Wikipedia page, an article or a recipe page. Only the address you ask for is fetched, and the result is saved as a book you can read offline."
        ArticleInputMode.AUTO ->
            "Paste a link to a Wikipedia page, an article, a recipe page or an RSS/Atom feed. " +
                "Only the address you ask for is fetched, and the result is saved as a book you can read offline."
    }
    var url by remember { mutableStateOf(initialUrl) }
    var recipes by remember { mutableStateOf(ArticleRecipeStore.load(context)) }
    var loading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf<ArticleBook?>(null) }
    var feedPreview by remember { mutableStateOf<Pair<ParsedFeed, String>?>(null) }
    var feedCountText by remember { mutableStateOf("5") }
    var feedSeparate by remember { mutableStateOf(false) }
    var skipSeen by remember { mutableStateOf(true) }
    var showRecipes by remember { mutableStateOf(false) }
    var editingRecipe by remember { mutableStateOf<ArticleRecipe?>(null) }
    var showRecipeEditor by remember { mutableStateOf(false) }

    fun resetPreview() {
        page = null
        feedPreview = null
        error = null
    }

    fun probeUrl() {
        if (loading || saving) return
        if (url.trim().isEmpty()) {
            error = "Paste a link first."
            return
        }
        resetPreview()
        loading = true
        status = "Fetching…"
        val requested = url.trim()
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { ArticleFetcher.probe(requested, recipes) }
            }
            loading = false
            status = null
            result.onSuccess { probed ->
                when (probed) {
                    is ArticleProbe.Page -> {
                        if (mode == ArticleInputMode.FEED) {
                            error = "That link is a web page, not an RSS or Atom feed. Use Article import to save one article."
                        } else {
                            page = probed.book
                        }
                    }
                    is ArticleProbe.Feed -> {
                        if (mode == ArticleInputMode.ARTICLE) {
                            error = "That link is an RSS or Atom feed. Use RSS feed from the menu to fetch its latest articles."
                        } else {
                            feedPreview = probed.feed to probed.feedUrl
                        }
                    }
                }
            }.onFailure {
                error = it.localizedMessage ?: "Could not fetch that address."
            }
        }
    }

    fun savePage() {
        val book = page ?: return
        if (saving || loading) return
        saving = true
        error = null
        status = "Saving to library…"
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { ArticleFetcher.saveBooks(context, listOf(book)) }
            }
            saving = false
            status = null
            result.onSuccess { onCreated(it, null) }
                .onFailure { error = it.localizedMessage ?: "Could not save the book." }
        }
    }

    fun saveFeed() {
        val preview = feedPreview ?: return
        if (saving || loading) return
        val parsed = preview.first
        val feedUrl = preview.second
        val count = feedCountText.trim().toIntOrNull()?.coerceIn(1, 20)
        if (count == null) {
            error = "Choose how many articles to fetch (1 to 20)."
            return
        }
        saving = true
        error = null
        val seen = if (skipSeen) FeedSeenStore.seen(context, feedUrl) else emptySet()
        val items = parsed.items
            .filter { !skipSeen || !FeedSeenStore.isSeen(seen, it) }
            .take(count)
        if (items.isEmpty()) {
            saving = false
            error = "There are no new articles in this feed right now."
            return
        }
        scope.launch {
            val fetched = ArrayList<Pair<FeedItem, ArticleBook>>()
            val failures = ArrayList<String>()
            for ((index, item) in items.withIndex()) {
                status = "Fetching article ${index + 1} of ${items.size}…"
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        ArticleFetcher.fetchFeedEntry(item, feedUrl, recipes, if (feedSeparate) "images/" else "images/e${index + 1}_")
                    }
                }
                result.onSuccess { fetched += item to it }
                    .onFailure {
                        val reason = it.localizedMessage ?: "could not be read"
                        failures += "${item.title}: $reason"
                    }
            }
            if (fetched.isEmpty()) {
                saving = false
                status = null
                error = "Could not fetch any of those articles." +
                    if (failures.isNotEmpty()) "\n" + failures.take(3).joinToString("\n") else ""
                return@launch
            }
            status = "Saving to library…"
            val books = if (feedSeparate) {
                fetched.map { it.second }
            } else {
                listOf(ArticleToEpub.combineFeedIssue(parsed.title, fetched))
            }
            val result = runCatching {
                withContext(Dispatchers.IO) { ArticleFetcher.saveBooks(context, books) }
            }
            saving = false
            status = null
            result.onSuccess { entities ->
                FeedSeenStore.markSeen(
                    context,
                    feedUrl,
                    fetched.flatMap { listOf(it.first.id, it.first.link) }
                )
                val warning = if (failures.isEmpty()) null else
                    "${failures.size} ${if (failures.size == 1) "article" else "articles"} could not be fetched."
                onCreated(entities, warning)
            }.onFailure {
                error = it.localizedMessage ?: "Could not save the books."
            }
        }
    }

    fun openRecipeEditor(recipe: ArticleRecipe) {
        editingRecipe = recipe
        showRecipeEditor = true
    }

    fun saveRecipe(recipe: ArticleRecipe) {
        recipes = ArticleRecipeStore.upsert(context, recipe)
        showRecipeEditor = false
        editingRecipe = null
    }

    fun deleteRecipe(recipe: ArticleRecipe) {
        recipes = ArticleRecipeStore.delete(context, recipe.id)
    }

    Dialog(
        onDismissRequest = { if (!saving && !loading) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(enabled = !saving && !loading, onClick = onDismiss) { Text("\u2039 Back") }
                    Spacer(Modifier.weight(1f))
                    Text(dialogTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.width(64.dp))
                }
                HorizontalDivider()
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(top = 12.dp, bottom = 32.dp)
                ) {
                    Text(
                        introText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it; resetPreview() },
                        label = {
                            Text(
                                when (mode) {
                                    ArticleInputMode.FEED -> "Feed link"
                                    ArticleInputMode.ARTICLE -> "Article link"
                                    ArticleInputMode.AUTO -> "Link"
                                }
                            )
                        },
                        placeholder = {
                            Text(
                                if (mode == ArticleInputMode.FEED) "https://example.com/feed.xml" else "https://…"
                            )
                        },
                        singleLine = true,
                        enabled = !loading && !saving,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val matchingRecipe = remember(url, recipes, mode) {
                        if (mode == ArticleInputMode.FEED) null
                        else runCatching { ArticleToEpub.findRecipe(ArticleToEpub.normalizeUrl(url), recipes) }.getOrNull()
                    }
                    if (matchingRecipe != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Using recipe: ${matchingRecipe.name}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !loading && !saving, onClick = { probeUrl() }) {
                            Text(
                                when {
                                    loading -> "Fetching…"
                                    mode == ArticleInputMode.FEED -> "Fetch feed"
                                    else -> "Fetch link"
                                }
                            )
                        }
                        if (page != null || feedPreview != null) {
                            TextButton(enabled = !loading && !saving, onClick = { resetPreview() }) {
                                Text("Clear preview")
                            }
                        }
                    }
                    status?.let { message ->
                        Spacer(Modifier.height(10.dp))
                        Text(message, style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    error?.let { message ->
                        Spacer(Modifier.height(10.dp))
                        Text(
                            message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }

                    page?.let { book ->
                        Spacer(Modifier.height(14.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            )
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "by ${book.author}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${book.chapters.size} ${if (book.chapters.size == 1) "chapter" else "chapters"}" +
                                        if (book.resources.isNotEmpty()) " · ${book.resources.size} ${if (book.resources.size == 1) "image" else "images"}" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(4.dp))
                                book.chapters.take(4).forEach { chapter ->
                                    Text("• ${chapter.title}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                }
                                if (book.chapters.size > 4) {
                                    Text(
                                        "…and ${book.chapters.size - 4} more",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                Button(onClick = { savePage() }, enabled = !saving && !loading, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (saving) "Saving…" else "Add to library")
                                }
                            }
                        }
                    }

                    feedPreview?.let { (parsed, feedUrl) ->
                        Spacer(Modifier.height(14.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            )
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(parsed.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (parsed.siteUrl.isNotBlank()) parsed.siteUrl else feedUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                                val seen = remember(feedUrl, skipSeen) {
                                    if (skipSeen) FeedSeenStore.seen(context, feedUrl) else emptySet()
                                }
                                val remaining = parsed.items.count { !skipSeen || !FeedSeenStore.isSeen(seen, it) }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${parsed.items.size} ${if (parsed.items.size == 1) "article" else "articles"} in the feed" +
                                        if (skipSeen) " · $remaining not saved yet" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = feedCountText,
                                    onValueChange = { value ->
                                        feedCountText = value.filter { it.isDigit() }.take(2)
                                    },
                                    label = { Text("How many latest articles (1–20)") },
                                    singleLine = true,
                                    enabled = !saving,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Save as separate books", style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "Off: one book with every fetched article as a chapter.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(checked = feedSeparate, onCheckedChange = { feedSeparate = it }, enabled = !saving)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Skip articles already saved from this feed", style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "Remembered by feed ID and link, so a second fetch only adds new ones.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(checked = skipSeen, onCheckedChange = { skipSeen = it }, enabled = !saving)
                                }
                                if (parsed.items.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    parsed.items.take(5).forEach { item ->
                                        val already = skipSeen && FeedSeenStore.isSeen(seen, item)
                                        Text(
                                            (if (already) "✓ " else "• ") + item.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (already) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1
                                        )
                                    }
                                    if (parsed.items.size > 5) {
                                        Text(
                                            "…and ${parsed.items.size - 5} more in the feed",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Button(onClick = { saveFeed() }, enabled = !saving && !loading, modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        when {
                                            saving -> "Fetching…"
                                            feedSeparate -> "Fetch and add ${minOf(remaining.coerceAtLeast(1), feedCountText.toIntOrNull() ?: 5)} as separate books"
                                            else -> "Fetch and add as one book"
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (mode != ArticleInputMode.FEED) {
                        Spacer(Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Site recipes (${recipes.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Selectors only — no scripts. A recipe nudges extraction for a site whose article text is hard to find.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { showRecipes = !showRecipes }) {
                                Text(if (showRecipes) "Hide" else "Show")
                            }
                        }
                        if (showRecipes) {
                            recipes.forEach { recipe ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(recipe.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(
                                            recipe.urlPattern,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                    TextButton(enabled = !saving && !loading, onClick = { openRecipeEditor(recipe) }) { Text("Edit") }
                                    TextButton(enabled = !saving && !loading, onClick = { deleteRecipe(recipe) }) { Text("Delete") }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            OutlinedButton(
                                enabled = !saving && !loading,
                                onClick = {
                                    editingRecipe = ArticleRecipe(
                                        id = "",
                                        name = "",
                                        urlPattern = "",
                                        bodySelector = "article"
                                    )
                                    showRecipeEditor = true
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("+ Add recipe") }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Boundaries: one link or one feed at a time, started by you. No crawling, no login, paywall or anti-bot bypass. " +
                            "Turn Article → EPUB off again in Settings → Additional features to hide it and stop all requests.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showRecipeEditor) {
        RecipeEditorDialog(
            recipe = editingRecipe ?: ArticleRecipe("", "", "", bodySelector = "article"),
            onDismiss = { showRecipeEditor = false; editingRecipe = null },
            onSave = { saveRecipe(it) }
        )
    }
}

@Composable
private fun RecipeEditorDialog(
    recipe: ArticleRecipe,
    onDismiss: () -> Unit,
    onSave: (ArticleRecipe) -> Unit
) {
    var name by remember { mutableStateOf(recipe.name) }
    var pattern by remember { mutableStateOf(recipe.urlPattern) }
    var titleSelector by remember { mutableStateOf(recipe.titleSelector) }
    var authorSelector by remember { mutableStateOf(recipe.authorSelector) }
    var dateSelector by remember { mutableStateOf(recipe.dateSelector) }
    var bodySelector by remember { mutableStateOf(recipe.bodySelector) }
    var removeSelectors by remember { mutableStateOf(recipe.removeSelectors) }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) { Text("‹ Back") }
                    Spacer(Modifier.weight(1f))
                    Text("Site recipe", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.width(64.dp))
                }
                HorizontalDivider()
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(top = 12.dp, bottom = 32.dp)
                ) {
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        "A recipe is plain CSS selectors saved on this phone for one site. It never runs code. " +
                            "The article text selector is required; everything else falls back to the page's own metadata.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; error = null },
                        label = { Text("Recipe name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pattern,
                        onValueChange = { pattern = it; error = null },
                        label = { Text("URL pattern") },
                        placeholder = { Text("https://example.com/blog/*") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Use * as a wildcard. Without a wildcard the pattern matches that address and anything under it.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = bodySelector,
                        onValueChange = { bodySelector = it; error = null },
                        label = { Text("Article text selector (required)") },
                        placeholder = { Text("article .entry-content") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = titleSelector,
                        onValueChange = { titleSelector = it; error = null },
                        label = { Text("Title selector (optional)") },
                        placeholder = { Text("h1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = authorSelector,
                        onValueChange = { authorSelector = it; error = null },
                        label = { Text("Author selector (optional)") },
                        placeholder = { Text(".author") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = dateSelector,
                        onValueChange = { dateSelector = it; error = null },
                        label = { Text("Date selector (optional)") },
                        placeholder = { Text("time") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = removeSelectors,
                        onValueChange = { removeSelectors = it; error = null },
                        label = { Text("Cleanup selectors (one per line, optional)") },
                        placeholder = { Text(".newsletter\n.share-buttons") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            val candidate = recipe.copy(
                                name = name.trim(),
                                urlPattern = pattern.trim(),
                                titleSelector = titleSelector.trim(),
                                authorSelector = authorSelector.trim(),
                                dateSelector = dateSelector.trim(),
                                bodySelector = bodySelector.trim(),
                                removeSelectors = removeSelectors.trim()
                            )
                            val problem = ArticleToEpub.validateRecipe(candidate)
                            if (problem != null) error = problem else onSave(candidate)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Save recipe") }
                }
            }
        }
    }
}
