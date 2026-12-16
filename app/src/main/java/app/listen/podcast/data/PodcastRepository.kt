package app.listen.podcast.data

import android.content.Context
import android.net.Uri
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** How a refresh of the followed shows went. */
data class RefreshResult(val updated: Int, val failed: Int)

/** How an import went: the shows it added, and how many the file had in all. */
data class ImportResult(val added: List<Podcast>, val found: Int)

/** One place for the directory, RSS feeds, the saved library and downloads. */
class PodcastRepository private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val store = PodcastStore.get(context)
    private val api = PodcastApi()

    /** Changes that nobody waits for, saved one after the other in the order they were made. */
    private val edits = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val editOrder = Mutex()

    /** Keeps the Explore tab from sending the directory a burst of requests. */
    private val directoryGate = Semaphore(2)

    private val chartsLock = Mutex()
    private var charts: Charts? = null
    private var chartsAt = 0L

    /** Episodes used since the app started that may not be saved anywhere, such as a show's older ones. */
    private val inUse = ConcurrentHashMap<String, Episode>()
    private val chapterFiles = ConcurrentHashMap<String, List<Chapter>>()

    val downloads = Downloads(context, store)
    val state = store.state
    val ready = store.ready

    init {
        edits.launch { deleteFinishedDownloads() }
    }

    suspend fun load(): Boolean = store.load()

    /** Deletes played downloads when that's turned on: at the start, then as episodes are finished. */
    private suspend fun deleteFinishedDownloads() {
        if (!store.load()) return
        // An episode that had ended isn't loaded again, so its file can go now.
        state.value.let { it.finishedDownloads(it.queueToRestore()) }.forEach(downloads::remove)
        state.map { it.finishedDownloads() }.distinctUntilChanged().collect { it.forEach(downloads::remove) }
    }

    /** Saves a change in the background. It is completed even if the screen that asked goes away. */
    fun edit(change: (StoredState) -> StoredState) {
        edits.launch { editOrder.withLock { store.update(change) } }
    }

    /** Makes sure [episode] can be found by its id for as long as the app runs. */
    fun keep(episode: Episode) {
        inUse[episode.id] = episode
    }

    /** The episode in [saved], or one passed to [keep]. */
    fun findEpisode(id: String, saved: StoredState = state.value): Episode? = saved.findEpisode(id) ?: inUse[id]

    suspend fun updateSettings(transform: (Settings) -> Settings): Boolean =
        store.update { current -> current.copy(settings = transform(current.settings)) }

    suspend fun search(term: String): List<Podcast> = withContext(Dispatchers.IO) {
        api.search(term).map { it.podcast }
    }

    /**
     * Loads and saves a topic's shows: the well-known ones first, then what the directory's search
     * finds. A null [topic] means the overall list of well-known shows.
     */
    suspend fun refreshTopic(topic: Topic?): List<Podcast> {
        load()
        val shows = directoryGate.withPermit {
            withContext(Dispatchers.IO) { if (topic == null) charts().wellKnown else topicShows(topic) }
        }
        if (shows.isEmpty()) throw IOException("The directory sent no shows. Try again later.")
        store.update { it.copy(discoverByTopic = it.discoverByTopic + (discoverKey(topic?.name) to shows)) }
        return shows
    }

    /** Either source is enough to fill a topic, so it only fails when both do. */
    private suspend fun topicShows(topic: Topic): List<Podcast> {
        val wellKnown = try {
            charts().topics[topic.name].orEmpty()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
        val found = try {
            rankForTopic(topic, api.search(topic.searchTerm))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (wellKnown.isEmpty()) throw error
            emptyList()
        }
        return fillUp(wellKnown, found)
    }

    /** The published lists, downloaded once for all the Explore rows and kept for a few hours. */
    private suspend fun charts(): Charts = chartsLock.withLock {
        val now = System.currentTimeMillis()
        charts?.takeIf { now - chartsAt < CHARTS_FRESH_MS }
            ?: api.charts().also {
                charts = it
                chartsAt = now
            }
    }

    /** Reads a show's feed when it has changed, and returns the show and episodes now saved. */
    suspend fun refreshShow(podcast: Podcast): FeedResult {
        load()
        val show = resolve(podcast)
        val saved = state.value.episodesByPodcast[show.id].orEmpty()
        val stamp = state.value.feedStamps[show.id].takeIf { saved.isNotEmpty() }
        val (feed, newStamp) = withContext(Dispatchers.IO) { api.fetchFeed(show, stamp) }
            ?: return FeedResult(show, saved)
        return save(feed, newStamp)
    }

    /** Every episode in a show's feed, newest first. They aren't saved: some shows have thousands. */
    suspend fun allEpisodes(podcast: Podcast): List<Episode> {
        load()
        val (feed, _) = withContext(Dispatchers.IO) { api.fetchFeed(resolve(podcast), null, FeedParser.ALL_EPISODES) }
            ?: throw IOException("The server sent nothing.")
        return feed.episodes
    }

    /** The chapters the feed gives for [episode], from its file or else from the feed itself. */
    suspend fun chapters(episode: Episode): List<Chapter> {
        val link = episode.chaptersUrl.ifBlank { return episode.chapters }
        chapterFiles[link]?.let { return it }
        return try {
            withContext(Dispatchers.IO) { api.chapters(link) }.ifEmpty { episode.chapters }.also { chapterFiles[link] = it }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            episode.chapters
        }
    }

    /** Writes the followed shows to [file] as OPML, and returns how many there are. */
    suspend fun exportOpml(file: Uri): Int = withContext(Dispatchers.IO) {
        load()
        val shows = state.value.subscriptions.sortedBy { it.title.lowercase() }
        val output = appContext.contentResolver.openOutputStream(file, "wt") ?: throw IOException("The file could not be opened.")
        output.use { it.write(OpmlWriter.write(shows).toByteArray(Charsets.UTF_8)) }
        shows.size
    }

    /** Writes a backup of the library and settings to [file], and returns how many shows it has. */
    suspend fun backUp(file: Uri): Int = withContext(Dispatchers.IO) {
        if (!load()) throw IOException("The library could not be read.")
        val saved = state.value
        val output = appContext.contentResolver.openOutputStream(file, "wt") ?: throw IOException("The file could not be opened.")
        output.use { it.write(Backup.write(saved, System.currentTimeMillis()).toByteArray(Charsets.UTF_8)) }
        saved.subscriptions.size
    }

    /** Reads the backup in [file] without changing anything yet. */
    suspend fun readBackup(file: Uri): BackupContents = withContext(Dispatchers.IO) {
        val input = appContext.contentResolver.openInputStream(file) ?: throw IOException("The file could not be opened.")
        Backup.read(input.use { LimitedStream(it, MAX_BACKUP_BYTES).readBytes().toString(Charsets.UTF_8) })
    }

    /** Replaces the library and settings with a backup's. Returns false when it couldn't be saved. */
    suspend fun restore(backup: BackupContents): Boolean = load() && store.update { it.restored(backup.state) }

    /** Reads and saves the feed at a pasted link, or the feed that the web page there names. */
    suspend fun addFeed(url: String): FeedResult {
        load()
        val link = cleanMediaUrl(url)
            ?: throw IllegalArgumentException("Enter a full RSS feed link that starts with http:// or https://.")
        return try {
            readNewFeed(link)
        } catch (error: IllegalArgumentException) {
            val named = withContext(Dispatchers.IO) { runCatching { api.feedNamedOnPage(link) }.getOrNull() }
            if (named == null || named == link) throw error
            readNewFeed(named)
        }
    }

    private suspend fun readNewFeed(link: String): FeedResult {
        val show = resolve(Podcast(id = feedId(link), title = link, feedUrl = link))
        val (feed, stamp) = withContext(Dispatchers.IO) { api.fetchFeed(show, null) }
            ?: throw IOException("The server sent nothing.")
        return save(feed, stamp)
    }

    /** Opens what another app sent: a subscribe link, or text with a link to a feed or a show's site. */
    suspend fun openLink(text: String): FeedResult {
        val links = linksToTry(text)
        var problem: Exception = IllegalArgumentException("There's no podcast link in that.")
        for (link in links) {
            try {
                return addFeed(link)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                problem = error
            }
        }
        throw problem
    }

    /** Follows the shows in an OPML file. Their episodes still have to be read from their feeds. */
    suspend fun importOpml(file: Uri): ImportResult = withContext(Dispatchers.IO) {
        load()
        val input = appContext.contentResolver.openInputStream(file) ?: throw IOException("The file could not be opened.")
        val shows = input.use(OpmlParser::parse)
        val now = System.currentTimeMillis()
        var added = emptyList<Podcast>()
        val saved = store.update { current ->
            current.withImported(shows, now).also { next ->
                added = next.subscriptions.drop(current.subscriptions.size)
            }
        }
        if (!saved) throw IOException("The shows could not be saved.")
        ImportResult(added, shows.size)
    }

    private suspend fun save(feed: FeedResult, stamp: FeedStamp): FeedResult {
        var result = feed
        var wanted = emptyList<Episode>()
        val done = store.update { current ->
            val (next, saved) = current.withFeed(feed.podcast, feed.episodes, stamp)
            result = saved
            // Only this show changed, so anything new is one of its episodes.
            wanted = next.toDownloadSince(current)
            next
        }
        if (done) wanted.forEach { downloads.start(it, quietly = true) }
        return result
    }

    /** The show under the id it is saved as, so one show keeps the same id everywhere. */
    fun resolve(podcast: Podcast): Podcast {
        val known = state.value.findKnownShow(podcast) ?: return podcast
        return mergePodcast(podcast, known).copy(id = known.id)
    }

    /**
     * Refreshes [shows], or every followed show, up to four at a time. Shows that fail keep their saved
     * episodes.
     */
    suspend fun refreshSubscriptions(shows: List<Podcast>? = null): RefreshResult {
        load()
        val gate = Semaphore(4)
        val results = coroutineScope {
            (shows ?: state.value.subscriptions).map { podcast ->
                async {
                    gate.withPermit {
                        try {
                            refreshShow(podcast)
                            true
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            false
                        }
                    }
                }
            }.awaitAll()
        }
        return RefreshResult(updated = results.count { it }, failed = results.count { !it })
    }

    companion object {
        private const val MAX_BACKUP_BYTES = 64L * 1024 * 1024
        private const val CHARTS_FRESH_MS = 6 * 3_600_000L

        @Volatile
        private var instance: PodcastRepository? = null

        /** One repository per process, shared by the app, playback and background updates. */
        fun get(context: Context): PodcastRepository =
            instance ?: synchronized(this) {
                instance ?: PodcastRepository(context.applicationContext).also { instance = it }
            }
    }
}
