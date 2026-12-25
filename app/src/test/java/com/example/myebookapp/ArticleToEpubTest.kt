package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files
import java.util.zip.ZipFile

class ArticleToEpubTest {
    private fun expectArticleError(block: () -> Unit): String {
        try {
            block()
        } catch (e: ArticleException) {
            return e.message.orEmpty()
        }
        fail("Expected an ArticleException")
        return ""
    }

    private fun withEpub(bytes: ByteArray, block: (ZipFile) -> Unit) {
        val file = Files.createTempFile("article", ".epub").toFile()
        try {
            file.writeBytes(bytes)
            ZipFile(file).use(block)
        } finally {
            file.delete()
        }
    }

    @Test fun normalizesOnlyOrdinaryWebLinks() {
        assertEquals("https://example.com/a", ArticleToEpub.normalizeUrl("  https://example.com/a  "))
        assertEquals("https://example.com/x", ArticleToEpub.normalizeUrl("//example.com/x"))
        assertTrue(expectArticleError { ArticleToEpub.normalizeUrl("ftp://example.com/a") }.contains("http"))
        assertTrue(expectArticleError { ArticleToEpub.normalizeUrl("not a link") }.isNotBlank())
        assertTrue(expectArticleError { ArticleToEpub.normalizeUrl("") }.contains("link"))
        assertEquals(
            "https://example.com/story?id=2",
            ArticleToEpub.linkFromSharedText("Look at this https://example.com/story?id=2. Nice!")
        )
    }

    @Test fun wikimediaLinksBecomeApiRequests() {
        val wiki = ArticleToEpub.wikimediaTarget("https://en.wikipedia.org/wiki/Caff%C3%A8")
        assertNotNull(wiki)
        assertEquals("Wikipedia", wiki!!.projectName)
        assertEquals("en", wiki.language)
        assertEquals("Caffè", wiki.title)
        assertTrue(ArticleToEpub.wikimediaApiUrl(wiki).startsWith("https://en.wikipedia.org/w/api.php?action=parse&page=Caff%C3%A8"))

        val voyage = ArticleToEpub.wikimediaTarget("https://it.wikivoyage.org/wiki/Roma")
        assertNotNull(voyage)
        assertEquals("Wikivoyage", voyage!!.projectName)
        assertEquals("it", voyage.language)

        assertNull(ArticleToEpub.wikimediaTarget("https://en.wikipedia.org/wiki/Special:Search"))
        assertNull(ArticleToEpub.wikimediaTarget("https://example.com/wiki/Thing"))
    }

    @Test fun recipesMatchPatternsAndValidateSelectors() {
        assertTrue(ArticleToEpub.globMatches("https://example.com/blog/*", "https://example.com/blog/post-1"))
        assertFalse(ArticleToEpub.globMatches("https://example.com/blog/*", "https://example.com/news/post-1"))
        assertTrue(ArticleToEpub.globMatches("https://example.com/blog", "https://example.com/blog/post-1"))
        val good = ArticleRecipe("", "Example", "https://example.com/blog/*", bodySelector = "article .entry-content")
        assertNull(ArticleToEpub.validateRecipe(good))
        assertNotNull(ArticleToEpub.validateRecipe(good.copy(name = " ")))
        assertNotNull(ArticleToEpub.validateRecipe(good.copy(bodySelector = "")))
        assertNotNull(ArticleToEpub.validateRecipe(good.copy(bodySelector = "div[")))
        assertEquals(
            listOf("nav", ".share"),
            ArticleToEpub.removeSelectorList("nav\n.share")
        )
    }

