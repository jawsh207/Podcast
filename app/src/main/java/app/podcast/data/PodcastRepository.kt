package app.podcast.data

import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/** One place for the directory, RSS feeds, saved state and offline downloads. */
class PodcastRepository private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val store = PodcastStore.get(appContext)
    private val api = PodcastApi()
    private val downloadManager: DownloadManager =
        appContext.getSystemService(DownloadManager::class.java)

    val state = store.state

    suspend fun load(): Boolean = store.load()

    suspend fun search(term: String): List<Podcast> = withContext(Dispatchers.IO) {
        api.search(term)
    }

    suspend fun fetchFeed(podcast: Podcast): FeedResult = withContext(Dispatchers.IO) {
        api.fetchFeed(podcast)
    }

    /** Reads the latest chart or topic list, then saves it and its show details for the next open. */
    suspend fun refreshDiscover(topic: String?): List<Podcast> {
        val shows = withContext(Dispatchers.IO) {
            if (topic == null) api.topShows() else api.search(topic)
        }
        if (shows.isEmpty()) throw IOException("Could not load shows. Try again.")
        store.update { current ->
            val cache = current.podcastCache.toMutableMap()
            shows.forEach { show ->
                val known = current.findKnownShow(show)
                val id = known?.id ?: show.id
                cache[id] = mergePodcast(known, show).copy(id = id)
            }
            current.copy(
                discoverByTopic = current.discoverByTopic + (discoverKey(topic) to shows),
                podcastCache = cache,
            )
        }
        return shows
    }

    /** Reads a feed, saves it and returns the merged show and episode list that is now cached. */
    suspend fun fetchAndSaveFeed(podcast: Podcast): FeedResult {
        load()
        val feed = fetchFeed(resolvePodcast(podcast))
        return saveFeed(feed.podcast, feed.episodes)
    }

    suspend fun feedFromUrl(url: String): FeedResult {
        load()
        val clean = url.trim()
        val saved = state.value
        val known = saved.podcastCache.values.firstOrNull { it.hasFeedUrl(clean) }
            ?: saved.subscriptions.firstOrNull { it.hasFeedUrl(clean) }
        return withContext(Dispatchers.IO) { api.feedFromUrl(clean, known) }
    }

    /** Returns the saved show with fresh details, so one show keeps the same id everywhere. */
    fun resolvePodcast(podcast: Podcast): Podcast {
        val known = state.value.findKnownShow(podcast) ?: return podcast
        return mergePodcast(known, podcast).copy(id = known.id)
    }

    suspend fun isSubscribed(podcast: Podcast): Boolean =
        state.value.subscriptions.any { it.sameShow(podcast) }

    suspend fun subscribe(podcast: Podcast) {
        store.update { current ->
            if (current.subscriptions.any { it.sameShow(podcast) }) {
                current
            } else {
                val known = current.findKnownShow(podcast) ?: podcast
                val show = mergePodcast(known, podcast)
                    .copy(id = known.id, subscribedAt = System.currentTimeMillis())
                current.copy(
                    subscriptions = current.subscriptions + show,
                    podcastCache = current.podcastCache + (show.id to show),
                )
            }
        }
    }

    /** Removes the subscription. Saved show details and episodes stay in the cache. */
    suspend fun unsubscribe(podcast: Podcast) {
        store.update { current ->
            current.copy(
                subscriptions = current.subscriptions.filterNot { it.sameShow(podcast) },
            )
        }
    }

    /**
     * Merges freshly read episodes with saved ones and caches the show details.
     * Subscribed shows also get their saved show details updated.
     */
    suspend fun saveFeed(podcast: Podcast, episodes: List<Episode>): FeedResult {
        var saved: FeedResult? = null
        val persisted = store.update { current ->
            // Keep one id for a show even when a feed link matched a different directory id.
            val known = current.findKnownShow(podcast)
            val showId = known?.id ?: podcast.id
            val cachedShow = current.podcastCache[showId]
                ?: current.podcastCache.values.firstOrNull {
                    it.sameShow(podcast) && current.episodesByPodcast[it.id].orEmpty().isNotEmpty()
                }
                ?: known
            val existingSub = current.subscriptions.firstOrNull { it.sameShow(podcast) }
            val mergedShow = mergePodcast(cachedShow, podcast).copy(id = showId)
            val show = if (existingSub != null) {
                mergedShow.copy(subscribedAt = existingSub.subscribedAt)
            } else {
                mergedShow
            }
            val normalizedEpisodes = episodes.map { episode ->
                if (episode.podcastId == showId) episode else episode.copy(podcastId = showId)
            }
            val cachedEpisodes = current.episodesByPodcast[showId].orEmpty().map { episode ->
                if (episode.podcastId == showId) episode else episode.copy(podcastId = showId)
            }
            val mergedEpisodes = mergeEpisodes(cachedEpisodes, normalizedEpisodes)
            saved = FeedResult(show, mergedEpisodes)
            current.copy(
                subscriptions = current.subscriptions.map {
                    if (it.sameShow(podcast)) show else it
                },
                episodesByPodcast = current.episodesByPodcast + (showId to mergedEpisodes),
                podcastCache = current.podcastCache + (showId to show),
            )
        }
        if (persisted) saved?.let { return it }
        return FeedResult(podcast, mergeEpisodes(emptyList(), episodes))
    }

    /**
     * Refreshes every subscribed show, up to four at a time. Failed shows keep their saved data.
     * Returns how many shows were refreshed.
     */
    suspend fun refreshSubscribedFeeds(onFeedSaved: (FeedResult) -> Unit = {}): Int {
        load()
        val subscriptions = state.value.subscriptions
        if (subscriptions.isEmpty()) return 0
        val refreshed = AtomicInteger(0)
        coroutineScope {
            val gate = Semaphore(4)
            subscriptions.map { podcast ->
                async {
                    gate.withPermit {
                        attempt { fetchAndSaveFeed(podcast) }.onSuccess { feed ->
                            refreshed.incrementAndGet()
                            onFeedSaved(feed)
                        }
                    }
                }
            }.awaitAll()
        }
        return refreshed.get()
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun saveProgress(
        episodeId: String,
        positionMs: Long,
        at: Long,
        played: Boolean? = null,
    ) {
        store.update { current ->
            val playedIds = when (played) {
                null -> current.playedIds
                true -> current.playedIds + episodeId
                false -> current.playedIds - episodeId
            }
            current.copy(
                positions = current.positions + (episodeId to positionMs.coerceAtLeast(0L)),
                lastPlayed = current.lastPlayed + (episodeId to at),
                playedIds = playedIds,
            )
        }
    }

    suspend fun updateSettings(transform: (Settings) -> Settings): Boolean =
        store.update { current -> current.copy(settings = transform(current.settings)) }

    /** Starts an Android DownloadManager request and saves its record. */
    suspend fun enqueueDownload(episode: Episode, wifiOnly: Boolean): DownloadRecord =
        withContext(Dispatchers.IO) {
            state.value.downloads.firstOrNull { it.episode.id == episode.id }?.let { return@withContext it }

            val directory = appContext.getExternalFilesDir(Environment.DIRECTORY_PODCASTS)
                ?: throw IOException("Storage is not available.")
            if (!directory.exists() && !directory.mkdirs()) {
                throw IOException("Could not create the downloads folder.")
            }
            runCatching {
                val marker = File(directory, ".nomedia")
                if (!marker.exists()) marker.createNewFile()
            }

            val extension = fileExtension(episode.audioUrl)
            val fileName = sha256(episode.id).take(24) + "." + extension
            val localFile = File(directory, fileName)
            val request = DownloadManager.Request(resolveDownloadUrl(episode.audioUrl).toUri())
                .setTitle(episode.title)
                .setDescription(episode.podcastTitle)
                .setMimeType(mimeTypeFor(extension))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(appContext, Environment.DIRECTORY_PODCASTS, fileName)
                .setAllowedOverMetered(!wifiOnly)
                .setAllowedOverRoaming(false)

            val downloadId = downloadManager.enqueue(request)
            val record = DownloadRecord(
                episode = episode,
                downloadId = downloadId,
                localPath = localFile.absolutePath,
                requestedAt = System.currentTimeMillis(),
            )
            val saved = store.update { current ->
                if (current.downloads.any { it.episode.id == episode.id }) current
                else current.copy(downloads = current.downloads + record)
            }
            if (!saved) {
                runCatching { downloadManager.remove(downloadId) }
                throw IOException("Could not save the download.")
            }
            record
        }

    /** Asks DownloadManager how a download is doing. */
    suspend fun syncDownload(record: DownloadRecord): DownloadProgress = withContext(Dispatchers.IO) {
        val file = File(record.localPath)
        val cursor = runCatching {
            downloadManager.query(DownloadManager.Query().setFilterById(record.downloadId))
        }.getOrNull() ?: return@withContext DownloadProgress(
            DownloadState.Failed, null, 0L, "Download is no longer available.",
        )

        var fallbackPath: String? = null
        val progress = cursor.use { query ->
            if (!query.moveToFirst()) {
                return@use DownloadProgress(DownloadState.Failed, null, 0L, "Download was removed.")
            }
            val status = query.getInt(query.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val downloaded = query.getLong(
                query.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
            )
            val total = query.getLong(query.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))

            when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    if (file.isFile && file.length() > 0L) {
                        DownloadProgress(DownloadState.Completed, 1f, file.length())
                    } else {
                        val uriText = query.getString(
                            query.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI),
                        )
                        val fromUri = uriText?.let { text ->
                            runCatching { text.toUri().path?.let(::File) }.getOrNull()
                        }
                        if (fromUri != null && fromUri.isFile && fromUri.length() > 0L) {
                            fallbackPath = fromUri.absolutePath
                            DownloadProgress(DownloadState.Completed, 1f, fromUri.length())
                        } else {
                            DownloadProgress(
                                DownloadState.Failed, null, 0L, "The downloaded file could not be found.",
                            )
                        }
                    }
                }

                DownloadManager.STATUS_RUNNING -> DownloadProgress(
                    state = DownloadState.Downloading,
                    fraction = if (total > 0L) (downloaded.toFloat() / total).coerceIn(0f, 1f) else null,
                    sizeBytes = downloaded,
                )

                DownloadManager.STATUS_FAILED -> DownloadProgress(
                    DownloadState.Failed, null, 0L, "Download failed",
                )

                // Pending, paused and unknown states all wait in the queue.
                else -> DownloadProgress(DownloadState.Queued, null, downloaded)
            }
        }
        val resolvedPath = fallbackPath
        if (resolvedPath != null && resolvedPath != record.localPath) {
            store.update { current ->
                current.copy(
                    downloads = current.downloads.map { saved ->
                        if (saved.episode.id == record.episode.id) {
                            saved.copy(localPath = resolvedPath)
                        } else {
                            saved
                        }
                    },
                )
            }
        }
        progress
    }

    /** Stops an active download or deletes a completed file, then forgets the record. */
    suspend fun removeDownload(episodeId: String) {
        val record = state.value.downloads.firstOrNull { it.episode.id == episodeId } ?: return
        withContext(Dispatchers.IO) {
            runCatching { downloadManager.remove(record.downloadId) }
            runCatching { File(record.localPath).delete() }
        }
        store.update { current ->
            current.copy(downloads = current.downloads.filterNot { it.episode.id == episodeId })
        }
    }

    companion object {
        @Volatile
        private var instance: PodcastRepository? = null

        /** One repository per process, so a background update and the open app share one cache. */
        fun get(context: Context): PodcastRepository =
            instance ?: synchronized(this) {
                instance ?: PodcastRepository(context.applicationContext).also { instance = it }
            }
    }
}

