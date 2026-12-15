package app.listen.podcast

import app.listen.podcast.data.FeedParser
import app.listen.podcast.data.Podcast
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedParserTest {
    private val podcast = Podcast(
        id = "itunes:1",
        title = "Old title",
        feedUrl = "https://example.com/feed.xml",
    )

    @Test
    fun readsChannelAndPlayableEpisodes() {
        val result = FeedParser.parse(RSS.toByteArray(), podcast)
        assertNotNull(result)
        result!!

        val show = result.podcast
        assertEquals("Test Show", show.title)
        assertEquals("Jane Doe", show.author)
        assertEquals("A show about & things.", show.description)
        assertEquals("https://example.com/show.jpg", show.artworkUrl)
        assertEquals("Technology", show.category)
        assertEquals("https://example.com/feed.xml", show.feedUrl)

        assertEquals(2, result.episodes.size)
        val first = result.episodes[0]
        assertEquals("Episode One", first.title)
        assertEquals("itunes:1", first.podcastId)
        assertEquals("Test Show", first.podcastTitle)
        assertEquals(3_723_000L, first.durationMs)
        assertEquals(Instant.parse("2026-12-15T10:00:00Z").toEpochMilli(), first.publishedAt)
        assertEquals("Hello world\nSecond line & more.", first.description)
        assertEquals("https://example.com/ep1.mp3", first.audioUrl)
        assertEquals("https://example.com/show.jpg", first.artworkUrl)
        assertTrue(first.id.startsWith("itunes:1:"))

        val second = result.episodes[1]
        assertEquals("Episode Two", second.title)
        assertEquals(2_730_000L, second.durationMs)
        assertEquals(Instant.parse("2026-12-14T10:00:00Z").toEpochMilli(), second.publishedAt)
        assertEquals("Full notes.", second.description)
        assertEquals("https://example.com/ep2.m4a", second.audioUrl)
        assertEquals("https://example.com/ep2.jpg", second.artworkUrl)
    }

    @Test
    fun ignoresMalformedOrNonFeedXml() {
        assertNull(FeedParser.parse("<not-xml".toByteArray(), podcast))
        assertNull(FeedParser.parse("<html><body>Hello</body></html>".toByteArray(), podcast))
    }

    @Test
    fun parsesDurationFormats() {
        assertEquals(0L, FeedParser.parseDurationMs(null))
        assertEquals(0L, FeedParser.parseDurationMs(""))
        assertEquals(45_000L, FeedParser.parseDurationMs("45"))
        assertEquals(90_000L, FeedParser.parseDurationMs("1:30"))
        assertEquals(3_723_000L, FeedParser.parseDurationMs("01:02:03"))
        assertEquals(0L, FeedParser.parseDurationMs("not a time"))
    }

    @Test
    fun parsesFeedDates() {
        assertEquals(
            Instant.parse("2026-12-15T10:00:00Z").toEpochMilli(),
            FeedParser.parseFeedDate("Tue, 15 Dec 2026 10:00:00 +0000"),
        )
        assertEquals(
            Instant.parse("2026-12-14T10:00:00Z").toEpochMilli(),
            FeedParser.parseFeedDate("Mon, 14 Dec 2026 10:00:00 GMT"),
        )
        assertEquals(
            Instant.parse("2026-12-15T10:00:00Z").toEpochMilli(),
            FeedParser.parseFeedDate("2026-12-15T10:00:00Z"),
        )
        assertEquals(0L, FeedParser.parseFeedDate("someday"))
    }

    @Test
    fun stripsHtmlAndEntities() {
        assertEquals(
            "Hello world\nNext & more",
            FeedParser.stripHtml("<p>Hello <b>world</b><br/>Next &amp; more</p><script>bad()</script>"),
        )
        assertEquals("Café", FeedParser.stripHtml("Caf&#233;"))
    }

    @Test
    fun readsDatesFeedsGetSlightlyWrong() {
        val noon = Instant.parse("2026-12-01T12:00:00Z").toEpochMilli()
        listOf(
            "Tue, 1 Dec 2026 07:00:00 EST",
            "Tue, 01 Dec 2026 04:00:00 PST",
            "Mon, 01 Dec 2026 12:00:00 +0000", // wrong weekday
            "Tue, 1 December 2026 12:00:00 +00:00",
            "Tue, 1 Dec 2026 12:00 GMT",
            "1 Dec 2026 13:00:00 +0100",
            "Tue, 01 Dec 26 12:00:00 Z",
            "2026-12-01 12:00:00",
            "2026-12-01T13:00:00+01:00",
        ).forEach { assertEquals(it, noon, FeedParser.parseFeedDate(it)) }
        assertEquals(
            Instant.parse("2026-09-01T10:00:00Z").toEpochMilli(),
            FeedParser.parseFeedDate("Tue, 01 Sept 2026 10:00:00 +0000"),
        )
        assertEquals(0L, FeedParser.parseFeedDate("Tue, 31 Feb 2026 10:00:00 GMT"))
    }

    private fun feed(items: String, extra: String = "") =
        "<rss version=\"2.0\" xmlns:itunes=\"http://www.itunes.com/dtds/podcast-1.0.dtd\" " +
            "xmlns:media=\"http://search.yahoo.com/mrss/\"><channel><title>T</title>$extra$items</channel></rss>"

    private fun item(name: String, link: String = "https://e.com/$name.mp3", date: String = "", type: String = "audio/mpeg") =
        "<item><title>$name</title><guid>$name</guid><pubDate>$date</pubDate>" +
            "<enclosure url=\"$link\" type=\"$type\"/></item>"

    private fun parse(xml: String) = FeedParser.parse(xml.toByteArray(), podcast)

    @Test
    fun keepsEpisodesWithUnescapedLinks() {
        val feed = parse(feed(item("a", "https://e.com/ep 1[x].mp3") + item("b", "https://my_show.e.com/1.mp3")))!!
        assertEquals(
            listOf("https://e.com/ep%201%5Bx%5D.mp3", "https://my_show.e.com/1.mp3"),
            feed.episodes.map { it.audioUrl },
        )
    }

    @Test
    fun acceptsBlankLinesBeforeTheXmlDeclaration() {
        assertEquals(1, parse("\n  <?xml version=\"1.0\"?>" + feed(item("a")))!!.episodes.size)
    }

    @Test
    fun undatedEpisodesKeepTheFeedsOrder() {
        val feed = parse(feed(item("b") + item("c") + item("a") + item("new", date = "Tue, 1 Dec 2026 12:00:00 GMT")))!!
        assertEquals(listOf("new", "b", "c", "a"), feed.episodes.map { it.title })
    }

    @Test
    fun skipsPicturesAndPrefersTheShowsItunesArtwork() {
        val art = "<image><url>https://e.com/small.png</url><title>Logo</title></image>" +
            "<itunes:image href=\"https://e.com/big.jpg\"/>"
        val feed = parse(feed(item("pic", "https://e.com/p.jpg", type = "image/jpeg") + item("a"), art))!!
        assertEquals("https://e.com/big.jpg", feed.podcast.artworkUrl)
        assertEquals("T", feed.podcast.title)
        assertEquals(listOf("a"), feed.episodes.map { it.title })
        val plain = parse(feed(item("a"), "<image><url>https://e.com/small.png</url></image>"))!!
        assertEquals("https://e.com/small.png", plain.podcast.artworkUrl)
    }

    @Test
    fun keepsTheNewestEpisodesOfALongOldestFirstFeed() {
        val start = Instant.parse("2000-01-01T00:00:00Z")
        val items = (0 until 2_000).joinToString("") { item("ep$it", date = start.plusSeconds(it * 86_400L).toString()) }
        val feed = parse(feed(items))!!
        assertEquals(150, feed.episodes.size)
        assertEquals("ep1999", feed.episodes.first().title)
        assertEquals("ep1850", feed.episodes.last().title)
        assertFalse(feed.partial)
    }

    @Test
    fun aFeedThatBreaksOffKeepsWhatWasRead() {
        val feed = parse(feed(item("a") + item("b")).substringBefore("</channel>") + "<item><title>cut")!!
        assertEquals(listOf("a", "b"), feed.episodes.map { it.title })
        assertTrue(feed.partial)
    }

    @Test
    fun readsAtomFeedsWithAudioLinks() {
        val feed = parse(
            "<feed xmlns=\"http://www.w3.org/2005/Atom\"><title>Atom show</title><entry><title>One</title><id>1</id>" +
                "<updated>2026-12-01T12:00:00Z</updated><link rel=\"enclosure\" type=\"audio/mpeg\" href=\"https://e.com/1.mp3\"/></entry></feed>",
        )!!
        assertEquals("Atom show", feed.podcast.title)
        assertEquals("https://e.com/1.mp3", feed.episodes.single().audioUrl)
    }

    private companion object {
        const val RSS = """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:content="http://purl.org/rss/1.0/modules/content/">
<channel>
  <title>Test Show</title>
  <link>https://example.com</link>
  <description><![CDATA[<p>A show about &amp; things.</p>]]></description>
  <itunes:author>Jane Doe</itunes:author>
  <itunes:image href="https://example.com/show.jpg"/>
  <itunes:category text="Technology"/>
  <item>
    <title>Episode One</title>
    <guid isPermaLink="false">ep-1</guid>
    <pubDate>Tue, 15 Dec 2026 10:00:00 +0000</pubDate>
    <itunes:duration>01:02:03</itunes:duration>
    <description><![CDATA[<p>Hello <b>world</b><br/>Second line &amp; more.</p>]]></description>
    <enclosure url="https://example.com/ep1.mp3" length="123" type="audio/mpeg"/>
  </item>
  <item>
    <title>Episode Two</title>
    <guid>ep-2</guid>
    <pubDate>Mon, 14 Dec 2026 10:00:00 GMT</pubDate>
    <itunes:duration>45:30</itunes:duration>
    <content:encoded><![CDATA[<p>Full <i>notes</i>.</p>]]></content:encoded>
    <itunes:image href="https://example.com/ep2.jpg"/>
    <enclosure url="https://example.com/ep2.m4a" type="audio/x-m4a"/>
  </item>
  <item>
    <title>No audio</title>
    <description>Skipped because it has no enclosure.</description>
  </item>
</channel>
</rss>
"""
    }
}
