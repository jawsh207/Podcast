package app.podcast

import app.podcast.data.FeedParser
import app.podcast.data.Podcast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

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
