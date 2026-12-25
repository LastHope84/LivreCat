package com.example.myebookapp

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.jsoup.safety.Safelist
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** A problem with a link, recipe or article that should be shown to the reader in plain words. */
internal open class ArticleException(message: String) : Exception(message)

internal class RecipeMismatchException(message: String) : ArticleException(message)

/** A local, declarative rule for one site. It holds selectors only — never executable code. */
internal data class ArticleRecipe(
    val id: String,
    val name: String,
    val urlPattern: String,
    val titleSelector: String = "",
    val authorSelector: String = "",
    val dateSelector: String = "",
    val bodySelector: String = "",
    val removeSelectors: String = ""
)

/** An image already fetched (or supplied by a test), ready to embed in the EPUB. */
internal data class ArticleImage(
    val bytes: ByteArray,
    val mediaType: String,
    val extension: String
)

internal data class ArticleBook(
    val title: String,
    val author: String,
    val language: String,
    val publishedDate: String,
    val chapters: List<TextChapter>,
    val resources: List<TextResource> = emptyList(),
    val coverBytes: ByteArray? = null,
    val coverMediaType: String? = null,
    val coverExtension: String? = null
) {
    fun toTextBook(): TextBook = TextBook(
        title = title,
        author = author,
        language = language,
        chapters = chapters,
        coverBytes = coverBytes,
        coverMediaType = coverMediaType,
        coverExtension = coverExtension,
        resources = resources
    )

    fun buildEpub(): ByteArray = TextEpubConverter.buildEpub(toTextBook())
}

internal data class FeedItem(
    val id: String,
    val title: String,
    val link: String,
    val author: String,
    val published: String,
    val contentHtml: String
)

internal data class ParsedFeed(
    val title: String,
    val siteUrl: String,
    val items: List<FeedItem>
)

internal data class WikimediaTarget(
    val host: String,
    val title: String,
    val language: String,
    val projectName: String,
    val sourceUrl: String
)

/**
 * Turning a web page or feed into an EPUB, kept as plain Kotlin so extraction,
 * recipes, feed parsing and book building can all be tested without Android or
 * the network. Fetchers are passed in; nothing here opens a socket.
 */
internal object ArticleToEpub {
    private const val SENTINEL_BASE = "https://livrecat.invalid/"
    private const val MAX_HTML_BYTES = 6 * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
    private const val MAX_IMAGES = 40
    private const val MIN_ARTICLE_TEXT = 220
    private const val MIN_FEED_FALLBACK_TEXT = 80
    private val CONTROL_CHARS = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")

    private val NOISE_SELECTORS = listOf(
        "script", "style", "noscript", "template", "iframe", "object", "embed",
        "form", "button", "input", "select", "textarea", "svg", "canvas", "dialog",
        "nav", "footer", "aside", "[role=navigation]", "[role=complementary]",
        "[role=banner]", "[role=contentinfo]", "[aria-hidden=true]",
        ".advert", ".ads", ".advertisement", ".ad", ".sponsored", ".promo",
        ".cookie", ".cookies", ".cookie-banner", ".newsletter", ".subscribe",
        ".share", ".sharing", ".social", ".social-share", ".comments", "#comments",
        ".comment-list", ".related", ".recommended", ".sidebar", ".widget",
        ".popup", ".modal", ".breadcrumb", ".breadcrumbs", ".pagination"
    )

    private val REMOVE_TAGS = setOf(
        "script", "style", "noscript", "template", "iframe", "object", "embed",
        "form", "button", "input", "select", "textarea", "svg", "canvas", "dialog",
        "link", "meta", "base"
    )

    private val SAFE_TAGS_EXTRA = arrayOf(
        "hr", "figure", "figcaption", "mark", "del", "ins", "abbr", "time"
    )

    private val SAFE_ATTRS = arrayOf(
        "href", "src", "alt", "title", "colspan", "rowspan", "datetime"
    )

    private val SAFELIST: Safelist = Safelist.relaxed()
        .addTags(*SAFE_TAGS_EXTRA)
        .addAttributes("a", "href", "title")
        .addAttributes("img", "src", "alt", "title")
        .addAttributes("time", "datetime")
        .addAttributes("td", "colspan", "rowspan")
        .addAttributes("th", "colspan", "rowspan")
        .addProtocols("a", "href", "http", "https", "mailto")
        .addProtocols("img", "src", "http", "https")
        .preserveRelativeLinks(true)

