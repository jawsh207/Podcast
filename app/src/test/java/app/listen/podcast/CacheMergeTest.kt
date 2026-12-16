package app.listen.podcast

import app.listen.podcast.data.Episode
import app.listen.podcast.data.Podcast
import app.listen.podcast.data.discoverKey
import app.listen.podcast.data.mergeEpisodes
import app.listen.podcast.data.mergePodcast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CacheMergeTest {
    private fun episode(
        id: String,
        publishedAt: Long,
        title: String = id,
        description: String = "Notes",
        durationMs: Long = 60_000L,
    ) = Episode(
        id = id,
        podcastId = "itunes:1",
        podcastTitle = "Test Show",
        podcastArtworkUrl = "https://example.com/show.jpg",
        title = title,
        description = description,
        publishedAt = publishedAt,
        durationMs = durationMs,
        audioUrl = "https://example.com/$id.mp3",
    )

    @Test
    fun addsNewEpisodesUpdatesSavedOnesAndKeepsOlderOnes() {
        val cached = listOf(
            episode("ep-b", 200L),
            episode("ep-a", 100L),
        )
        val fresh = listOf(
            episode("ep-c", 300L),
            episode("ep-b", 200L, title = "Updated title"),
        )

        val merged = mergeEpisodes(cached, fresh)

        assertEquals(listOf("ep-c", "ep-b", "ep-a"), merged.map { it.id })
        assertEquals("Updated title", merged[1].title)
        assertEquals("Notes", merged[0].description)
    }

    @Test
    fun emptyFeedKeepsSavedEpisodes() {
        val cached = listOf(episode("ep-a", 100L))
        assertEquals(cached, mergeEpisodes(cached, emptyList()))
    }

    @Test
    fun keepsSavedDetailsWhenFreshEpisodeFieldsAreBlank() {
        val cached = episode("ep-a", 100L, description = "Saved notes", durationMs = 1_234L)
            .copy(artworkUrl = "https://example.com/art.jpg")
        val fresh = cached.copy(
            title = "New title",
            description = "",
            durationMs = 0L,
            artworkUrl = "",
        )

        val merged = mergeEpisodes(listOf(cached), listOf(fresh))

        assertEquals(1, merged.size)
        assertEquals("New title", merged[0].title)
        assertEquals("Saved notes", merged[0].description)
        assertEquals(1_234L, merged[0].durationMs)
        assertEquals("https://example.com/art.jpg", merged[0].artworkUrl)
    }

    @Test
    fun blankFreshEpisodeFieldsFallBackToSavedOnes() {
        val cached = episode(
            "ep-a",
            100L,
            title = "Saved title",
            description = "Saved notes",
            durationMs = 1_234L,
        ).copy(
            podcastTitle = "Saved show",
            podcastArtworkUrl = "https://example.com/show.jpg",
            artworkUrl = "https://example.com/art.jpg",
        )
        val fresh = cached.copy(
            podcastId = "",
            podcastTitle = "",
            podcastArtworkUrl = "",
            title = "",
            description = "",
            publishedAt = 0L,
            durationMs = 0L,
            audioUrl = "",
            artworkUrl = "",
        )

        assertEquals(listOf(cached), mergeEpisodes(listOf(cached), listOf(fresh)))
    }

    @Test
    fun freshEpisodeValuesWinWhenPresent() {
        val cached = episode("ep-a", 100L, description = "Old notes")
        val fresh = cached.copy(
            title = "New title",
            description = "New notes",
            publishedAt = 300L,
            durationMs = 90_000L,
        )

        val merged = mergeEpisodes(listOf(cached), listOf(fresh), limit = 3)

        assertEquals(1, merged.size)
        assertEquals("New title", merged[0].title)
        assertEquals("New notes", merged[0].description)
        assertEquals(300L, merged[0].publishedAt)
        assertEquals(90_000L, merged[0].durationMs)
    }

    @Test
    fun capsSavedEpisodesToTheNewest() {
        val cached = (1..5).map { index -> episode("old-$index", index.toLong()) }
        val fresh = (6..10).map { index -> episode("new-$index", index.toLong()) }

        val merged = mergeEpisodes(cached, fresh, limit = 3)

        assertEquals(listOf("new-10", "new-9", "new-8"), merged.map { it.id })
    }

    @Test
    fun mergesPodcastDetailsAndKeepsBlankSavedFields() {
        val cached = Podcast(
            id = "itunes:1",
            title = "Old title",
            author = "Host",
            description = "Saved notes",
            artworkUrl = "https://example.com/art.jpg",
            feedUrl = "https://example.com/feed.xml",
            category = "Technology",
            subscribedAt = 42L,
        )
        val fresh = Podcast(
            id = "itunes:1",
            title = "New title",
            author = "",
            description = "",
            artworkUrl = "",
            feedUrl = "https://example.com/feed.xml",
            category = "",
        )

        val merged = mergePodcast(cached, fresh)

        assertEquals("New title", merged.title)
        assertEquals("Host", merged.author)
        assertEquals("Saved notes", merged.description)
        assertEquals("https://example.com/art.jpg", merged.artworkUrl)
        assertEquals("Technology", merged.category)
        assertEquals(42L, merged.subscribedAt)
    }

    @Test
    fun freshPodcastDetailsWinAndZeroSubscriptionTimeFallsBack() {
        val cached = Podcast(
            id = "itunes:1",
            title = "Old title",
            description = "Old notes",
            feedUrl = "https://example.com/feed.xml",
            category = "Technology",
            subscribedAt = 0L,
        )
        val fresh = Podcast(
            id = "itunes:1",
            title = "New title",
            description = "New notes",
            feedUrl = "https://example.com/new-feed.xml",
            category = "Science",
            subscribedAt = 42L,
        )

        val merged = mergePodcast(cached, fresh)

        assertEquals("New title", merged.title)
        assertEquals("New notes", merged.description)
        assertEquals("https://example.com/new-feed.xml", merged.feedUrl)
        assertEquals("Science", merged.category)
        assertEquals(42L, merged.subscribedAt)
    }

    @Test
    fun keysTopChartAndTopicsSeparately() {
        assertNotEquals(discoverKey(null), discoverKey("News"))
        assertNotEquals(discoverKey("News"), discoverKey("Comedy"))
    }
}
