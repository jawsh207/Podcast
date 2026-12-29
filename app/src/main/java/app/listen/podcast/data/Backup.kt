package app.listen.podcast.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Why a file can't be restored. */
class BackupProblem(val newer: Boolean) : Exception()

/** What a backup file holds. Only the parts of [state] that [Backup] writes are filled in. */
data class BackupContents(val savedAt: Long, val state: StoredState)

/**
 * A backup file: the followed shows, progress, history, queue and settings as one JSON file. Episodes
 * are read from the feeds again and downloaded audio has to be downloaded again.
 */
object Backup {
    private const val APP = "app.listen.podcast"

    /** Raised when older versions could no longer make sense of a new backup. */
    private const val VERSION = 1

    fun write(state: StoredState, at: Long): String = JSONObject()
        .put("app", APP)
        .put("backup", VERSION)
        .put("savedAt", at)
        .put("subscriptions", JSONArray(encodePodcasts(state.subscriptions)))
        .put("autoDownload", JSONArray(encodeStringSet(state.autoDownload)))
        .put("showSettings", encodeShowSettings(state.showSettings))
        .put("played", JSONArray(encodeStringSet(state.playedIds)))
        .put("positions", JSONObject(encodeLongMap(state.positions)))
        .put("lastPlayed", JSONObject(encodeLongMap(state.lastPlayed)))
        .put("recent", JSONArray(encodeEpisodes(state.recent)))
        .put("queue", JSONArray(encodeEpisodes(state.queue)))
        .put("searches", JSONArray().apply { state.searches.forEach { put(it) } })
        .put("settings", settingsToJson(state.settings))
        .toString()

    /** Reads a backup, or throws [BackupProblem] when [text] isn't one this version can use. */
    fun read(text: String): BackupContents {
        val file = try {
            JSONObject(text)
        } catch (_: JSONException) {
            throw BackupProblem(newer = false)
        }
        if (file.optString("app") != APP || file.optInt("backup") < 1) throw BackupProblem(newer = false)
        if (file.optInt("backup") > VERSION) throw BackupProblem(newer = true)
        return BackupContents(
            savedAt = file.optLong("savedAt"),
            state = StoredState(
                subscriptions = file.optJSONArray("subscriptions")?.objectList().orEmpty()
                    .mapNotNull(::podcastFromJson).distinctBy { it.id },
                autoDownload = decodeStringSet(file.optJSONArray("autoDownload")?.toString()),
                showSettings = decodeShowSettings(file.optJSONObject("showSettings")),
                playedIds = decodeStringSet(file.optJSONArray("played")?.toString()),
                positions = decodeLongMap(file.optJSONObject("positions")?.toString()),
                lastPlayed = decodeLongMap(file.optJSONObject("lastPlayed")?.toString()),
                recent = episodes(file.optJSONArray("recent")).take(MAX_RECENT),
                queue = episodes(file.optJSONArray("queue")),
                searches = decodeStringSet(file.optJSONArray("searches")?.toString()).toList().take(MAX_SEARCHES),
                settings = settingsFromJson(file.optJSONObject("settings")),
            ),
        )
    }

    private fun episodes(list: JSONArray?): List<Episode> =
        list?.objectList().orEmpty().mapNotNull(::episodeFromJson).distinctBy { it.id }

    private fun settingsToJson(settings: Settings): JSONObject = JSONObject()
        .put("theme", settings.theme.name)
        .put("wifiOnlyDownloads", settings.wifiOnlyDownloads)
        .put("skipBackSeconds", settings.skipBackSeconds)
        .put("skipForwardSeconds", settings.skipForwardSeconds)
        .put("speed", settings.speed.toDouble())
        .put("refreshOnOpen", settings.refreshOnOpen)
        .put("backgroundRefresh", settings.backgroundRefresh.name)
        .put("notifyNewEpisodes", settings.notifyNewEpisodes)
        .put("autoDownloadAll", settings.autoDownloadAll)
        .put("deleteFinished", settings.deleteFinished)
        .put("skipSilence", settings.skipSilence)

    /** Anything missing or out of range keeps its usual value, since the file may have been edited. */
    private fun settingsFromJson(file: JSONObject?): Settings {
        val usual = Settings()
        if (file == null) return usual
        return Settings(
            theme = ThemeMode.entries.firstOrNull { it.name == file.optString("theme") } ?: usual.theme,
            wifiOnlyDownloads = file.optBoolean("wifiOnlyDownloads", usual.wifiOnlyDownloads),
            skipBackSeconds = file.optInt("skipBackSeconds").takeIf { it in 1..300 } ?: usual.skipBackSeconds,
            skipForwardSeconds = file.optInt("skipForwardSeconds").takeIf { it in 1..300 } ?: usual.skipForwardSeconds,
            speed = file.optDouble("speed", 1.0).toFloat().takeIf { it in 0.5f..3f } ?: usual.speed,
            refreshOnOpen = file.optBoolean("refreshOnOpen", usual.refreshOnOpen),
            backgroundRefresh = BackgroundRefresh.entries.firstOrNull { it.name == file.optString("backgroundRefresh") }
                ?: usual.backgroundRefresh,
            notifyNewEpisodes = file.optBoolean("notifyNewEpisodes", usual.notifyNewEpisodes),
            autoDownloadAll = file.optBoolean("autoDownloadAll", usual.autoDownloadAll),
            deleteFinished = file.optBoolean("deleteFinished", usual.deleteFinished),
            skipSilence = file.optBoolean("skipSilence", usual.skipSilence),
        )
    }
}
