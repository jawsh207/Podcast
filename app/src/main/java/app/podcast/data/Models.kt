package app.podcast.data

/** A podcast show, either from the Apple directory or from a pasted RSS feed. */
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

/** True when the show has the same trimmed RSS feed link. */
fun Podcast.hasFeedUrl(url: String): Boolean =
    feedUrl.isNotBlank() && feedUrl.trim() == url.trim()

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
)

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
    val playButtonOnCards: Boolean = false,
)

/** A download request handed to Android's DownloadManager. */
data class DownloadRecord(
    val episode: Episode,
    val downloadId: Long,
    val localPath: String,
    val requestedAt: Long,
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
    /** Saved show details for every show that was opened, searched or subscribed. */
    val podcastCache: Map<String, Podcast> = emptyMap(),
    /** Last loaded discovery list for the top chart and each topic, keyed by [discoverKey]. */
    val discoverByTopic: Map<String, List<Podcast>> = emptyMap(),
    val playedIds: Set<String> = emptySet(),
    val positions: Map<String, Long> = emptyMap(),
    val lastPlayed: Map<String, Long> = emptyMap(),
    val downloads: List<DownloadRecord> = emptyList(),
    val settings: Settings = Settings(),
)
