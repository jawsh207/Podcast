package app.podcast.data

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

private val Context.podcastDataStore by preferencesDataStore(name = "podcast")

/**
 * Saves subscriptions, cached episodes, playback progress, downloads and settings in DataStore.
 * [state] is the in-memory copy; every change is written before the new state is published.
 */
@SuppressLint("StaticFieldLeak") // The singleton keeps only the application context.
class PodcastStore private constructor(private val context: Context) {
    companion object {
        private const val TAG = "PodcastStore"

        @Volatile
        private var instance: PodcastStore? = null

        /** One in-memory store per process, shared by the UI and background updates. */
        fun get(context: Context): PodcastStore =
            instance ?: synchronized(this) {
                instance ?: PodcastStore(context.applicationContext).also { instance = it }
            }
    }

    private val _state = MutableStateFlow(StoredState())
    val state: StateFlow<StoredState> = _state.asStateFlow()

    private val mutex = Mutex()
    private var loaded = false

    suspend fun load(): Boolean = withContext(Dispatchers.Default) {
        mutex.withLock { ensureLoadedLocked() }
    }

    /**
     * Saves the changed fields, then publishes the new state.
     * Returns false, without changing the in-memory state, when the data cannot be loaded or saved.
     */
    suspend fun update(transform: (StoredState) -> StoredState): Boolean =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                if (!ensureLoadedLocked()) return@withLock false
                val before = _state.value
                val after = transform(before)
                if (after == before) return@withLock true
                try {
                    context.podcastDataStore.edit { preferences ->
                        preferences.writeChanges(before, after)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "Could not save app data", error)
                    return@withLock false
                }
                _state.value = after
                true
            }
        }

    private fun MutablePreferences.writeChanges(before: StoredState, after: StoredState) {
        if (after.subscriptions != before.subscriptions) {
            this[Keys.SUBSCRIPTIONS] = encodePodcasts(after.subscriptions)
        }
        if (after.episodesByPodcast != before.episodesByPodcast) {
            this[Keys.EPISODES] = encodeEpisodes(after.episodesByPodcast)
        }
        if (after.podcastCache != before.podcastCache) {
            this[Keys.SHOWS] = encodePodcasts(after.podcastCache.values.toList())
        }
        if (after.discoverByTopic != before.discoverByTopic) {
            this[Keys.DISCOVER] = encodeDiscover(after.discoverByTopic)
        }
        if (after.playedIds != before.playedIds) {
            this[Keys.PLAYED] = encodeStringSet(after.playedIds)
        }
        if (after.positions != before.positions) {
            this[Keys.POSITIONS] = encodeLongMap(after.positions)
        }
        if (after.lastPlayed != before.lastPlayed) {
            this[Keys.LAST_PLAYED] = encodeLongMap(after.lastPlayed)
        }
        if (after.downloads != before.downloads) {
            this[Keys.DOWNLOADS] = encodeDownloads(after.downloads)
        }
        val oldSettings = before.settings
        val newSettings = after.settings
        if (newSettings.theme != oldSettings.theme) {
            this[Keys.THEME] = newSettings.theme.name
        }
        if (newSettings.wifiOnlyDownloads != oldSettings.wifiOnlyDownloads) {
            this[Keys.WIFI_ONLY] = newSettings.wifiOnlyDownloads
        }
        if (newSettings.skipBackSeconds != oldSettings.skipBackSeconds) {
            this[Keys.SKIP_BACK] = newSettings.skipBackSeconds
        }
        if (newSettings.skipForwardSeconds != oldSettings.skipForwardSeconds) {
            this[Keys.SKIP_FORWARD] = newSettings.skipForwardSeconds
        }
        if (newSettings.speed != oldSettings.speed) {
            this[Keys.SPEED] = newSettings.speed
        }
        if (newSettings.refreshOnOpen != oldSettings.refreshOnOpen) {
            this[Keys.REFRESH_ON_OPEN] = newSettings.refreshOnOpen
        }
        if (newSettings.backgroundRefresh != oldSettings.backgroundRefresh) {
            this[Keys.BACKGROUND_REFRESH] = newSettings.backgroundRefresh.name
        }
        if (newSettings.playButtonOnCards != oldSettings.playButtonOnCards) {
            this[Keys.PLAY_BUTTON_ON_CARDS] = newSettings.playButtonOnCards
        }
    }

    private suspend fun ensureLoadedLocked(): Boolean {
        if (loaded) return true
        val preferences = try {
            context.podcastDataStore.data.first()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Could not load app data", error)
            return false
        }
        _state.value = preferences.toStoredState()
        loaded = true
        return true
    }

    private fun Preferences.toStoredState(): StoredState {
        val subscriptions = parseArray(this[Keys.SUBSCRIPTIONS]).mapNotNull(::podcastFromJson)
        val episodes = parseArray(this[Keys.EPISODES])
            .mapNotNull(::episodeFromJson)
            .groupBy { it.podcastId }
        val downloads = parseArray(this[Keys.DOWNLOADS]).mapNotNull(::downloadFromJson)
        return StoredState(
            subscriptions = subscriptions,
            episodesByPodcast = episodes,
            podcastCache = parseArray(this[Keys.SHOWS])
                .mapNotNull(::podcastFromJson)
                .associateBy { it.id },
            discoverByTopic = decodeDiscover(this[Keys.DISCOVER]),
            playedIds = decodeStringSet(this[Keys.PLAYED]),
            positions = decodeLongMap(this[Keys.POSITIONS]),
            lastPlayed = decodeLongMap(this[Keys.LAST_PLAYED]),
            downloads = downloads,
            settings = Settings(
                theme = runCatching {
                    ThemeMode.valueOf(this[Keys.THEME] ?: ThemeMode.System.name)
                }.getOrDefault(ThemeMode.System),
                wifiOnlyDownloads = this[Keys.WIFI_ONLY] ?: true,
                skipBackSeconds = this[Keys.SKIP_BACK] ?: 15,
                skipForwardSeconds = this[Keys.SKIP_FORWARD] ?: 30,
                speed = this[Keys.SPEED] ?: 1f,
                refreshOnOpen = this[Keys.REFRESH_ON_OPEN] ?: true,
                backgroundRefresh = runCatching {
                    BackgroundRefresh.valueOf(
                        this[Keys.BACKGROUND_REFRESH] ?: BackgroundRefresh.Off.name,
                    )
                }.getOrDefault(BackgroundRefresh.Off),
                playButtonOnCards = this[Keys.PLAY_BUTTON_ON_CARDS] ?: false,
            ),
        )
    }

    private object Keys {
        val SUBSCRIPTIONS = stringPreferencesKey("subscriptions")
        val EPISODES = stringPreferencesKey("episodes")
        val SHOWS = stringPreferencesKey("shows")
        val DISCOVER = stringPreferencesKey("discover")
        val PLAYED = stringPreferencesKey("played")
        val POSITIONS = stringPreferencesKey("positions")
        val LAST_PLAYED = stringPreferencesKey("last_played")
        val DOWNLOADS = stringPreferencesKey("downloads")
        val THEME = stringPreferencesKey("theme")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val SKIP_BACK = intPreferencesKey("skip_back")
        val SKIP_FORWARD = intPreferencesKey("skip_forward")
        val SPEED = floatPreferencesKey("speed")
        val REFRESH_ON_OPEN = booleanPreferencesKey("refresh_on_open")
        val BACKGROUND_REFRESH = stringPreferencesKey("background_refresh")
        val PLAY_BUTTON_ON_CARDS = booleanPreferencesKey("play_button_on_cards")
    }
}

