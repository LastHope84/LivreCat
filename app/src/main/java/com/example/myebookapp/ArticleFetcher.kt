package com.example.myebookapp

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream

/** What a pasted address turned out to be. */
internal sealed class ArticleProbe {
    data class Page(val book: ArticleBook) : ArticleProbe()
    data class Feed(val feed: ParsedFeed, val feedUrl: String) : ArticleProbe()
}

/** Local declarative recipes stored as a small JSON file in app storage. */
internal object ArticleRecipeStore {
    private const val FILE_NAME = "article_recipes.json"

    fun load(context: Context): List<ArticleRecipe> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.isFile) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val name = obj.optString("name").trim()
                val pattern = obj.optString("urlPattern").trim()
                val body = obj.optString("bodySelector").trim()
                if (name.isBlank() || pattern.isBlank() || body.isBlank()) return@mapNotNull null
                ArticleRecipe(
                    id = obj.optString("id").ifBlank { name },
                    name = name,
                    urlPattern = pattern,
                    titleSelector = obj.optString("titleSelector"),
                    authorSelector = obj.optString("authorSelector"),
                    dateSelector = obj.optString("dateSelector"),
                    bodySelector = body,
                    removeSelectors = obj.optString("removeSelectors")
                )
            }
        }.getOrElse { emptyList() }
    }

    fun saveAll(context: Context, recipes: List<ArticleRecipe>) {
        val array = JSONArray()
        recipes.forEach { recipe ->
            array.put(JSONObject().apply {
                put("id", recipe.id)
                put("name", recipe.name)
                put("urlPattern", recipe.urlPattern)
                put("titleSelector", recipe.titleSelector)
                put("authorSelector", recipe.authorSelector)
                put("dateSelector", recipe.dateSelector)
                put("bodySelector", recipe.bodySelector)
                put("removeSelectors", recipe.removeSelectors)
            })
        }
        File(context.filesDir, FILE_NAME).writeText(array.toString(2), Charsets.UTF_8)
    }

    fun upsert(context: Context, recipe: ArticleRecipe): List<ArticleRecipe> {
        val current = load(context).toMutableList()
        val saved = recipe.copy(
            id = recipe.id.ifBlank { "r-${System.currentTimeMillis().toString(16)}-${java.util.UUID.randomUUID().toString().take(8)}" }
        )
        val index = current.indexOfFirst { it.id == saved.id }
        if (index >= 0) current[index] = saved else current += saved
        saveAll(context, current)
        return current
    }

    fun delete(context: Context, id: String): List<ArticleRecipe> {
        val current = load(context).filterNot { it.id == id }
        saveAll(context, current)
        return current
    }
}

/** Keeps the last few hundred feed entries already saved, so a second fetch can skip them. */
internal object FeedSeenStore {
    private const val PREFS = "article_feed_seen"
    private const val MAX_IDS = 500

