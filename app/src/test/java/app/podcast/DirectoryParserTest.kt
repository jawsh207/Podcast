package app.podcast

import app.podcast.data.DirectoryParser
import app.podcast.data.isFeedUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryParserTest {
    @Test
    fun parsesSearchResultsAndSkipsEntriesWithoutFeeds() {
        val shows = DirectoryParser.parseLookup(SEARCH_JSON)
        assertEquals(2, shows.size)
        assertEquals("itunes:123", shows[0].id)
        assertEquals("Show One", shows[0].title)
        assertEquals("Host One", shows[0].author)
        assertEquals("https://example.com/one.jpg", shows[0].artworkUrl)
        assertEquals("https://example.com/one.xml", shows[0].feedUrl)
        assertEquals("Technology", shows[0].category)
        assertEquals("Show Two", shows[1].title)
    }

    @Test
    fun joinsTopChartOrderWithLookupDetails() {
        val top = DirectoryParser.parseTop(TOP_JSON)
        assertEquals(listOf("itunes:1", "itunes:2"), top.map { it.id })
        assertEquals(listOf("News", "Comedy"), top.map { it.category })

        // The lookup lists id 1 before id 2, but the chart order (2 before 1) is reversed here
        // on purpose: whatever the lookup order, enrichTop must keep the chart's order.
        val shows = DirectoryParser.enrichTop(top, LOOKUP_JSON)
        assertEquals(listOf("itunes:1", "itunes:2"), shows.map { it.id })
        assertEquals("First Show", shows[0].title)
        assertEquals("News", shows[0].category)
        assertEquals("Second Show", shows[1].title)
        assertEquals("Comedy", shows[1].category)
    }

    @Test
    fun validatesFeedLinks() {
        assertTrue(isFeedUrl("https://example.com/feed.xml"))
        assertTrue(isFeedUrl("http://example.com/rss"))
        assertFalse(isFeedUrl("example.com/feed.xml"))
        assertFalse(isFeedUrl("https://"))
        assertFalse(isFeedUrl("not a link"))
    }

    private companion object {
        const val SEARCH_JSON = """
        {
          "resultCount": 3,
          "results": [
            {
              "collectionId": 123,
              "collectionName": "Show One",
              "artistName": "Host One",
              "artworkUrl600": "https://example.com/one.jpg",
              "feedUrl": "https://example.com/one.xml",
              "primaryGenreName": "Technology"
            },
            {
              "collectionId": 456,
              "trackName": "Show Two",
              "artistName": "Host Two",
              "artworkUrl100": "https://example.com/two.jpg",
              "feedUrl": "https://example.com/two.xml"
            },
            {
              "collectionId": 789,
              "collectionName": "No Feed",
              "artistName": "Nobody"
            }
          ]
        }
        """

        const val TOP_JSON = """
        {
          "feed": {
            "results": [
              { "id": "1", "name": "First Show", "genres": [{ "name": "News" }] },
              { "id": "2", "name": "Second Show", "genres": [{ "name": "Comedy" }] }
            ]
          }
        }
        """

        // Deliberately in a different order than the chart, to check that chart order wins.
        const val LOOKUP_JSON = """
        {
          "resultCount": 3,
          "results": [
            {
              "collectionId": 1,
              "collectionName": "First Show",
              "artistName": "Host A",
              "artworkUrl600": "https://example.com/1.jpg",
              "feedUrl": "https://example.com/1.xml",
              "primaryGenreName": "News"
            },
            {
              "collectionId": 2,
              "collectionName": "Second Show",
              "artistName": "Host B",
              "artworkUrl600": "https://example.com/2.jpg",
              "feedUrl": "https://example.com/2.xml",
              "primaryGenreName": "Comedy"
            },
            {
              "collectionId": 3,
              "collectionName": "Not In Chart",
              "artistName": "Host C",
              "feedUrl": "https://example.com/3.xml"
            }
          ]
        }
        """
    }
}
