package app.listen.podcast

import app.listen.podcast.data.Chapter
import app.listen.podcast.data.FeedParser
import app.listen.podcast.data.OpmlParser
import app.listen.podcast.data.OpmlWriter
import app.listen.podcast.data.Podcast
import app.listen.podcast.data.indexAt
import app.listen.podcast.data.parseChapterFile
import app.listen.podcast.data.parseChapterTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaptersTest {
    private val show = Podcast("show", "Show", feedUrl = "https://example.com/feed")

    @Test
    fun readsAChapterFile() {
        val chapters = parseChapterFile(
            """{"version":"1.2.0","chapters":[
                {"startTime":90.5,"title":"Second"},{"startTime":0,"title":" Intro "},
                {"startTime":120,"title":"Hidden","toc":false},{"startTime":200},{"title":"No time"}]}""",
        )
        assertEquals(listOf(Chapter(0, "Intro"), Chapter(90_500, "Second")), chapters)
        assertTrue(parseChapterFile("<html>Not found</html>").isEmpty())
        assertTrue(parseChapterFile("{}").isEmpty())
    }

    @Test
    fun readsChapterTimes() {
        assertEquals(3_723_500L, parseChapterTime("01:02:03.500"))
        assertEquals(123_000L, parseChapterTime("2:03"))
        assertEquals(45_250L, parseChapterTime("45.25"))
        assertNull(parseChapterTime("soon"))
        assertNull(parseChapterTime("1:2:3:4"))
    }

    @Test
    fun findsTheChapterPlaying() {
        val chapters = listOf(Chapter(1_000, "A"), Chapter(60_000, "B"))
        assertEquals(-1, chapters.indexAt(500))
        assertEquals(0, chapters.indexAt(59_999))
        assertEquals(1, chapters.indexAt(60_000))
    }

    @Test
    fun readsChaptersFromFeeds() {
        val feed = FeedParser.parse(
            """<rss xmlns:podcast="https://podcastindex.org/namespace/1.0" xmlns:psc="http://podlove.org/simple-chapters">
              <channel><title>Show</title>
              <item><title>Linked</title><guid>1</guid><enclosure url="https://example.com/1.mp3" type="audio/mpeg"/>
                <podcast:chapters url="https://example.com/1.json" type="application/json+chapters"/></item>
              <item><title>Inline</title><guid>2</guid><enclosure url="https://example.com/2.mp3" type="audio/mpeg"/>
                <psc:chapters><psc:chapter start="00:01:00" title="Main"/><psc:chapter start="0" title="Hello"/></psc:chapters></item>
              <item><title>None</title><guid>3</guid><enclosure url="https://example.com/3.mp3" type="audio/mpeg"/></item>
              </channel></rss>""".toByteArray(),
            show,
        )!!
        val byTitle = feed.episodes.associateBy { it.title }
        assertEquals("https://example.com/1.json", byTitle.getValue("Linked").chaptersUrl)
        assertEquals(listOf(Chapter(0, "Hello"), Chapter(60_000, "Main")), byTitle.getValue("Inline").chapters)
        assertTrue(byTitle.getValue("None").chapters.isEmpty() && byTitle.getValue("None").chaptersUrl.isEmpty())
    }

    @Test
    fun readsOlderEpisodesOnlyWhenAsked() {
        val items = (1..700).joinToString("") {
            "<item><title>E$it</title><guid>$it</guid><enclosure url=\"https://example.com/$it.mp3\" type=\"audio/mpeg\"/></item>"
        }
        val feed = "<rss><channel><title>Show</title>$items</channel></rss>".toByteArray()
        assertEquals(FeedParser.USUAL_EPISODES, FeedParser.parse(feed, show)!!.episodes.size)
        assertEquals(700, FeedParser.parse(feed, show, FeedParser.ALL_EPISODES)!!.episodes.size)
    }

    @Test
    fun exportedShowsCanBeImportedAgain() {
        val shows = listOf(
            show.copy(title = "Q&A <\"live\">", feedUrl = "https://example.com/feed?a=1&b=2"),
            show.copy(id = "2", title = "Café ☕\u0001", feedUrl = "https://example.org/2"),
        )
        val back = OpmlParser.parse(OpmlWriter.write(shows).byteInputStream())
        assertEquals(listOf("Q&A <\"live\">", "Café ☕"), back.map { it.title })
        assertEquals(shows.map { it.feedUrl }, back.map { it.feedUrl })
        assertTrue(OpmlParser.parse(OpmlWriter.write(emptyList()).byteInputStream()).isEmpty())
    }
}