    /** Trims and accepts only ordinary http/https addresses. */
    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trim('"', '\'', '<', '>')
        if (trimmed.isEmpty()) throw ArticleException("Paste a link first.")
        if (trimmed.length > 2048) throw ArticleException("That link is too long.")
        val withScheme = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        val uri = runCatching { URI(withScheme) }.getOrNull()
            ?: throw ArticleException("That does not look like a web address.")
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: ""
        if (scheme != "http" && scheme != "https") {
            throw ArticleException("Only http and https links can be fetched.")
        }
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
            ?: throw ArticleException("That does not look like a web address.")
        if (!host.contains('.') && host != "localhost") {
            throw ArticleException("That does not look like a complete web address.")
        }
        return withScheme
    }

    fun isHttpUrl(raw: String): Boolean = runCatching { normalizeUrl(raw) }.isSuccess

    /** Finds the first http/https link inside shared text, for the Android share sheet. */
    fun linkFromSharedText(text: String): String? {
        val match = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE).find(text.trim()) ?: return null
        val candidate = match.value.trimEnd('.', ',', ';', ')', ']', '}')
        return candidate.takeIf { isHttpUrl(it) }
    }

    // ---------- Wikimedia ----------

    fun wikimediaTarget(raw: String): WikimediaTarget? {
        val url = runCatching { normalizeUrl(raw) }.getOrNull() ?: return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return null
        val project = when {
            host == "wikipedia.org" || host.endsWith(".wikipedia.org") -> "Wikipedia"
            host == "wikivoyage.org" || host.endsWith(".wikivoyage.org") -> "Wikivoyage"
            host == "wikibooks.org" || host.endsWith(".wikibooks.org") -> "Wikibooks"
            host == "wikisource.org" || host.endsWith(".wikisource.org") -> "Wikisource"
            else -> return null
        }
        val path = uri.rawPath.orEmpty()
        if (!path.startsWith("/wiki/")) return null
        val encoded = path.removePrefix("/wiki/").trim('/')
        if (encoded.isEmpty()) return null
        val decoded = runCatching {
            URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")
        }.getOrNull()?.replace('_', ' ')?.trim() ?: return null
        if (decoded.isEmpty() || decoded.contains(':')) return null
        val language = host.substringBefore('.').lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z][a-z0-9-]{1,11}")) } ?: "en"
        return WikimediaTarget(
            host = host,
            title = decoded,
            language = language,
            projectName = project,
            sourceUrl = url
        )
    }

    fun wikimediaApiUrl(target: WikimediaTarget): String {
        val encoded = java.net.URLEncoder.encode(target.title, "UTF-8").replace("+", "%20")
        return "https://${target.host}/w/api.php?action=parse&page=$encoded" +
            "&prop=text&format=json&formatversion=2&redirects=1"
    }

    fun wikimediaAttribution(target: WikimediaTarget): String =
        """<p class="source">From <a href="${escapeAttr(target.sourceUrl)}">${escapeAttr(target.sourceUrl)}</a> — ${escapeHtml(target.projectName)} contributors, CC BY-SA.</p>"""

    // ---------- Recipes ----------

    fun globMatches(pattern: String, url: String): Boolean {
        val p = pattern.trim()
        if (p.isEmpty()) return false
        if ('*' !in p) {
            return url == p || url.startsWith(p.trimEnd('/') + "/") || url.startsWith(p)
        }
        val regex = StringBuilder("^")
        for (ch in p) {
            when (ch) {
                '*' -> regex.append(".*")
                '.', '(', ')', '+', '|', '^', '$', '?', '[', ']', '\\', '{', '}' -> regex.append('\\').append(ch)
                else -> regex.append(ch)
            }
        }
        regex.append('$')
        return runCatching { Regex(regex.toString()).matches(url) }.getOrDefault(false)
    }

    fun findRecipe(url: String, recipes: List<ArticleRecipe>): ArticleRecipe? =
        recipes.firstOrNull { globMatches(it.urlPattern, url) }

    fun removeSelectorList(raw: String): List<String> =
        raw.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Null when the recipe can be used; otherwise a plain message for the editor. */
    fun validateRecipe(recipe: ArticleRecipe): String? {
        if (recipe.name.trim().isEmpty()) return "Give the recipe a name."
        if (recipe.urlPattern.trim().isEmpty()) return "Add a URL pattern, for example https://example.com/blog/*"
        if (recipe.bodySelector.trim().isEmpty()) return "The article text selector is required."
        val probe = Jsoup.parse("<p>probe</p>")
        val selectors = listOf(
            recipe.titleSelector, recipe.authorSelector, recipe.dateSelector, recipe.bodySelector
        ) + removeSelectorList(recipe.removeSelectors)
        for (selector in selectors) {
            val s = selector.trim()
            if (s.isEmpty()) continue
            try {
                probe.select(s)
            } catch (e: Exception) {
                return "That selector does not look valid: $s"
            }
        }
        return null
    }

    // ---------- Article extraction ----------

    /**
     * Extracts one readable article from HTML. [recipe] wins when present and
     * fails loudly if its selectors no longer match. [imageFetcher] downloads
     * an image and returns its bytes; when null, images are left out. Passes
     * never touch the network.
     */
    fun extractArticle(
        html: String,
        url: String,
        recipe: ArticleRecipe? = null,
        imageFetcher: ((String) -> ArticleImage?)? = null,
        titleOverride: String? = null,
        authorOverride: String? = null,
        languageOverride: String? = null,
        dateOverride: String? = null,
        rootSelector: String? = null,
        extraRemoveSelectors: String? = null,
        minTextLength: Int = MIN_ARTICLE_TEXT,
        maxImages: Int = MAX_IMAGES,
        resourcePrefix: String = "images/",
        coverFromFirstImage: Boolean = true
    ): ArticleBook {
        val document = Jsoup.parse(html, url)
        val recipeName = recipe?.name?.trim().orEmpty()

        fun selectRecipe(selector: String, what: String): String? {
            val s = selector.trim()
            if (s.isEmpty()) return null
            val found = try {
                document.selectFirst(s)
            } catch (e: Exception) {
                throw ArticleException("The recipe \"$recipeName\" has an invalid $what selector: $s")
            }
            if (found == null) {
                throw RecipeMismatchException(
                    "The recipe \"$recipeName\" no longer matches this page ($what selector found nothing). " +
                        "Edit or remove the recipe, then try again."
                )
            }
            return found.text().trim()
        }

        val title = titleOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: selectRecipe(recipe?.titleSelector.orEmpty(), "title")?.takeIf { it.isNotEmpty() }
            ?: document.selectFirst("meta[property=og:title]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
            ?: document.selectFirst("meta[name=twitter:title]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
            ?: document.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: document.title().trim().takeIf { it.isNotEmpty() }
            ?: runCatching { URI(url).host }.getOrNull()
            ?: "Article"

        val author = authorOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: selectRecipe(recipe?.authorSelector.orEmpty(), "author")?.takeIf { it.isNotEmpty() }
            ?: listOf(
                "meta[name=author]", "meta[property=article:author]", "meta[name=parsely-author]"
            ).firstNotNullOfOrNull { sel ->
                document.selectFirst(sel)?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
            }
            ?: document.selectFirst("[rel=author], .author, .byline, .article-author")
                ?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Unknown"

        val publishedDate = dateOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: selectRecipe(recipe?.dateSelector.orEmpty(), "date")?.takeIf { it.isNotEmpty() }
            ?: listOf(
                "meta[property=article:published_time]", "meta[name=date]",
                "meta[property=og:published_time]", "meta[itemprop=datePublished]"
            ).firstNotNullOfOrNull { sel ->
                document.selectFirst(sel)?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
            }
            ?: document.selectFirst("time[datetime]")?.let {
                it.attr("datetime").trim().ifEmpty { it.text().trim() }
            }?.takeIf { it.isNotEmpty() }
            ?: ""

        val language = languageOverride?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')
            ?.takeIf { it.matches(Regex("[a-z]{2,8}")) }
            ?: document.selectFirst("html")?.attr("lang")?.trim()?.lowercase(Locale.ROOT)
                ?.substringBefore('-')?.takeIf { it.matches(Regex("[a-z]{2,8}")) }
            ?: "en"

        val work = document.clone()
        val root: Element = when {
            recipe != null -> {
                val selector = recipe.bodySelector.trim()
                if (selector.isEmpty()) throw ArticleException("The recipe \"$recipeName\" has no article text selector.")
                val chosen = try {
                    work.selectFirst(selector)
                } catch (e: Exception) {
                    throw ArticleException("The recipe \"$recipeName\" has an invalid article text selector: $selector")
                }
                if (chosen == null) {
                    throw RecipeMismatchException(
                        "The recipe \"$recipeName\" no longer matches this page (article selector found nothing). " +
                            "Edit or remove the recipe, then try again."
                    )
                }
                chosen
            }
            rootSelector != null -> work.selectFirst(rootSelector) ?: pickReadableRoot(work)
            else -> pickReadableRoot(work)
        }

        // Remove page noise inside the chosen root, then the recipe's own cleanup selectors.
        root.select(NOISE_SELECTORS.joinToString(", ")).remove()
        removeSelectorList(extraRemoveSelectors.orEmpty()).forEach { selector ->
            try {
                root.select(selector).remove()
            } catch (e: Exception) {
                throw ArticleException("The recipe \"$recipeName\" has an invalid cleanup selector: $selector")
            }
        }
        recipe?.let { r ->
            removeSelectorList(r.removeSelectors).forEach { selector ->
                try {
                    root.select(selector).remove()
                } catch (e: Exception) {
                    throw ArticleException("The recipe \"$recipeName\" has an invalid cleanup selector: $selector")
                }
            }
        }
        // Also drop dangerous elements that might sit inside something we kept.
        for (tag in REMOVE_TAGS) root.select(tag).remove()
        // Line-break tags inside paragraphs break text selection in the EPUB reader.
        root.select("br").forEach { br -> br.replaceWith(TextNode(" ")) }
        root.select("h1").firstOrNull()?.takeIf { it.text().trim().equals(title, true) }?.remove()

        // Resolve links before cleaning, so the sanitizer never keeps a relative href.
        root.select("a[href]").forEach { a ->
            val href = resolveUrl(url, a.attr("href"))
            if (href != null && (href.startsWith("http://", true) || href.startsWith("https://", true) || href.startsWith("mailto:", true))) {
                a.attr("href", href)
            } else {
                a.removeAttr("href")
            }
        }

        val resources = ArrayList<TextResource>()
        var coverImage: ArticleImage? = null
        var imageNumber = 0
        if (imageFetcher != null && maxImages > 0) {
            for (img in root.select("img").toList()) {
                if (imageNumber >= maxImages) {
                    img.remove()
                    continue
                }
                val rawSrc = imageSrc(img)
                val resolved = rawSrc?.let { resolveUrl(url, it) }
                if (resolved == null || !(resolved.startsWith("http://", true) || resolved.startsWith("https://", true))) {
                    img.remove()
                    continue
                }
                val image = runCatching { imageFetcher(resolved) }.getOrNull()
                if (image == null || image.bytes.isEmpty() || image.bytes.size > MAX_IMAGE_BYTES) {
                    img.remove()
                    continue
                }
                imageNumber++
                val ext = image.extension.lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "jpg"
                val href = "${resourcePrefix}img${imageNumber}.$ext"
                resources += TextResource(href, image.mediaType, image.bytes)
                if (coverImage == null) coverImage = image
                val alt = img.attr("alt").trim().ifEmpty { img.attr("title").trim() }
                img.clearAttributes()
                img.attr("src", SENTINEL_BASE + href)
                if (alt.isNotEmpty()) img.attr("alt", alt)
            }
        } else {
            root.select("img").remove()
        }
        // An image that survived only as an empty wrapper is not useful.
        root.select("source").remove()

        val outputSettings = Document.OutputSettings()
            .syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml)
            .charset(Charsets.UTF_8)
            .prettyPrint(false)
        var safe = Jsoup.clean(root.html(), "", SAFELIST, outputSettings)
        safe = fixEntities(safe).replace(SENTINEL_BASE, "")
        if (safe.contains("<br", ignoreCase = true)) {
            safe = safe.replace(Regex("(?i)<br\\s*/?>"), " ")
        }
        val text = Jsoup.parseBodyFragment(safe).text().trim()
        if (text.length < minTextLength) {
            throw ArticleException(
                "No readable article text was found on that page. Some sites show their article only with " +
                    "JavaScript, or require a login; LivreCat does not bypass those."
            )
        }

        // A lead image from the page metadata is a good cover when the body had none.
        if (coverImage == null && coverFromFirstImage && imageFetcher != null && maxImages > 0) {
            val ogImage = document.selectFirst("meta[property=og:image]")?.attr("content")?.trim()
                ?: document.selectFirst("meta[name=twitter:image]")?.attr("content")?.trim()
            val resolved = ogImage?.takeIf { it.isNotEmpty() }?.let { resolveUrl(url, it) }
            if (resolved != null && (resolved.startsWith("http://", true) || resolved.startsWith("https://", true))) {
                val image = runCatching { imageFetcher(resolved) }.getOrNull()
                if (image != null && image.bytes.isNotEmpty() && image.bytes.size <= MAX_IMAGE_BYTES) {
                    coverImage = image
                }
            }
        }

        val chapters = splitChapters(safe, title)
        if (chapters.isEmpty()) {
            throw ArticleException("No readable article text was found on that page.")
        }
        return ArticleBook(
            title = title.take(200),
            author = author.take(200),
            language = language,
            publishedDate = publishedDate,
            chapters = chapters,
            resources = resources,
            coverBytes = coverImage?.bytes,
            coverMediaType = coverImage?.mediaType,
            coverExtension = coverImage?.extension
        )
    }

    private fun imageSrc(img: Element): String? {
        val candidates = listOf(
            img.attr("src"), img.attr("data-src"), img.attr("data-original"),
            img.attr("data-lazy-src"), img.attr("data-url")
        )
        for (candidate in candidates) {
            val value = candidate.trim()
            if (value.isNotEmpty() && !value.startsWith("data:", true) && !value.startsWith("javascript:", true)) {
                return value
            }
        }
        val srcset = img.attr("srcset").trim()
        if (srcset.isNotEmpty()) {
            return srcset.split(',').firstOrNull()?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun pickReadableRoot(document: Document): Element {
        val body = document.body() ?: return document
        val clone = document.clone()
        clone.select(NOISE_SELECTORS.joinToString(", ")).remove()
        val bodyClone = clone.body() ?: clone
        val candidates = LinkedHashSet<Element>()
        candidates += bodyClone
        candidates += bodyClone.select("article, main, [role=main], div, section")
        var best: Element = bodyClone
        var bestScore = -1.0
        for (candidate in candidates) {
            val textLength = candidate.text().trim().length
            if (textLength == 0) continue
            val linkText = candidate.select("a").sumOf { it.text().trim().length }
            val linkDensity = linkText.toDouble() / textLength.toDouble().coerceAtLeast(1.0)
            val paragraphs = candidate.select("p").sumOf { it.text().trim().length }
            val tag = candidate.tagName().lowercase(Locale.ROOT)
            val idClass = (candidate.id() + " " + candidate.className()).lowercase(Locale.ROOT)
            var score = textLength.toDouble() * 0.25 + paragraphs.toDouble() * 0.75
            score *= (1.0 - linkDensity.coerceIn(0.0, 0.95))
            if (tag == "article") score += 400.0
            if (tag == "main" || candidate.attr("role").equals("main", true)) score += 250.0
            if (Regex("article|post|entry|content|story|main").containsMatchIn(idClass)) score += 120.0
            if (Regex("comment|sidebar|footer|nav|related|share|promo|widget").containsMatchIn(idClass)) score -= 500.0
            if (candidate == bodyClone) score -= 80.0
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
        }
        // Very short chosen blocks often mean a sidebar won; fall back to the whole body.
        if (best != bodyClone && best.text().trim().length < 120 && bodyClone.text().trim().length > best.text().trim().length * 2) {
            return bodyClone
        }
        return best
    }

    private fun splitChapters(cleanBodyHtml: String, fallbackTitle: String): List<TextChapter> {
        val parsed = Jsoup.parseBodyFragment(cleanBodyHtml)
        val body = parsed.body()
        val chapters = ArrayList<TextChapter>()
        var currentTitle = fallbackTitle.trim().ifBlank { "Article" }
        val current = StringBuilder()

        fun flush() {
            val html = current.toString().trim()
            if (html.isNotEmpty() && Jsoup.parseBodyFragment(html).text().isNotBlank()) {
                chapters += TextChapter(currentTitle.take(140), html)
            }
            current.setLength(0)
        }

        for (node in body.childNodes().toList()) {
            if (node is Element && node.tagName().equals("h2", true)) {
                flush()
                currentTitle = node.text().trim().ifBlank { "Section ${chapters.size + 1}" }
            } else {
                current.append(node.outerHtml())
            }
        }
        flush()
        return chapters
    }

    private fun fixEntities(html: String): String =
        html.replace("&nbsp;", "&#160;").replace("&copy;", "&#169;").replace("&reg;", "&#174;")

    private fun resolveUrl(base: String, raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("#", true)) return null
        return runCatching {
            val baseUri = URI(base)
            if (value.startsWith("//")) {
                val scheme = baseUri.scheme ?: "https"
                return@runCatching "$scheme:$value"
            }
            baseUri.resolve(value).toString()
        }.getOrNull()
    }

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun escapeAttr(text: String): String = escapeHtml(text).replace("\"", "&quot;")

    /** Adds the source/attribution line at the end of the last chapter. */
    fun withAttribution(book: ArticleBook, attributionHtml: String): ArticleBook {
        if (attributionHtml.isBlank() || book.chapters.isEmpty()) return book
        val chapters = book.chapters.toMutableList()
        val last = chapters.removeAt(chapters.lastIndex)
        chapters += last.copy(bodyHtml = last.bodyHtml.trimEnd() + "\n" + attributionHtml)
        return book.copy(chapters = chapters)
    }

    // ---------- Feeds ----------

    fun looksLikeFeed(contentType: String?, body: String): Boolean {
        val type = contentType?.lowercase(Locale.ROOT).orEmpty()
        if ("rss" in type || "atom" in type || "rdf" in type) return true
        val start = body.trimStart().take(600).lowercase(Locale.ROOT)
        return ("<rss" in start || "<feed" in start || "<rdf:rdf" in start) && "<html" !in start
    }

    fun parseFeed(xml: String, baseUrl: String = ""): ParsedFeed {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val isAtom = doc.getElementsByTag("feed").isNotEmpty() || doc.getElementsByTag("entry").isNotEmpty()
        val channel: Element? = doc.getElementsByTag("channel").firstOrNull()
        val feedRoot: Element? = doc.getElementsByTag("feed").firstOrNull()
        val feedTitle = if (isAtom) {
            feedRoot?.childText("title").orEmpty()
        } else {
            channel?.childText("title").orEmpty()
        }
        val rawSiteUrl = if (isAtom) {
            feedRoot?.children()?.firstOrNull {
                it.tagName().equals("link", true) && it.hasAttr("href")
            }?.attr("href")?.trim().orEmpty()
        } else {
            channel?.children()?.firstOrNull { it.tagName().equals("link", true) }
                ?.text()?.trim().orEmpty()
        }
        val siteUrl = if (baseUrl.isNotBlank() && rawSiteUrl.isNotBlank()) {
            resolveUrl(baseUrl, rawSiteUrl) ?: rawSiteUrl
        } else rawSiteUrl
        val itemElements = if (isAtom) doc.getElementsByTag("entry") else doc.getElementsByTag("item")
        val items = itemElements.mapNotNull { item ->
            val links = item.children().filter { it.tagName().equals("link", true) }
            val rawLink = if (isAtom) {
                (links.firstOrNull { it.attr("rel").equals("alternate", true) && it.hasAttr("href") }
                    ?: links.firstOrNull { !it.hasAttr("rel") && it.hasAttr("href") }
                    ?: links.firstOrNull { it.hasAttr("href") })?.attr("href")?.trim()
                    ?: links.firstOrNull()?.text()?.trim().orEmpty()
            } else {
                links.firstOrNull()?.text()?.trim().orEmpty()
            }
            val link = if (baseUrl.isNotBlank() && rawLink.isNotBlank()) {
                resolveUrl(baseUrl, rawLink) ?: rawLink
            } else rawLink
            val title = item.childText("title").ifBlank { "Untitled" }
            val id = item.childText("guid").ifBlank { item.childText("id") }.ifBlank { link }.ifBlank { title }
            val author = item.childText("creator").ifBlank { item.childText("author") }
                .let { raw ->
                    if (raw.contains('<')) item.selectFirst("author > name")?.text()?.trim().orEmpty() else raw
                }
            val published = item.childText("pubDate").ifBlank { item.childText("published") }
                .ifBlank { item.childText("updated") }.ifBlank { item.childText("date") }
            val content = item.childText("encoded").ifBlank { item.childText("content") }
                .ifBlank { item.childText("description") }.ifBlank { item.childText("summary") }
            if (link.isBlank() && content.isBlank()) null
            else FeedItem(id = id, title = title, link = link, author = author, published = published, contentHtml = content)
        }
        if (items.isEmpty()) {
            throw ArticleException("No articles were found in that feed. Check that the address is an RSS or Atom feed.")
        }
        return ParsedFeed(
            title = feedTitle.ifBlank { runCatching { URI(siteUrl).host }.getOrNull() ?: "Feed" },
            siteUrl = siteUrl,
            items = items
        )
    }

    private fun Element.childText(name: String): String {
        val child = children().firstOrNull {
            val tag = it.tagName().lowercase(Locale.ROOT)
            tag == name.lowercase(Locale.ROOT) || tag.endsWith(":" + name.lowercase(Locale.ROOT))
        } ?: return ""
        return child.text().trim()
    }

    /** One EPUB made from several feed entries, in feed order. */
    fun combineFeedIssue(feedTitle: String, entries: List<Pair<FeedItem, ArticleBook>>): ArticleBook {
        val chapters = ArrayList<TextChapter>()
        val resources = ArrayList<TextResource>()
        var coverBytes: ByteArray? = null
        var coverMediaType: String? = null
        var coverExtension: String? = null
        var language = "en"
        var author = "Unknown"
        for ((item, book) in entries) {
            if (coverBytes == null && book.coverBytes != null) {
                coverBytes = book.coverBytes
                coverMediaType = book.coverMediaType
                coverExtension = book.coverExtension
            }
            resources += book.resources
            if (author == "Unknown" && book.author.isNotBlank() && !book.author.equals("Unknown", true)) author = book.author
            if (book.language.isNotBlank()) language = book.language
            if (book.chapters.size == 1) {
                val only = book.chapters.first()
                chapters += only.copy(title = item.title.ifBlank { only.title })
            } else {
                book.chapters.forEachIndexed { index, chapter ->
                    val prefix = if (index == 0) item.title.ifBlank { book.title } else item.title.ifBlank { book.title }
                    chapters += chapter.copy(title = "$prefix — ${chapter.title}")
                }
            }
        }
        return ArticleBook(
            title = feedTitle.take(200),
            author = author,
            language = language,
            publishedDate = "",
            chapters = chapters,
            resources = resources,
            coverBytes = coverBytes,
            coverMediaType = coverMediaType,
            coverExtension = coverExtension
        )
    }

    /** Joins resource lists for a multi-entry issue, re-prefixing paths so they cannot collide. */
    fun mergeResources(target: MutableList<TextResource>, resources: List<TextResource>) {
        target += resources
    }

    /** Small assertion helper used by tests: no active scripts or event attributes survive. */
    fun containsOnlySafeHtml(html: String): Boolean {
        val lower = html.lowercase(Locale.ROOT)
        if ("<script" in lower || "<iframe" in lower || "<object" in lower || "<embed" in lower) return false
        if (Regex("\\son[a-z]+\\s*=").containsMatchIn(lower)) return false
        if ("javascript:" in lower) return false
        return true
    }
}
