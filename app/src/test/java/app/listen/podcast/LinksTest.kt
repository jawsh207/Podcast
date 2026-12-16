package app.listen.podcast

import app.listen.podcast.data.feedNamedBy
import app.listen.podcast.data.linksToTry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    @Test
    fun readsSubscribeLinks() {
        assertEquals(listOf("https://example.com/rss", "http://example.com/rss"), linksToTry("feed://example.com/rss"))
        assertEquals(listOf("https://example.com/rss?a=1", "http://example.com/rss?a=1"), linksToTry("podcast://example.com/rss?a=1"))
        assertEquals(listOf("https://example.com/rss"), linksToTry("feed:https://example.com/rss"))
        assertEquals(listOf("http://example.com/rss"), linksToTry("PCAST://http://example.com/rss"))
    }

    @Test
    fun findsTheLinkInSharedText() {
        assertEquals(listOf("https://example.com/show"), linksToTry("Try this show: https://example.com/show."))
        assertEquals(listOf("https://example.com/a?b=c"), linksToTry("https://example.com/a?b=c"))
        assertTrue(linksToTry("Nothing to open here").isEmpty())
        assertTrue(linksToTry("file:///data/data/app/secret").isEmpty())
        assertTrue(linksToTry("").isEmpty())
    }

    @Test
    fun readsTheFeedInsideSubscribePages() {
        assertEquals(
            listOf("https://example.com/rss?x=1"),
            linksToTry("https://antennapod.org/deeplink/subscribe?url=https%3A%2F%2Fexample.com%2Frss%3Fx%3D1&title=Show"),
        )
        assertEquals(listOf("https://example.com/rss"), linksToTry("https://www.subscribeonandroid.com/example.com/rss"))
        assertEquals(listOf("https://antennapod.org/blog"), linksToTry("https://antennapod.org/blog"))
    }

    @Test
    fun findsTheFeedAPageNames() {
        val page = """<html><head><link rel="stylesheet" href="/a.css">
            <link href='/feeds/main?a=1&amp;b=2' rel='alternate' title="Show" type='application/rss+xml'>
            <link rel="alternate" type="application/rss+xml" href="https://example.com/comments"></head>"""
        assertEquals("https://example.com/feeds/main?a=1&b=2", feedNamedBy(page, "https://example.com/show/1"))
        assertNull(feedNamedBy("<html><link rel=stylesheet href=/a.css></html>", "https://example.com"))
        assertNull(feedNamedBy("""<link type="application/rss+xml" href="javascript:alert(1)">""", "https://example.com"))
    }
}
