package app.listen.podcast

import app.listen.podcast.data.OpmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpmlParserTest {
    private fun parse(text: String) = OpmlParser.parse(text.toByteArray().inputStream())

    @Test
    fun readsShowsInAndOutOfFolders() {
        val shows = parse(
            """<?xml version="1.0" encoding="UTF-8"?><opml version="2.0"><head><title>Mine</title></head><body>
              <outline text="Café" title="Café Talk" type="rss" xmlUrl="https://e.com/one.xml"/>
              <outline text="News"><outline text="Two" type="rss" xmlurl=" http://e.com/two.xml "/></outline>
              <outline type="rss" xmlUrl="https://e.com/untitled.xml" text=""/>
            </body></opml>""",
        )
        assertEquals(listOf("Café Talk", "Two", "https://e.com/untitled.xml"), shows.map { it.title })
        assertEquals("http://e.com/two.xml", shows[1].feedUrl)
        assertTrue(shows.all { it.id.startsWith("feed:") })
    }

    @Test
    fun acceptsUnescapedAmpersandsAndLeadingBlankLines() {
        val shows = parse(
            "\n\n<?xml version=\"1.0\"?><opml><body>" +
                "<outline text=\"Q&A &amp; more\" xmlUrl=\"https://e.com/feed?a=1&b=2&amp;c=3\"/></body></opml>",
        )
        assertEquals("https://e.com/feed?a=1&b=2&c=3", shows.single().feedUrl)
        assertEquals("Q&A & more", shows.single().title)
    }

    @Test
    fun skipsRepeatsAndUnusableLinks() {
        val shows = parse(
            """<opml><body><outline text="A" xmlUrl="https://e.com/a"/><outline text="A again" xmlUrl="http://www.e.com/a/"/>
              <outline text="B" xmlUrl="file:///etc/passwd"/><outline text="C" htmlUrl="https://e.com"/></body></opml>""",
        )
        assertEquals(listOf("A"), shows.map { it.title })
    }

    @Test
    fun otherFilesHaveNoShowsAndBrokenOnesKeepWhatWasRead() {
        assertTrue(parse("just some text").isEmpty())
        assertTrue(parse("").isEmpty())
        assertEquals(1, parse("""<opml><body><outline text="A" xmlUrl="https://e.com/a"/><outline tex""").size)
    }

    @Test
    fun readsUtf16Files() {
        val text = """<?xml version="1.0" encoding="UTF-16"?><opml><body><outline text="A" xmlUrl="https://e.com/a"/></body></opml>"""
        assertEquals("A", OpmlParser.parse(text.toByteArray(Charsets.UTF_16).inputStream()).single().title)
    }
}