    private fun key(feedUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(feedUrl.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
        return "seen_" + digest.joinToString("") {
            (it.toInt() and 0xFF).toString(16).padStart(2, '0')
        }.take(24)
    }

    fun seen(context: Context, feedUrl: String): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(key(feedUrl), emptySet())?.toSet() ?: emptySet()

    fun markSeen(context: Context, feedUrl: String, ids: Collection<String>) {
        val clean = ids.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return
        val all = LinkedHashSet<String>()
        all += seen(context, feedUrl)
        all += clean
        val trimmed = if (all.size > MAX_IDS) all.toList().takeLast(MAX_IDS).toSet() else all
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(key(feedUrl), trimmed).apply()
    }

    fun isSeen(seen: Set<String>, item: FeedItem): Boolean =
        item.id in seen || (item.link.isNotBlank() && item.link in seen)
}

/**
 * Fetching web pages and feeds for Article → EPUB. Every request happens only
 * after the reader presses a button: one URL or one feed at a time, no
 * crawling, no cookies, no login or paywall bypass, and no background work.
 */
internal object ArticleFetcher {
    private const val MAX_HTML_BYTES = 6 * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
    private const val MAX_IMAGES = 40
    private const val MAX_IMAGE_TOTAL_BYTES = 24 * 1024 * 1024
    private const val IMAGE_BUDGET_MS = 30_000L
    private const val MAX_REDIRECTS = 5
    private const val TIMEOUT_MS = 15_000
    private const val IMAGE_TIMEOUT_MS = 10_000
    private const val HTML_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,application/rss+xml,application/atom+xml,*/*;q=0.5"
    private const val WIKI_REMOVE = ".mw-editsection, .navbox, .vertical-navbox, .metadata, " +
        ".ambox, .mbox-small, .reference, .reflist, .catlinks, .toc, #toc, .mw-jump-link, " +
        ".noprint, .sistersitebox, .side-box, .mbox-image"

    private data class HttpResponse(val finalUrl: String, val contentType: String?, val body: ByteArray)

    /**
     * Fetches one address and returns either a ready article or a parsed feed.
     * Images for the article are downloaded into the EPUB only.
     */
    fun probe(rawUrl: String, recipes: List<ArticleRecipe>): ArticleProbe {
        val url = ArticleToEpub.normalizeUrl(rawUrl)
        val recipe = ArticleToEpub.findRecipe(url, recipes)
        val target = if (recipe == null) ArticleToEpub.wikimediaTarget(url) else null
        if (target != null) {
            val book = fetchWikimedia(target, recipe, "images/", newImageLoader())
            return ArticleProbe.Page(book)
        }
        val response = httpGet(url, HTML_ACCEPT, MAX_HTML_BYTES, TIMEOUT_MS)
        val text = decode(response.body, response.contentType)
        if (ArticleToEpub.looksLikeFeed(response.contentType, text)) {
            val feed = ArticleToEpub.parseFeed(text, response.finalUrl)
            return ArticleProbe.Feed(feed, response.finalUrl)
        }
        val type = response.contentType?.lowercase(Locale.ROOT).orEmpty()
        if (type.isNotEmpty() && "html" !in type && "xml" !in type && !text.trimStart().startsWith("<")) {
            throw ArticleException("That link is not a web page or feed (${type.substringBefore(';')}).")
        }
        val effectiveRecipe = recipe ?: ArticleToEpub.findRecipe(response.finalUrl, recipes)
        val book = ArticleToEpub.extractArticle(
            html = text,
            url = response.finalUrl,
            recipe = effectiveRecipe,
            imageFetcher = newImageLoader(),
            resourcePrefix = "images/"
        )
        return ArticleProbe.Page(book)
    }

    /**
     * Fetches one feed entry's page and turns it into an article. When the page
     * cannot be read (or its recipe no longer matches) the error is reported;
     * otherwise the feed's own text is used if it is long enough to read.
     */
    fun fetchFeedEntry(
        item: FeedItem,
        feedUrl: String,
        recipes: List<ArticleRecipe>,
        resourcePrefix: String
    ): ArticleBook {
        val link = item.link.trim()
        var pageError: ArticleException? = null
        if (link.isNotEmpty()) {
            try {
                val url = ArticleToEpub.normalizeUrl(link)
                val recipe = ArticleToEpub.findRecipe(url, recipes)
                val target = if (recipe == null) ArticleToEpub.wikimediaTarget(url) else null
                if (target != null) {
                    return fetchWikimedia(target, recipe, resourcePrefix, newImageLoader())
                }
                val response = httpGet(url, HTML_ACCEPT, MAX_HTML_BYTES, TIMEOUT_MS)
                val html = decode(response.body, response.contentType)
                if (ArticleToEpub.looksLikeFeed(response.contentType, html)) {
                    throw ArticleException("The feed entry points to another feed instead of an article.")
                }
                val effectiveRecipe = recipe ?: ArticleToEpub.findRecipe(response.finalUrl, recipes)
                return ArticleToEpub.extractArticle(
                    html = html,
                    url = response.finalUrl,
                    recipe = effectiveRecipe,
                    imageFetcher = newImageLoader(),
                    resourcePrefix = resourcePrefix
                )
            } catch (e: RecipeMismatchException) {
                throw e
            } catch (e: ArticleException) {
                pageError = e
            } catch (e: Exception) {
                pageError = ArticleException(e.localizedMessage ?: "Could not fetch that article.")
            }
        }
        if (item.contentHtml.isNotBlank()) {
            try {
                return ArticleToEpub.extractArticle(
                    html = feedWrapper(item),
                    url = link.ifBlank { feedUrl },
                    recipe = null,
                    imageFetcher = newImageLoader(),
                    titleOverride = item.title,
                    authorOverride = item.author,
                    dateOverride = item.published,
                    rootSelector = "article",
                    minTextLength = 80,
                    resourcePrefix = resourcePrefix
                )
            } catch (ignored: ArticleException) {
                // fall through to the page's error; a tiny feed blurb is not a book
            }
        }
        throw pageError ?: ArticleException(
            "Could not fetch \"${item.title}\": the feed entry has no usable link or text."
        )
    }