    @Test fun readableExtractionKeepsArticleAndEmbedsImages() {
        val html = """
            <!doctype html><html lang="it"><head>
            <title>Site title</title>
            <meta property="og:title" content="The Glass Garden">
            <meta name="author" content="Ada Ross">
            </head><body>
            <nav>Home About Contact</nav>
            <script>alert('bad')</script>
            <article>
              <h1>The Glass Garden</h1>
              <p>${"A long opening paragraph about glass and gardens. ".repeat(8)}</p>
              <figure><img src="/images/lead.png" alt="A greenhouse"></figure>
              <h2>First section</h2>
              <p>${"More discussion of the garden and its glass. ".repeat(8)}</p>
              <b onclick="evil()">Not allowed handler</b>
              <p>Second line<br>with a break</p>
              <h2>Second section</h2>
              <p>${"Closing remarks about the glass garden. ".repeat(8)}</p>
              <a href="/more">Read more</a>
            </article>
            <footer>Copyright stuff</footer>
            </body></html>
        """.trimIndent()
        val image = ArticleImage(byteArrayOf(1, 2, 3, 4), "image/png", "png")
        val book = ArticleToEpub.extractArticle(
            html = html,
            url = "https://example.com/stories/garden",
            imageFetcher = { url -> if (url == "https://example.com/images/lead.png") image else null }
        )
        assertEquals("The Glass Garden", book.title)
        assertEquals("Ada Ross", book.author)
        assertEquals("it", book.language)
        assertEquals(listOf("The Glass Garden", "First section", "Second section"), book.chapters.map { it.title })
        val body = book.chapters.joinToString("\n") { it.bodyHtml }
        assertTrue(body.contains("images/img1.png"))
        assertTrue(body.contains("https://example.com/more"))
        assertTrue(body.contains("A greenhouse"))
        assertFalse(body.contains("alert("))
        assertFalse(body.contains("Copyright"))
        assertFalse(body.contains("onclick"))
        assertFalse(body.contains("<br"))
        assertTrue(ArticleToEpub.containsOnlySafeHtml(body))
        assertEquals(1, book.resources.size)
        assertEquals("images/img1.png", book.resources[0].href)
        assertEquals(4, book.coverBytes!!.size)
    }

    @Test fun recipeSelectorsAndCleanupApplyAndMismatchIsReported() {
        val html = """
            <html><head><title>Generic</title></head><body>
            <div class="masthead">Site navigation</div>
            <article class="entry">
              <div class="remove-me">Share this</div>
              <h1 class="headline">Recipe Article</h1>
              <span class="writer">Rhea</span>
              <div class="story">${"<p>" + "Useful body text for the recipe extraction. ".repeat(12) + "</p>"}</div>
            </article>
            </body></html>
        """.trimIndent()
        val recipe = ArticleRecipe(
            id = "r1",
            name = "Example",
            urlPattern = "https://example.com/*",
            titleSelector = ".headline",
            authorSelector = ".writer",
            bodySelector = "article.entry",
            removeSelectors = ".remove-me"
        )
        val book = ArticleToEpub.extractArticle(html, "https://example.com/post", recipe = recipe)
        assertEquals("Recipe Article", book.title)
        assertEquals("Rhea", book.author)
        assertFalse(book.chapters.joinToString(" ") { it.bodyHtml }.contains("Share this"))
        assertFalse(book.chapters.joinToString(" ") { it.bodyHtml }.contains("Site navigation"))

        val missing = recipe.copy(bodySelector = ".no-such-body")
        val message = expectArticleError {
            ArticleToEpub.extractArticle(html, "https://example.com/post", recipe = missing)
        }
        assertTrue(message.contains("Example"))
        assertTrue(message.contains("no longer matches"))
    }

    @Test fun shortOrScriptOnlyPagesFailClearly() {
        val message = expectArticleError {
            ArticleToEpub.extractArticle(
                "<html><body><div id='app'></div><script>render()</script></body></html>",
                "https://example.com/spa"
            )
        }
        assertTrue(message.contains("No readable article text"))
        assertTrue(message.contains("JavaScript"))
    }

