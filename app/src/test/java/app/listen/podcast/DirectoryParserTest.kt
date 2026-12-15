package app.listen.podcast

import app.listen.podcast.data.DirectoryListing
import app.listen.podcast.data.DirectoryParser
import app.listen.podcast.data.Podcast
import app.listen.podcast.data.TOPICS
import app.listen.podcast.data.rankForTopic
import app.listen.podcast.data.sha1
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
    fun readsTrendingFeedsInOrderWithoutDeadOnes() {
        val found = DirectoryParser.parseFeeds(
            """{"status":"true","feeds":[
              {"id":9,"url":"https://example.com/b.xml","title":"B","author":"Host B","image":"https://example.com/b.png",
               "artwork":"","itunesId":null,"description":"<p>About B</p>","categories":{"55":"News","59":"Politics"}},
              {"id":8,"url":"https://example.com/dead.xml","title":"Dead","dead":1},
              {"id":7,"url":"https://example.com/a.xml","title":"A","itunesId":42,"categories":null}
            ]}""",
        )
        assertEquals(listOf("B", "A"), found.map { it.podcast.title })
        assertEquals("https://example.com/b.png", found[0].podcast.artworkUrl)
        assertEquals("About B", found[0].podcast.description)
        assertEquals(listOf("News", "Politics"), found[0].genres)
        assertEquals("itunes:42", found[1].podcast.id)
    }

    @Test
    fun answersWithoutResultsAreEmpty() {
        assertTrue(DirectoryParser.parseSearch("{}").isEmpty())
        assertTrue(DirectoryParser.parseFeeds("""{"status":"true","feeds":[]}""").isEmpty())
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

    @Test
    fun signsRequestsWithSha1() {
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", sha1("abc"))
    }
}
