package app.listen.podcast.data

import android.content.Context
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** How a refresh of the followed shows went. */
data class RefreshResult(val updated: Int, val failed: Int)

/** One place for the directory, RSS feeds, the saved library and downloads. */
class PodcastRepository private constructor(context: Context) {
    private val store = PodcastStore.get(context)
    private val api = PodcastApi()

    /** Changes that nobody waits for, saved one after the other in the order they were made. */
    private val edits = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val editOrder = Mutex()

    /** Keeps the Explore tab from sending the directory a burst of requests. */
    private val directoryGate = Semaphore(2)

    val downloads = Downloads(context, store)
    val state = store.state
    val ready = store.ready

    suspend fun load(): Boolean = store.load()

    /** Saves a change in the background. It is completed even if the screen that asked goes away. */
    fun edit(change: (StoredState) -> StoredState) {
        edits.launch { editOrder.withLock { store.update(change) } }
    }

    suspend fun updateSettings(transform: (Settings) -> Settings): Boolean =
        store.update { current -> current.copy(settings = transform(current.settings)) }

    suspend fun search(term: String): List<Podcast> = withContext(Dispatchers.IO) {
        api.search(term).map { it.podcast }
    }

    /**
     * Loads and saves a topic's shows, or the overall trending chart when [topic] is null. With
     * the listener's key, topics use the index's charts; without one, its keyless search.
     */
    suspend fun refreshTopic(topic: Topic?): List<Podcast> {
        load()
        val settings = state.value.settings
        val shows = directoryGate.withPermit {
            withContext(Dispatchers.IO) { if (topic == null) charts(settings) else topicShows(topic, settings) }
        }
        if (shows.isEmpty()) throw IOException("The directory sent no shows. Try again later.")
        store.update { it.copy(discoverByTopic = it.discoverByTopic + (discoverKey(topic?.name) to shows)) }
        return shows
    }

    private fun charts(settings: Settings): List<Podcast> =
        api.trending(settings.directoryKey, settings.directorySecret).map { it.podcast }

    private fun topicShows(topic: Topic, settings: Settings): List<Podcast> {
        if (settings.hasDirectoryKey) {
            try {
                val charted = api.trending(settings.directoryKey, settings.directorySecret, topic.categories)
                if (charted.isNotEmpty()) return charted.map { it.podcast }
            } catch (_: DirectoryKeyException) {
                // The trending row reports the key; topics still work without it.
            }
        }
        return rankForTopic(topic, api.search(topic.searchTerm))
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

    /** Reads and saves the feed at a pasted link. */
    suspend fun addFeed(url: String): FeedResult {
        load()
        val link = cleanMediaUrl(url)
            ?: throw IllegalArgumentException("Enter a full RSS feed link that starts with http:// or https://.")
        val show = resolve(Podcast(id = feedId(link), title = link, feedUrl = link))
        val (feed, stamp) = withContext(Dispatchers.IO) { api.fetchFeed(show, null) }
            ?: throw IOException("The server sent nothing.")
        return save(feed, stamp)
    }

    private suspend fun save(feed: FeedResult, stamp: FeedStamp): FeedResult {
        var result = feed
        store.update { current ->
            val (next, saved) = current.withFeed(feed.podcast, feed.episodes, stamp)
            result = saved
            next
        }
        return result
    }

    /** The show under the id it is saved as, so one show keeps the same id everywhere. */
    fun resolve(podcast: Podcast): Podcast {
        val known = state.value.findKnownShow(podcast) ?: return podcast
        return mergePodcast(podcast, known).copy(id = known.id)
    }

    /**
     * Refreshes every followed show, up to four at a time. Shows that fail keep their saved
     * episodes.
     */
    suspend fun refreshSubscriptions(): RefreshResult {
        load()
        val gate = Semaphore(4)
        val results = coroutineScope {
            state.value.subscriptions.map { podcast ->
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
        @Volatile
        private var instance: PodcastRepository? = null

        /** One repository per process, shared by the app, playback and background updates. */
        fun get(context: Context): PodcastRepository =
            instance ?: synchronized(this) {
                instance ?: PodcastRepository(context.applicationContext).also { instance = it }
            }
    }
}