private fun podcastToJson(podcast: Podcast): JSONObject = JSONObject()
    .put("id", podcast.id)
    .put("title", podcast.title)
    .put("author", podcast.author)
    .put("description", podcast.description)
    .put("artworkUrl", podcast.artworkUrl)
    .put("feedUrl", podcast.feedUrl)
    .put("category", podcast.category)
    .put("subscribedAt", podcast.subscribedAt)

private fun podcastFromJson(obj: JSONObject): Podcast? {
    val id = obj.optString("id")
    val title = obj.optString("title")
    val feedUrl = obj.optString("feedUrl")
    if (id.isBlank() || title.isBlank() || feedUrl.isBlank()) return null
    return Podcast(
        id = id,
        title = title,
        author = obj.optString("author"),
        description = obj.optString("description"),
        artworkUrl = obj.optString("artworkUrl"),
        feedUrl = feedUrl,
        category = obj.optString("category"),
        subscribedAt = obj.optLong("subscribedAt", 0L),
    )
}

private fun episodeToJson(episode: Episode): JSONObject = JSONObject()
    .put("id", episode.id)
    .put("podcastId", episode.podcastId)
    .put("podcastTitle", episode.podcastTitle)
    .put("podcastArtworkUrl", episode.podcastArtworkUrl)
    .put("title", episode.title)
    .put("description", episode.description)
    .put("publishedAt", episode.publishedAt)
    .put("durationMs", episode.durationMs)
    .put("audioUrl", episode.audioUrl)
    .put("artworkUrl", episode.artworkUrl)

