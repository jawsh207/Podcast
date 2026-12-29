package app.listen.podcast

import app.listen.podcast.data.DownloadRecord
import app.listen.podcast.data.Chapter
import app.listen.podcast.data.Episode
import app.listen.podcast.data.FeedStamp
import app.listen.podcast.data.LibraryFiles
import app.listen.podcast.data.MAX_PROGRESS
import app.listen.podcast.data.MAX_UNFOLLOWED_SHOWS
import app.listen.podcast.data.Podcast
import app.listen.podcast.data.Settings
import app.listen.podcast.data.ShowSettings
import app.listen.podcast.data.StoredState
import app.listen.podcast.data.arrivedSince
import app.listen.podcast.data.continueListening
import app.listen.podcast.data.findEpisode
import app.listen.podcast.data.lateIntroOf
import app.listen.podcast.data.newEpisodes
import app.listen.podcast.data.outroStartOf
import app.listen.podcast.data.playFrom
import app.listen.podcast.data.queueToRestore
import app.listen.podcast.data.speedOf
import app.listen.podcast.data.subscribed
import app.listen.podcast.data.unsubscribed
import app.listen.podcast.data.withFeed
import app.listen.podcast.data.withImported
import app.listen.podcast.data.withProgress
import app.listen.podcast.data.withRecent
import app.listen.podcast.data.withSearch
import app.listen.podcast.data.withShowSettings
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun show(id: String, link: String = "https://e.com/$id") = Podcast(id = id, title = "Show $id", feedUrl = link)

    private fun episode(id: String, show: String = "a", at: Long = 1L, length: Long = 3_600_000L) = Episode(
        id = id, podcastId = show, podcastTitle = "Show $show", podcastArtworkUrl = "https://e.com/art.jpg",
        title = "Episode $id", description = "Notes", publishedAt = at, durationMs = length,
        audioUrl = "https://e.com/$id.mp3", artworkUrl = "https://e.com/$id.jpg",
    )

    private fun full(): StoredState {
        val first = episode("a1")
        return StoredState(
            subscriptions = listOf(show("a").copy(subscribedAt = 5L)),
            podcastCache = mapOf("a" to show("a"), "b" to show("b")),
            episodesByPodcast = mapOf("a" to listOf(first), "b" to listOf(episode("b1", "b"))),
            discoverByTopic = mapOf("News" to listOf(show("n"))),
            playedIds = setOf("b1"),
            positions = mapOf("a1" to 60_000L),
            lastPlayed = mapOf("a1" to 9L),
            downloads = listOf(DownloadRecord(first, 3L, "/x/a1.mp3", 4L, 500L)),
            recent = listOf(first),
            searches = listOf("news", "tech"),
            feedStamps = mapOf("a" to FeedStamp("\"e\"", "Tue")),
        )
    }

    @Test
    fun libraryComesBackAsItWasSaved() {
        val directory = folder.newFolder()
        assertFalse(LibraryFiles(directory).exists())
        LibraryFiles(directory).write(StoredState(), full())
        assertTrue(LibraryFiles(directory).exists())
        assertEquals(full(), LibraryFiles(directory).read())
    }

    @Test
    fun savingProgressLeavesTheOtherFilesAlone() {
        val directory = folder.newFolder()
        val files = LibraryFiles(directory)
        files.write(StoredState(), full())
        val others = directory.walk().filter { it.isFile && it.name != "progress.json" }.toList()
        others.forEach { it.setLastModified(1_000_000L) }
        files.write(full(), full().withProgress("a1", 90_000L, 10L, null))
        assertTrue(others.all { it.lastModified() == 1_000_000L })
        assertEquals(90_000L, files.read().positions["a1"])
    }

    @Test
    fun anUnreadableFileIsSetAsideAndTheRestStillLoads() {
        val directory = folder.newFolder()
        LibraryFiles(directory).write(StoredState(), full())
        File(directory, "progress.json").writeText("{broken")
        val read = LibraryFiles(directory).read()
        assertEquals(full().subscriptions, read.subscriptions)
        assertTrue(read.positions.isEmpty())
        assertTrue(File(directory, "progress.json.corrupt").exists())
    }

    @Test
    fun aFeedKeepsTheIdItsShowAlreadyHas() {
        val old = StoredState().subscribed(show("itunes:1", "http://www.e.com/feed/"), 5L)
        val (next, feed) = old.withFeed(show("feed:x", "https://e.com/feed"), listOf(episode("e", "feed:x")), FeedStamp("1"))
        assertEquals("itunes:1", feed.podcast.id)
        assertEquals("itunes:1", next.episodesByPodcast.getValue("itunes:1").single().podcastId)
        assertEquals(5L, next.subscriptions.single().subscribedAt)
        assertEquals(1, next.subscribed(show("feed:y", "https://e.com/feed"), 9L).subscriptions.size)
    }

    @Test
    fun onlyTheMostRecentUnfollowedShowsStay() {
        var state = StoredState().subscribed(show("kept"), 1L)
        state = state.withFeed(show("kept"), listOf(episode("k", "kept")), FeedStamp("k")).first
        repeat(MAX_UNFOLLOWED_SHOWS + 5) { index ->
            state = state.withFeed(show("s$index"), listOf(episode("e$index", "s$index")), FeedStamp("$index")).first
        }
        assertEquals(MAX_UNFOLLOWED_SHOWS + 1, state.episodesByPodcast.size)
        assertEquals(MAX_UNFOLLOWED_SHOWS + 1, state.feedStamps.size)
        assertTrue("kept" in state.episodesByPodcast)
        assertFalse("s0" in state.podcastCache)
        assertTrue("s${MAX_UNFOLLOWED_SHOWS + 4}" in state.podcastCache)
    }

    @Test
    fun continueListeningIncludesShowsThatAreNotFollowed() {
        val state = StoredState()
            .withRecent(episode("x", "elsewhere")).withProgress("x", 600_000L, 1L, false)
            .withRecent(episode("done")).withProgress("done", 600_000L, 2L, true)
            .withRecent(episode("barely")).withProgress("barely", 3_000L, 3L, false)
        assertEquals(listOf("x"), state.continueListening().map { it.id })
        assertEquals("x", state.findEpisode("x")?.id)
    }

    @Test
    fun newEpisodesComeFromFollowedShowsNewestFirst() {
        val state = StoredState(
            subscriptions = listOf(show("a"), show("c")),
            episodesByPodcast = mapOf(
                "a" to listOf(episode("a1", at = 1L)),
                "b" to listOf(episode("b1", "b", at = 9L)),
                "c" to listOf(episode("c1", "c", at = 5L)),
            ),
        )
        assertEquals(listOf("c1", "a1"), state.newEpisodes(10).map { it.id })
        assertTrue(state.unsubscribed(show("a")).subscriptions.none { it.id == "a" })
    }

    @Test
    fun oldestProgressIsForgottenFirst() {
        var state = StoredState(
            lastPlayed = (1..MAX_PROGRESS).associate { "e$it" to it.toLong() },
            positions = (1..MAX_PROGRESS).associate { "e$it" to 1L },
            playedIds = setOf("e1"),
        )
        state = state.withProgress("new", 1L, 1_000_000L, null)
        assertFalse("e1" in state.positions)
        assertTrue("e1" in state.playedIds)
        assertTrue("new" in state.positions)
    }

    @Test
    fun importingFollowsOnlyNewShowsAndKeepsWhatIsKnown() {
        val state = StoredState(
            subscriptions = listOf(show("itunes:1", "https://e.com/followed")),
            podcastCache = mapOf("itunes:2" to show("itunes:2", "https://e.com/known").copy(author = "Host")),
        )
        val next = state.withImported(
            listOf(
                show("feed:a", "http://www.e.com/followed/"), show("feed:b", "https://e.com/known"),
                show("feed:c", "https://e.com/new"), show("feed:d", "http://e.com/new"),
            ),
            at = 7L,
        )
        assertEquals(listOf("itunes:1", "itunes:2", "feed:c"), next.subscriptions.map { it.id })
        assertEquals("Host", next.subscriptions[1].author)
        assertEquals(listOf(7L, 7L), next.subscriptions.drop(1).map { it.subscribedAt })
        assertTrue("feed:c" in next.podcastCache)
        assertTrue(next === next.withImported(listOf(show("feed:z", "https://e.com/new")), at = 9L))
    }

    @Test
    fun searchesAreKeptOnceLatestFirst() {
        val state = StoredState().withSearch("news").withSearch("tech").withSearch(" News ").withSearch("  ")
        assertEquals(listOf("News", "tech"), state.searches)
    }

    @Test
    fun theQueueComesBackWithChapters() {
        val directory = folder.newFolder()
        val queue = listOf(
            episode("q1").copy(chapters = listOf(Chapter(0, "Intro"), Chapter(5_000, "Main"))),
            episode("q2").copy(chaptersUrl = "https://e.com/q2.json"),
        )
        LibraryFiles(directory).write(StoredState(), StoredState(queue = queue))
        val read = LibraryFiles(directory).read()
        assertEquals(queue, read.queue)
        assertEquals("q2", read.findEpisode("q2")?.id)
    }

    @Test
    fun aFinishedEpisodeIsNotRestored() {
        val state = StoredState(queue = listOf(episode("q1"), episode("q2")))
        assertEquals(listOf("q1", "q2"), state.queueToRestore().map { it.id })
        assertEquals(listOf("q2"), state.copy(playedIds = setOf("q1")).queueToRestore().map { it.id })
        // One further on was queued on purpose, played or not.
        assertEquals(listOf("q1", "q2"), state.copy(playedIds = setOf("q2")).queueToRestore().map { it.id })
        assertTrue(StoredState().queueToRestore().isEmpty())
    }

    @Test
    fun onlyEpisodesNewerThanTheKnownOnesCountAsArrived() {
        val before = StoredState(
            subscriptions = listOf(show("a"), show("b"), show("c")),
            episodesByPodcast = mapOf(
                "a" to listOf(episode("a2", at = 20L), episode("a1", at = 10L)), "c" to listOf(episode("c1", "c", at = 5L)),
            ),
        )
        val after = before.copy(
            episodesByPodcast = mapOf(
                "a" to listOf(episode("a3", at = 30L), episode("a2", at = 20L), episode("old", at = 2L)),
                "b" to listOf(episode("b1", "b", at = 99L)),
                "c" to listOf(episode("c2", "c", at = 40L), episode("c1", "c", at = 5L)),
            ),
        )
        assertEquals(listOf("c2", "a3"), after.arrivedSince(before).map { it.id })
        assertTrue(after.arrivedSince(after).isEmpty())
    }

    @Test
    fun aShowCanHaveItsOwnSpeed() {
        val state = StoredState(settings = Settings(speed = 1.5f)).withShowSettings("a", ShowSettings(speed = 1f))
        assertEquals(1f, state.speedOf("a"))
        assertEquals(1.5f, state.speedOf("b"))
        assertEquals(1.5f, state.speedOf(null))
        assertTrue(state.withShowSettings("a", ShowSettings()).showSettings.isEmpty())
    }

    @Test
    fun theIntroIsSkippedUnlessTheEpisodeWasStarted() {
        val state = StoredState().withShowSettings("a", ShowSettings(introSeconds = 30))
        val fresh = episode("a1")
        assertEquals(30_000L, state.playFrom(fresh))
        assertEquals(0L, state.playFrom(episode("b1", "b")))
        assertEquals(5_000L, state.withProgress("a1", 5_000L, 1L, null).playFrom(fresh))
        assertEquals(30_000L, state.withProgress("a1", 900_000L, 1L, true).playFrom(fresh))
        // Too short to lose that much.
        assertEquals(0L, state.playFrom(episode("a3", length = 40_000L)))
    }

    @Test
    fun theIntroWaitsForTheLengthWhenTheFeedLeavesItOut() {
        val state = StoredState().withShowSettings("a", ShowSettings(introSeconds = 30))
        val unknown = episode("a2", length = 0L)
        assertEquals(0L, state.playFrom(unknown))
        assertEquals(30_000L, state.lateIntroOf(unknown, 600_000L))
        assertEquals(0L, state.lateIntroOf(unknown, 20_000L))
        assertEquals(0L, state.lateIntroOf(unknown, -1L))
        assertEquals(0L, state.lateIntroOf(episode("b1", "b", length = 0L), 600_000L))
        // Known from the feed, so it was dealt with when it started.
        assertEquals(0L, state.lateIntroOf(episode("a1"), 600_000L))
    }

    @Test
    fun theOutroStartsThatLongBeforeTheEnd() {
        val state = StoredState().withShowSettings("a", ShowSettings(introSeconds = 30, outroSeconds = 60))
        assertEquals(540_000L, state.outroStartOf(episode("a1"), 600_000L))
        assertNull(state.outroStartOf(episode("a1"), 0L))
        assertNull(state.outroStartOf(episode("a1"), 170_000L))
        assertNull(state.outroStartOf(episode("b1", "b"), 600_000L))
        assertNull(state.withShowSettings("a", ShowSettings(introSeconds = 30)).outroStartOf(episode("a1"), 600_000L))
    }

    @Test
    fun onlySkippingTheIntroIsntListening() {
        val state = StoredState(recent = listOf(episode("a1"))).withShowSettings("a", ShowSettings(introSeconds = 30))
        assertTrue(state.withProgress("a1", 32_000L, 1L, false).continueListening().isEmpty())
        assertEquals(1, state.withProgress("a1", 45_000L, 1L, false).continueListening().size)
    }

    @Test
    fun feedsAreReadAgainAfterAnUpdateThatKeepsMore() {
        val directory = folder.newFolder()
        LibraryFiles(directory).write(StoredState(), full())
        val library = File(directory, "library.json")
        library.writeText(library.readText().replace(Regex("\"feedReader\":\\d+,?"), "").replace(",}", "}"))
        val read = LibraryFiles(directory).read()
        assertTrue(read.feedStamps.isEmpty())
        assertEquals(full().subscriptions, read.subscriptions)
    }
}