    @Test fun parsesRssAndAtomFeeds() {
        val rss = """
            <?xml version="1.0"?>
            <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/">
              <channel>
                <title>Garden Notes</title>
                <link>https://example.com/</link>
                <item>
                  <title>Spring</title>
                  <link>https://example.com/spring</link>
                  <guid>post-1</guid>
                  <author>Ada</author>
                  <pubDate>Mon, 01 Apr 2026 08:00:00 GMT</pubDate>
                  <description>Short summary</description>
                  <content:encoded><![CDATA[<p>Rich feed text</p>]]></content:encoded>
                </item>
                <item>
                  <title>Summer</title>
                  <link>https://example.com/summer</link>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val feed = ArticleToEpub.parseFeed(rss)
        assertEquals("Garden Notes", feed.title)
        assertEquals("https://example.com/", feed.siteUrl)
        assertEquals(2, feed.items.size)
        assertEquals("post-1", feed.items[0].id)
        assertEquals("Spring", feed.items[0].title)
        assertEquals("https://example.com/spring", feed.items[0].link)
        assertEquals("Ada", feed.items[0].author)
        assertTrue(feed.items[0].contentHtml.contains("Rich feed text"))

        val atom = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom Notes</title>
              <link href="https://example.org/"/>
              <entry>
                <title>Entry One</title>
                <link rel="alternate" href="https://example.org/one"/>
                <id>urn:entry:1</id>
                <author><name>Rhea</name></author>
                <published>2026-04-01T08:00:00Z</published>
                <content type="html">&lt;p&gt;Atom body&lt;/p&gt;</content>
              </entry>
            </feed>
        """.trimIndent()
        val atomFeed = ArticleToEpub.parseFeed(atom)
        assertEquals("Atom Notes", atomFeed.title)
        assertEquals("https://example.org/", atomFeed.siteUrl)
        assertEquals(1, atomFeed.items.size)
        assertEquals("Entry One", atomFeed.items[0].title)
        assertEquals("https://example.org/one", atomFeed.items[0].link)
        assertEquals("Rhea", atomFeed.items[0].author)
        assertTrue(atomFeed.items[0].contentHtml.contains("Atom body"))

        assertTrue(ArticleToEpub.looksLikeFeed("application/rss+xml", "<rss></rss>"))
        assertFalse(ArticleToEpub.looksLikeFeed("text/html", "<html><body>No</body></html>"))

        val relative = ArticleToEpub.parseFeed(
            "<rss><channel><title>Rel</title><link>/</link><item><title>Link</title><link>/posts/one</link></item></channel></rss>",
            "https://example.com/feeds/main.xml"
        )
        assertEquals("https://example.com/", relative.siteUrl)
        assertEquals("https://example.com/posts/one", relative.items[0].link)
    }

    @Test fun feedIssueCombinesChaptersAndResources() {
        val a = ArticleBook(
            title = "One", author = "Ada", language = "en", publishedDate = "",
            chapters = listOf(TextChapter("One", "<p>First body</p>")),
            resources = listOf(TextResource("images/e1_img1.png", "image/png", byteArrayOf(1))),
            coverBytes = byteArrayOf(9), coverMediaType = "image/png", coverExtension = "png"
        )
        val b = ArticleBook(
            title = "Two", author = "Ada", language = "en", publishedDate = "",
            chapters = listOf(TextChapter("Two", "<p>Second body</p>")),
            resources = listOf(TextResource("images/e2_img1.png", "image/png", byteArrayOf(2)))
        )
        val issue = ArticleToEpub.combineFeedIssue(
            "Garden Notes",
            listOf(
                FeedItem("1", "First", "https://example.com/1", "", "", "") to a,
                FeedItem("2", "Second", "https://example.com/2", "", "", "") to b
            )
        )
        assertEquals("Garden Notes", issue.title)
        assertEquals(2, issue.chapters.size)
        assertEquals("First", issue.chapters[0].title)
        assertEquals("Second", issue.chapters[1].title)
        assertEquals(2, issue.resources.size)
        assertNotNull(issue.coverBytes)
    }

    @Test fun buildsRealEpubWithImageResource() {
        val book = ArticleBook(
            title = "An Article",
            author = "Ada Ross",
            language = "en",
            publishedDate = "2026-04-01",
            chapters = listOf(
                TextChapter("An Article", "<p>Hello</p><p><img src=\"images/img1.png\" alt=\"Pic\"/></p>"),
                TextChapter("Section two", "<p>More text</p>")
            ),
            resources = listOf(TextResource("images/img1.png", "image/png", byteArrayOf(1, 2, 3))),
            coverBytes = byteArrayOf(1, 2, 3),
            coverMediaType = "image/png",
            coverExtension = "png"
        )
        val bytes = book.buildEpub()
        withEpub(bytes) { zip ->
            val opf = zip.getInputStream(zip.getEntry("OEBPS/content.opf")).readBytes().toString(Charsets.UTF_8)
            assertTrue(opf.contains("<dc:title>An Article</dc:title>"))
            assertTrue(opf.contains("<dc:creator>Ada Ross</dc:creator>"))
            assertTrue(opf.contains("images/img1.png"))
            val chapter = zip.getInputStream(zip.getEntry("OEBPS/chapter1.xhtml")).readBytes().toString(Charsets.UTF_8)
            assertTrue(chapter.contains("images/img1.png"))
            assertNotNull(zip.getEntry("OEBPS/images/img1.png"))
            assertNotNull(zip.getEntry("OEBPS/cover.png"))
        }
    }
}
