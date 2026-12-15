package app.listen.podcast.data

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val Context.podcastDataStore by preferencesDataStore(
    name = "podcast",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Keeps everything the app remembers. Settings are in DataStore; the library itself (shows,
 * episodes, progress, downloads) is in [LibraryFiles]. [state] is the in-memory copy; every
 * change is written before the new state is published.
 */
@SuppressLint("StaticFieldLeak") // The singleton keeps only the application context.
class PodcastStore private constructor(private val context: Context) {
    companion object {
        private const val TAG = "PodcastStore"

        @Volatile
        private var instance: PodcastStore? = null

        /** One in-memory store per process, shared by the screens, playback and background updates. */
        fun get(context: Context): PodcastStore =
            instance ?: synchronized(this) {
                instance ?: PodcastStore(context.applicationContext).also { instance = it }
            }
    }

    private val files = LibraryFiles(File(context.filesDir, "library"))
    private val _state = MutableStateFlow(StoredState())
    val state: StateFlow<StoredState> = _state.asStateFlow()

    private val _ready = MutableStateFlow(false)

    /** False until the saved data has been read. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val mutex = Mutex()

    suspend fun load(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock { ensureLoadedLocked() }
    }

    /**
     * Saves the changed parts, then publishes the new state.
     * Returns false, without changing the in-memory state, when the data cannot be loaded or saved.
     */
    suspend fun update(transform: (StoredState) -> StoredState): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!ensureLoadedLocked()) return@withLock false
                val before = _state.value
                val after = transform(before)
                if (after === before || after == before) return@withLock true
                try {
                    files.write(before, after)
                    if (after.settings != before.settings) saveSettings(after.settings)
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

    private suspend fun saveSettings(settings: Settings) {
        context.podcastDataStore.edit { preferences ->
            preferences[Keys.THEME] = settings.theme.name
            preferences[Keys.WIFI_ONLY] = settings.wifiOnlyDownloads
            preferences[Keys.SKIP_BACK] = settings.skipBackSeconds
            preferences[Keys.SKIP_FORWARD] = settings.skipForwardSeconds
            preferences[Keys.SPEED] = settings.speed
            preferences[Keys.REFRESH_ON_OPEN] = settings.refreshOnOpen
            preferences[Keys.BACKGROUND_REFRESH] = settings.backgroundRefresh.name
            preferences[Keys.DIRECTORY_KEY] = settings.directoryKey
            preferences[Keys.DIRECTORY_SECRET] = settings.directorySecret
        }
    }

    private suspend fun ensureLoadedLocked(): Boolean {
        if (_ready.value) return true
        try {
            val preferences = context.podcastDataStore.data.first()
            val library = if (files.exists()) files.read() else importOldLibrary(preferences)
            _state.value = library.copy(settings = preferences.toSettings())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Could not load app data", error)
            return false
        }
        _ready.value = true
        return true
    }

    /**
     * Version 1.0 kept the whole library in DataStore. It is copied to files once, and only
     * removed from DataStore after the files are safely written.
     */
    private suspend fun importOldLibrary(preferences: Preferences): StoredState {
        val old = StoredState(
            subscriptions = parseArray(preferences[Keys.SUBSCRIPTIONS]).mapNotNull(::podcastFromJson),
            episodesByPodcast = parseArray(preferences[Keys.EPISODES])
                .mapNotNull(::episodeFromJson)
                .groupBy { it.podcastId },
            podcastCache = parseArray(preferences[Keys.SHOWS])
                .mapNotNull(::podcastFromJson)
                .associateBy { it.id },
            playedIds = decodeStringSet(preferences[Keys.PLAYED]),
            positions = decodeLongMap(preferences[Keys.POSITIONS]),
            lastPlayed = decodeLongMap(preferences[Keys.LAST_PLAYED]),
            downloads = parseArray(preferences[Keys.DOWNLOADS]).mapNotNull(::downloadFromJson),
        ).withRecentFromProgress()
        files.write(StoredState(), old)
        context.podcastDataStore.edit { saved -> Keys.OLD_LIBRARY.forEach { saved.remove(it) } }
        return old
    }

    private fun Preferences.toSettings() = Settings(
        theme = ThemeMode.entries.firstOrNull { it.name == this[Keys.THEME] } ?: ThemeMode.System,
        wifiOnlyDownloads = this[Keys.WIFI_ONLY] ?: true,
        skipBackSeconds = this[Keys.SKIP_BACK] ?: 15,
        skipForwardSeconds = this[Keys.SKIP_FORWARD] ?: 30,
        speed = this[Keys.SPEED] ?: 1f,
        refreshOnOpen = this[Keys.REFRESH_ON_OPEN] ?: true,
        backgroundRefresh = BackgroundRefresh.entries.firstOrNull { it.name == this[Keys.BACKGROUND_REFRESH] }
            ?: BackgroundRefresh.Off,
        directoryKey = this[Keys.DIRECTORY_KEY].orEmpty(),
        directorySecret = this[Keys.DIRECTORY_SECRET].orEmpty(),
    )

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val SKIP_BACK = intPreferencesKey("skip_back")
        val SKIP_FORWARD = intPreferencesKey("skip_forward")
        val SPEED = floatPreferencesKey("speed")
        val REFRESH_ON_OPEN = booleanPreferencesKey("refresh_on_open")
        val BACKGROUND_REFRESH = stringPreferencesKey("background_refresh")
        val DIRECTORY_KEY = stringPreferencesKey("directory_key")
        val DIRECTORY_SECRET = stringPreferencesKey("directory_secret")

        // Where version 1.0 kept the library.
        val SUBSCRIPTIONS = stringPreferencesKey("subscriptions")
        val EPISODES = stringPreferencesKey("episodes")
        val SHOWS = stringPreferencesKey("shows")
        val DISCOVER = stringPreferencesKey("discover")
        val PLAYED = stringPreferencesKey("played")
        val POSITIONS = stringPreferencesKey("positions")
        val LAST_PLAYED = stringPreferencesKey("last_played")
        val DOWNLOADS = stringPreferencesKey("downloads")
        val OLD_LIBRARY = listOf(
            SUBSCRIPTIONS, EPISODES, SHOWS, DISCOVER, PLAYED, POSITIONS, LAST_PLAYED, DOWNLOADS,
        )
    }
}
