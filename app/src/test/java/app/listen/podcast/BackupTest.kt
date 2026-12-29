package app.listen.podcast

import app.listen.podcast.data.Backup
import app.listen.podcast.data.BackupProblem
import app.listen.podcast.data.BackgroundRefresh
import app.listen.podcast.data.DownloadRecord
import app.listen.podcast.data.Episode
import app.listen.podcast.data.FeedStamp
import app.listen.podcast.data.LibraryFiles
import app.listen.podcast.data.Podcast
import app.listen.podcast.data.Settings
import app.listen.podcast.data.StoredState
import app.listen.podcast.data.ThemeMode
import app.listen.podcast.data.finishedDownloads
import app.listen.podcast.data.restored
import app.listen.podcast.data.toDownloadSince
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import app.listen.podcast.data.ShowSettings
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun show(id: String, link: String = "https://e.com/$id") = Podcast(id = id, title = "Show $id", feedUrl = link, subscribedAt = 7L)

    private fun episode(id: String, show: String = "a", at: Long = 1L) = Episode(
        id = id, podcastId = show, podcastTitle = "Show $show", podcastArtworkUrl = "", title = "Episode $id",
        description = "", publishedAt = at, durationMs = 60_000L, audioUrl = "https://e.com/$id.mp3",
    )

    private fun download(id: String, at: Long) = DownloadRecord(episode(id), downloadId = 1L, localPath = "/x/$id", requestedAt = at)

    private val library = StoredState(
        subscriptions = listOf(show("a"), show("b")),
        autoDownload = setOf("b"),
        showSettings = mapOf("a" to ShowSettings(speed = 1.25f, introSeconds = 30), "b" to ShowSettings(outroSeconds = 60)),
        playedIds = setOf("a1"),
        positions = mapOf("a2" to 1_234L),
        lastPlayed = mapOf("a2" to 99L),
        recent = listOf(episode("a2"), episode("a1")),
        queue = listOf(episode("a2"), episode("b1", "b")),
        searches = listOf("tea", "maps"),
        settings = Settings(
            ThemeMode.Dark, wifiOnlyDownloads = false, skipBackSeconds = 10, skipForwardSeconds = 45, speed = 1.5f,
            refreshOnOpen = false, backgroundRefresh = BackgroundRefresh.EveryDay, notifyNewEpisodes = true,
            autoDownloadAll = true, deleteFinished = true, skipSilence = true,
        ),
    )

    private fun problemWith(text: String): BackupProblem = try {
        Backup.read(text)
        fail("This should not be readable")
        throw AssertionError()
    } catch (problem: BackupProblem) {
        problem
    }

    @Test
    fun aBackupHasEverythingItShould() {
        val back = Backup.read(Backup.write(library, 5L))
        assertEquals(5L, back.savedAt)
        assertEquals(library, back.state)
        assertEquals(StoredState(), Backup.read(Backup.write(StoredState(), 5L)).state)
    }

    @Test
    fun otherFilesAreRefused() {
        assertFalse(problemWith("<opml/>").newer)
        assertFalse(problemWith("{}").newer)
        assertFalse(problemWith("""{"app":"something.else","backup":1}""").newer)
        assertTrue(problemWith("""{"app":"app.listen.podcast","backup":99}""").newer)
    }

    @Test
    fun oddSettingsKeepTheirUsualValues() {
        val read = Backup.read(
            """{"app":"app.listen.podcast","backup":1,"settings":{"theme":"Pink","speed":90,"skipBackSeconds":-4}}""",
        )
        assertEquals(Settings(), read.state.settings)
        val shows = Backup.read(
            """{"app":"app.listen.podcast","backup":1,"showSettings":{"a":{"speed":90,"intro":-4},"b":{"intro":15,"outro":9999},"c":7}}""",
        )
        assertEquals(mapOf("b" to ShowSettings(introSeconds = 15)), shows.state.showSettings)
    }

    @Test
    fun restoringReplacesTheLibraryButKeepsDownloads() {
        val here = StoredState(
            // The same show as "a", found under another id.
            subscriptions = listOf(show("other", "http://www.e.com/a/"), show("c")),
            podcastCache = listOf(show("other", "http://www.e.com/a/"), show("c")).associateBy { it.id },
            episodesByPodcast = mapOf("other" to listOf(episode("x", "other")), "b" to listOf(episode("b1", "b"))),
            feedStamps = mapOf("other" to FeedStamp("1")),
            playedIds = setOf("gone"),
            downloads = listOf(download("d", 1L)),
        )
        val after = here.restored(library)
        assertEquals(library.subscriptions, after.subscriptions)
        assertEquals(setOf("a1"), after.playedIds)
        assertEquals(library.queue, after.queue)
        assertEquals(library.settings, after.settings)
        assertEquals(library.showSettings, after.showSettings)
        assertEquals(here.downloads, after.downloads)
        assertFalse("other" in after.podcastCache || "other" in after.episodesByPodcast || "other" in after.feedStamps)
        assertTrue("b" in after.episodesByPodcast)
    }

    @Test
    fun theLibraryRemembersWhichShowsDownload() {
        val directory = folder.newFolder()
        LibraryFiles(directory).write(StoredState(), StoredState(autoDownload = setOf("a")))
        LibraryFiles(directory).write(StoredState(autoDownload = setOf("a")), StoredState(autoDownload = setOf("a", "b")))
        assertEquals(setOf("a", "b"), LibraryFiles(directory).read().autoDownload)
    }

    @Test
    fun theLibraryRemembersHowShowsArePlayed() {
        val directory = folder.newFolder()
        val chosen = StoredState(showSettings = mapOf("a" to ShowSettings(speed = 1.75f, introSeconds = 45, outroSeconds = 10)))
        LibraryFiles(directory).write(StoredState(), chosen)
        assertEquals(chosen.showSettings, LibraryFiles(directory).read().showSettings)
        LibraryFiles(directory).write(chosen, StoredState())
        assertTrue(LibraryFiles(directory).read().showSettings.isEmpty())
    }

    @Test
    fun onlyChosenShowsDownloadTheirNewestEpisodes() {
        val before = StoredState(
            subscriptions = listOf(show("a"), show("b")),
            episodesByPodcast = mapOf("a" to listOf(episode("a1")), "b" to listOf(episode("b1", "b"))),
            downloads = listOf(download("a9", 1L)),
        )
        val after = before.copy(
            episodesByPodcast = mapOf(
                "a" to (1..6).map { episode("a${it + 4}", at = 10L + it) },
                "b" to listOf(episode("b2", "b", at = 50L)),
            ),
        )
        assertTrue(after.toDownloadSince(before).isEmpty())
        // a10, a9 and a8 are the newest three; a9 is here already.
        assertEquals(listOf("a10", "a8"), after.copy(autoDownload = setOf("a")).toDownloadSince(before).map { it.id })
        val all = after.copy(settings = Settings(autoDownloadAll = true))
        assertEquals(setOf("a10", "a8", "b2"), all.toDownloadSince(before).map { it.id }.toSet())
    }

    @Test
    fun finishedDownloadsGoOnlyWhenTheyShould() {
        val state = StoredState(
            downloads = listOf(download("done", 10L), download("again", 10L), download("loaded", 10L), download("unplayed", 10L)),
            playedIds = setOf("done", "again", "loaded"),
            // "again" was downloaded after it had been played, to hear it once more.
            lastPlayed = mapOf("done" to 20L, "again" to 5L, "loaded" to 20L),
            queue = listOf(episode("loaded")),
        )
        assertTrue(state.finishedDownloads().isEmpty())
        val on = state.copy(settings = Settings(deleteFinished = true))
        assertEquals(listOf("done"), on.finishedDownloads())
        assertEquals(listOf("done", "loaded"), on.finishedDownloads(loaded = emptyList()))
    }
}