private fun episodeFromJson(obj: JSONObject): Episode? {
    val id = obj.optString("id")
    val podcastId = obj.optString("podcastId")
    val audioUrl = obj.optString("audioUrl")
    val title = obj.optString("title")
    if (id.isBlank() || podcastId.isBlank() || audioUrl.isBlank() || title.isBlank()) return null
    val podcastTitle = obj.optString("podcastTitle")
    val podcastArtwork = obj.optString("podcastArtworkUrl")
    return Episode(
        id = id,
        podcastId = podcastId,
        podcastTitle = podcastTitle,
        podcastArtworkUrl = podcastArtwork,
        title = title,
        description = obj.optString("description"),
        publishedAt = obj.optLong("publishedAt", 0L),
        durationMs = obj.optLong("durationMs", 0L),
        audioUrl = audioUrl,
        artworkUrl = obj.optString("artworkUrl").ifBlank { podcastArtwork },
    )
}

private fun downloadToJson(record: DownloadRecord): JSONObject = JSONObject()
    .put("episode", episodeToJson(record.episode))
    .put("downloadId", record.downloadId)
    .put("localPath", record.localPath)
    .put("requestedAt", record.requestedAt)

private fun downloadFromJson(obj: JSONObject): DownloadRecord? {
    val episode = obj.optJSONObject("episode")?.let(::episodeFromJson) ?: return null
    val localPath = obj.optString("localPath")
    if (localPath.isBlank()) return null
    return DownloadRecord(
        episode = episode,
        downloadId = obj.optLong("downloadId", 0L),
        localPath = localPath,
        requestedAt = obj.optLong("requestedAt", 0L),
    )
}

private fun encodeJsonArray(items: List<JSONObject>): String = JSONArray().apply {
    items.forEach { put(it) }
}.toString()

private fun encodePodcasts(podcasts: List<Podcast>): String =
    encodeJsonArray(podcasts.map(::podcastToJson))

private fun encodeEpisodes(episodesByPodcast: Map<String, List<Episode>>): String =
    encodeJsonArray(episodesByPodcast.values.flatten().map(::episodeToJson))

private fun encodeDiscover(discover: Map<String, List<Podcast>>): String = JSONObject().apply {
    discover.forEach { (topic, shows) ->
        put(topic, JSONArray().apply { shows.forEach { put(podcastToJson(it)) } })
    }
}.toString()

private fun decodeDiscover(raw: String?): Map<String, List<Podcast>> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val obj = JSONObject(raw)
        obj.keys().asSequence().associateWith { topic ->
            obj.optJSONArray(topic)?.objectList()?.mapNotNull(::podcastFromJson).orEmpty()
        }
    }.getOrDefault(emptyMap())
}

private fun encodeDownloads(downloads: List<DownloadRecord>): String =
    encodeJsonArray(downloads.map(::downloadToJson))

private fun encodeStringSet(values: Set<String>): String = JSONArray().apply {
    values.forEach { put(it) }
}.toString()

private fun encodeLongMap(values: Map<String, Long>): String = JSONObject().apply {
    values.forEach { (key, value) -> put(key, value) }
}.toString()

private fun JSONArray.objectList(): List<JSONObject> =
    (0 until length()).mapNotNull { optJSONObject(it) }

private fun parseArray(raw: String?): List<JSONObject> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching { JSONArray(raw).objectList() }.getOrDefault(emptyList())
}

private fun decodeStringSet(raw: String?): Set<String> {
    if (raw.isNullOrBlank()) return emptySet()
    return runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }.toSet()
    }.getOrDefault(emptySet())
}

private fun decodeLongMap(raw: String?): Map<String, Long> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val obj = JSONObject(raw)
        obj.keys().asSequence().associateWith { key -> obj.optLong(key, 0L) }
    }.getOrDefault(emptyMap())
}