    private fun fetchWikimedia(
        target: WikimediaTarget,
        recipe: ArticleRecipe?,
        resourcePrefix: String,
        imageFetcher: ((String) -> ArticleImage?)?
    ): ArticleBook {
        val response = httpGet(ArticleToEpub.wikimediaApiUrl(target), "application/json", MAX_HTML_BYTES, TIMEOUT_MS)
        val json = runCatching { JSONObject(decode(response.body, response.contentType)) }.getOrNull()
            ?: throw ArticleException("${target.projectName} returned an unexpected reply. Try again in a moment.")
        json.optJSONObject("error")?.let { error ->
            val info = error.optString("info").ifBlank { "The page could not be found." }
            throw ArticleException("${target.projectName} could not fetch that page: $info")
        }
        val parse = json.optJSONObject("parse")
            ?: throw ArticleException("${target.projectName} could not fetch that page.")
        val actualTitle = parse.optString("title").trim().ifBlank { target.title }
        val html = when (val text = parse.opt("text")) {
            is String -> text
            is JSONObject -> text.optString("*")
            else -> ""
        }
        if (html.isBlank()) throw ArticleException("${target.projectName} returned an empty page.")
        val book = ArticleToEpub.extractArticle(
            html = html,
            url = target.sourceUrl,
            recipe = recipe,
            imageFetcher = imageFetcher,
            titleOverride = actualTitle,
            authorOverride = "${target.projectName} contributors",
            languageOverride = target.language,
            rootSelector = if (recipe == null) ".mw-parser-output" else null,
            extraRemoveSelectors = WIKI_REMOVE,
            resourcePrefix = resourcePrefix
        )
        return ArticleToEpub.withAttribution(book, ArticleToEpub.wikimediaAttribution(target))
    }

    private fun feedWrapper(item: FeedItem): String {
        val content = item.contentHtml.trim()
        val body = if ('<' in content) content else "<p>${escapeHtml(content)}</p>"
        return "<!doctype html><html><head><title>${escapeHtml(item.title)}</title></head>" +
            "<body><article><h1>${escapeHtml(item.title)}</h1>$body</article></body></html>"
    }

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun httpGet(
        rawUrl: String,
        accept: String,
        maxBytes: Int,
        timeoutMs: Int
    ): HttpResponse {
        var current = ArticleToEpub.normalizeUrl(rawUrl)
        var redirects = 0
        while (true) {
            val connection = try {
                URL(current).openConnection() as HttpURLConnection
            } catch (e: Exception) {
                throw ArticleException("Could not open that address. Check the link and try again.")
            }
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = "GET"
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.setRequestProperty("User-Agent", "LivreCat/2.1 (Android article reader)")
                connection.setRequestProperty("Accept", accept)
                connection.setRequestProperty("Accept-Encoding", "identity")
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isEmpty()) throw ArticleException("That address redirected without saying where.")
                    if (redirects >= MAX_REDIRECTS) throw ArticleException("That address redirected too many times.")
                    val next = runCatching { URI(current).resolve(location).toString() }.getOrNull()
                        ?: throw ArticleException("That address redirected to an invalid link.")
                    current = ArticleToEpub.normalizeUrl(next)
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    throw ArticleException(
                        when (code) {
                            401, 402, 403, 407, 429 ->
                                "This site requires a login, payment, or refused automated access (HTTP $code). " +
                                    "LivreCat does not bypass logins, paywalls or anti-bot checks."
                            else -> "The page could not be fetched (HTTP $code)."
                        }
                    )
                }
                val contentType = connection.contentType
                val encoding = connection.contentEncoding?.lowercase(Locale.ROOT).orEmpty()
                val raw = connection.inputStream
                val stream = if (encoding.contains("gzip")) GZIPInputStream(raw) else raw
                val bytes = stream.use { readLimited(it, maxBytes) }
                return HttpResponse(current, contentType, bytes)
            } catch (e: ArticleException) {
                throw e
            } catch (e: IOException) {
                throw ArticleException("Could not reach that address. Check the link and your connection.")
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun readLimited(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw ArticleException("That page is too large to convert (over ${maxBytes / (1024 * 1024)} MB).")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun decode(bytes: ByteArray, contentType: String?): String {
        if (bytes.isEmpty()) return ""
        var offset = 0
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            offset = 3
        } else if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            offset = 2
        }
        val headerCharset = Regex("(?i)charset\\s*=\\s*[\"']?([a-z0-9_\\-]+)")
            .find(contentType.orEmpty())?.groupValues?.getOrNull(1)
        val sniff = if (headerCharset == null) {
            String(bytes, offset.coerceAtMost(bytes.size), minOf(4096, bytes.size - offset), Charsets.ISO_8859_1)
        } else ""
        val metaCharset = if (headerCharset == null) {
            Regex("(?i)<meta[^>]+charset\\s*=\\s*[\"']?([a-z0-9_\\-]+)").find(sniff)
                ?.groupValues?.getOrNull(1)
        } else null
        val encoding = (headerCharset ?: metaCharset ?: "UTF-8").uppercase(Locale.ROOT)
        val charset = runCatching { Charset.forName(encoding) }.getOrDefault(Charsets.UTF_8)
        return String(bytes, offset, bytes.size - offset, charset)
    }