/**
 * Many podcast hosts route audio through several tracking redirects; Android's DownloadManager
 * gives up after five of them. Follow the chain here with a tiny ranged request and return the
 * final media URL. On any problem, keep the original URL and let DownloadManager try it.
 */
private fun resolveDownloadUrl(url: String): String = runCatching {
    var current = URL(url)
    repeat(HTTP_MAX_REDIRECTS) {
        val connection = current.openConnection() as HttpURLConnection
        connection.preparePodcastRequest(15_000, 15_000)
        connection.requestMethod = "GET"
        connection.setRequestProperty("Range", "bytes=0-0")
        try {
            val code = connection.responseCode
            if (code !in 300..399) return current.toString()
            val next = connection.getHeaderField("Location") ?: return url
            current = URL(current, next)
        } finally {
            connection.disconnect()
        }
    }
    url
}.getOrDefault(url)

/** Finds a saved copy of the show by id, or by its feed link when it came from another source. */
private fun StoredState.findKnownShow(podcast: Podcast): Podcast? {
    val subscription = subscriptions.firstOrNull { it.sameShow(podcast) }
    if (subscription != null) return subscription
    val cached = podcastCache.values.filter { it.sameShow(podcast) }
    return cached.firstOrNull { episodesByPodcast[it.id].orEmpty().isNotEmpty() }
        ?: cached.firstOrNull { it.id == podcast.id }
        ?: cached.firstOrNull()
}
