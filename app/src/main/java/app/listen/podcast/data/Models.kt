package app.listen.podcast.data

/** A podcast show, either from the Podcast Index directory or from a pasted RSS feed. */
data class Podcast(
    val id: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val artworkUrl: String = "",
    val feedUrl: String,
    val category: String = "",
    val subscribedAt: Long = 0L,
)

/** One playable episode. The id is stable for a podcast and episode GUID (or audio URL). */
data class Episode(
    val id: String,
    val podcastId: String,
    val podcastTitle: String,
    val podcastArtworkUrl: String,
    val title: String,
    val description: String,
    val publishedAt: Long,
    val durationMs: Long,
    val audioUrl: String,
    val artworkUrl: String = "",
)

/** True when the show has the same RSS feed link, whatever its scheme, "www." or closing slash. */
fun Podcast.hasFeedUrl(url: String): Boolean =
    feedUrl.isNotBlank() && feedKey(feedUrl) == feedKey(url)

/** True when two records describe the same show, by directory id or by feed link. */
fun Podcast.sameShow(other: Podcast): Boolean =
    id == other.id || hasFeedUrl(other.feedUrl)

/** The episode's own artwork, or the show artwork when the episode has none. */
val Episode.displayArtworkUrl: String
    get() = artworkUrl.ifBlank { podcastArtworkUrl }

/** The show details and episodes read from an RSS feed. */
data class FeedResult(
    val podcast: Podcast,
    val episodes: List<Episode>,
    /** True when reading stopped early, so only part of the feed is here. */
    val partial: Boolean = false,
)

/** What a server said about a feed's version, sent back so an unchanged feed isn't downloaded again. */
data class FeedStamp(val etag: String = "", val lastModified: String = "") {
    val isEmpty: Boolean get() = etag.isBlank() && lastModified.isBlank()
}

enum class ThemeMode { System, Light, Dark }

/** How often saved shows and episodes are refreshed in the background. */
enum class BackgroundRefresh(val intervalMinutes: Long?) {
    Off(null),
    Every6Hours(6L * 60L),
    Every12Hours(12L * 60L),
    EveryDay(24L * 60L),
}

data class Settings(
    val theme: ThemeMode = ThemeMode.System,
    val wifiOnlyDownloads: Boolean = true,
    val skipBackSeconds: Int = 15,
    val skipForwardSeconds: Int = 30,
    val speed: Float = 1f,
    val refreshOnOpen: Boolean = true,
    val backgroundRefresh: BackgroundRefresh = BackgroundRefresh.Off,
    /** The listener's own Podcast Index key, which unlocks the trending charts. Optional. */
    val directoryKey: String = "",
    val directorySecret: String = "",
) {
    val hasDirectoryKey: Boolean get() = directoryKey.isNotBlank() && directorySecret.isNotBlank()
}

/** A download request handed to Android's DownloadManager. */
data class DownloadRecord(
    val episode: Episode,
    val downloadId: Long,
    val localPath: String,
    val requestedAt: Long,
    /** Size of the finished file, or 0 until the download has completed. */
    val sizeBytes: Long = 0L,
)

enum class DownloadState { Queued, Downloading, Completed, Failed }

data class DownloadProgress(
    val state: DownloadState,
    val fraction: Float?,
    val sizeBytes: Long,
    val message: String? = null,
)

/** Everything kept on the phone between runs. */
data class StoredState(
    val subscriptions: List<Podcast> = emptyList(),
    val episodesByPodcast: Map<String, List<Episode>> = emptyMap(),
    /** Saved details of followed shows and the ones opened most recently, oldest first. */
    val podcastCache: Map<String, Podcast> = emptyMap(),
    /** Last loaded list for the trending chart and each topic, keyed by [discoverKey]. */
    val discoverByTopic: Map<String, List<Podcast>> = emptyMap(),
    val playedIds: Set<String> = emptySet(),
    val positions: Map<String, Long> = emptyMap(),
    val lastPlayed: Map<String, Long> = emptyMap(),
    val downloads: List<DownloadRecord> = emptyList(),
    /** Episodes that were played, latest first, whether or not their show is followed. */
    val recent: List<Episode> = emptyList(),
    val searches: List<String> = emptyList(),
    val feedStamps: Map<String, FeedStamp> = emptyMap(),
    val settings: Settings = Settings(),
)
