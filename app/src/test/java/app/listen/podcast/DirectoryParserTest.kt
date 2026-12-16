package app.listen.podcast

import app.listen.podcast.data.DirectoryListing
import app.listen.podcast.data.DirectoryParser
import app.listen.podcast.data.Podcast
import app.listen.podcast.data.TOPICS
import app.listen.podcast.data.fillUp
import app.listen.podcast.data.rankForTopic
import app.listen.podcast.data.topicNamed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryParserTest {
    @Test
    fun readsSearchResultsAndSkipsShowsWithoutFeeds() {
        val found = DirectoryParser.parseSearch(
            """{"resultCount":4,"results":[
              {"collectionId":123,"collectionName":"Show One","artistName":"Host One",
               "artworkUrl600":"https://example.com/one.jpg","feedUrl":"https://example.com/one.xml",
               "primaryGenreName":"","genres":["TV & Film","Podcats"]},
              {"collectionId":null,"trackName":"Show Two","artistName":null,
               "artworkUrl100":"https://example.com/two.jpg","feedUrl":"https://example.com/two.xml"},
              {"collectionId":789,"collectionName":"No Feed","artistName":"Nobody"},
              {"collectionId":123,"collectionName":"Repeat","feedUrl":"https://example.com/other.xml"}
            ]}""",
        )
        assertEquals(listOf("Show One", "Show Two"), found.map { it.podcast.title })
        val first = found[0].podcast
        assertEquals("itunes:123", first.id)
        assertEquals("Host One", first.author)
        assertEquals("https://example.com/one.jpg", first.artworkUrl)
        assertEquals("TV & Film", first.category)
        assertTrue(found[1].podcast.id.startsWith("feed:"))
        assertEquals("", found[1].podcast.author)
    }

    @Test
    fun readsTheListsOfWellKnownShows() {
        val charts = DirectoryParser.parseCharts(
            """{"made":1,"wellKnown":[
              {"title":"B","author":"Host B","feed":"https://example.com/b.xml","image":"https://example.com/b.png",
               "itunesId":42,"categories":["true crime","news"]},
              {"title":"","feed":"https://example.com/untitled.xml"},{"title":"No feed"}],
              "topics":{"News":[{"title":"A","feed":"http://example.com/a.xml","itunesId":0}]}}""",
        )
        val first = charts.wellKnown.single()
        assertEquals("itunes:42", first.id)
        assertEquals("True crime", first.category)
        assertEquals("https://example.com/b.png", first.artworkUrl)
        assertEquals(listOf("A"), charts.topics.getValue("News").map { it.title })
        assertTrue(DirectoryParser.parseCharts("{}").wellKnown.isEmpty())
    }

    @Test
    fun topicsStartWithWellKnownShowsAndDontRepeatThem() {
        fun show(id: String, link: String) = Podcast(id = id, title = id, feedUrl = link)
        val known = listOf(show("itunes:1", "https://e.com/one"), show("itunes:2", "https://e.com/two"))
        val found = listOf(
            show("itunes:2", "https://elsewhere.com/two"), show("feed:x", "http://www.e.com/one/"),
            show("feed:y", "https://e.com/three"),
        )
        assertEquals(listOf("itunes:1", "itunes:2", "feed:y"), fillUp(known, found).map { it.id })
        assertEquals(found, fillUp(emptyList(), found))
    }

    @Test
    fun answersWithoutResultsAreEmpty() {
        assertTrue(DirectoryParser.parseSearch("{}").isEmpty())
    }

    @Test
    fun topicsPreferProperlyFiledShows() {
        fun listing(name: String, vararg genres: String) =
            DirectoryListing(Podcast(id = name, title = name, feedUrl = "https://e.com/$name"), genres.toList())
        val health = topicNamed("Health & Fitness")!!
        val few = listOf(listing("title only"), listing("filed", "Fitness"))
        assertEquals(listOf("filed", "title only"), rankForTopic(health, few).map { it.title })
        val many = few + (1..8).map { listing("more $it", "Health & Fitness") }
        assertEquals(9, rankForTopic(health, many).size)
        assertEquals(TOPICS.size, TOPICS.map { it.name }.toSet().size)
    }
}