    private class ImageBudget {
        private var imagesLeft = MAX_IMAGES
        private var bytesLeft = MAX_IMAGE_TOTAL_BYTES
        private val deadline = System.currentTimeMillis() + IMAGE_BUDGET_MS

        @Synchronized
        fun nextTimeoutMs(): Int? {
            if (imagesLeft <= 0 || bytesLeft <= 0) return null
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0) return null
            return minOf(IMAGE_TIMEOUT_MS.toLong(), remaining).toInt().coerceAtLeast(1)
        }

        @Synchronized
        fun spend(size: Int): Boolean {
            if (imagesLeft <= 0 || size > bytesLeft) return false
            imagesLeft--
            bytesLeft -= size
            return true
        }
    }

    private fun newImageLoader(): ((String) -> ArticleImage?)? {
        val budget = ImageBudget()
        return { url ->
            val timeout = budget.nextTimeoutMs()
            if (timeout == null) {
                null
            } else {
                runCatching {
                    val response = httpGet(url, "image/webp,image/png,image/jpeg,image/gif,image/*;q=0.8", MAX_IMAGE_BYTES, timeout)
                    val type = detectImage(response.body)
                    if (type == null || !budget.spend(response.body.size)) {
                        null
                    } else {
                        ArticleImage(response.body, type.first, type.second)
                    }
                }.getOrNull()
            }
        }
    }

    private fun detectImage(bytes: ByteArray): Pair<String, String>? {
        if (bytes.size < 12) return null
        fun at(index: Int): Int = bytes[index].toInt() and 0xFF
        if (at(0) == 0xFF && at(1) == 0xD8) return "image/jpeg" to "jpg"
        if (at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47) return "image/png" to "png"
        if (at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x38) return "image/gif" to "gif"
        if (at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 &&
            at(8) == 0x57 && at(9) == 0x45 && at(10) == 0x42 && at(11) == 0x50
        ) return "image/webp" to "webp"
        return null
    }

    private fun safeStem(title: String): String = title.trim()
        .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_")
        .trim('.', ' ').take(80).ifBlank { "article" }

    /** Builds and stores each EPUB, then adds it to the library. */
    suspend fun saveBooks(context: Context, books: List<ArticleBook>): List<BookEntity> {
        if (books.isEmpty()) return emptyList()
        val dir = File(context.filesDir, "article_epubs").apply { mkdirs() }
        val dao = AppDatabase.getInstance(context).bookDao()
        val saved = ArrayList<BookEntity>()
        for (book in books) {
            require(book.chapters.isNotEmpty()) { "The article had no chapters to save." }
            val bytes = book.buildEpub()
            val stem = safeStem(book.title)
            var file = File(dir, "$stem.epub")
            var suffix = 2
            while (file.exists()) {
                file = File(dir, "${stem}_$suffix.epub")
                suffix++
            }
            file.outputStream().buffered().use { it.write(bytes) }
            runCatching { ImportCopies.save(context, file) }
            val uri = Uri.fromFile(file)
            val cover = book.coverBytes?.let { raw ->
                runCatching { BitmapFactory.decodeByteArray(raw, 0, raw.size) }.getOrNull()
            }?.let { bitmap ->
                LibraryScanner.saveWebpThumbnail(context, "${uri}|article|${System.nanoTime()}", bitmap)
            }
            val language = book.language.trim().lowercase(Locale.ROOT)
                .substringBefore('-')
                .takeIf { it.matches(Regex("[a-z]{2,8}")) } ?: "en"
            val entry = BookEntity(
                uriString = uri.toString(),
                fileName = file.name,
                format = "EPUB",
                fileSize = file.length(),
                lastModified = file.lastModified(),
                title = book.title.trim().ifBlank { "Article" },
                author = book.author.trim().ifBlank { "Unknown" },
                publishingDate = book.publishedDate.trim().take(64),
                publisher = "",
                language = language,
                coverPath = cover,
                lastLocatorJson = null,
                progressPercent = 0.0,
                lastOpenedAt = 0L,
                metadataExtracted = true
            )
            dao.clearRemoved(entry.uriString)
            dao.insertIgnore(entry)
            saved += dao.getByUri(entry.uriString) ?: entry
        }
        return saved
    }
}
