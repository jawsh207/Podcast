package app.listen.podcast.data

import org.json.JSONArray
import org.json.JSONObject

// How app models are written to and read from JSON. Used by LibraryFiles and PodcastStore.

internal fun podcastToJson(podcast: Podcast): JSONObject = JSONObject()
    .put("id", podcast.id)
    .put("title", podcast.title)
    .put("author", podcast.author)
    .put("description", podcast.description)
    .put("artworkUrl", podcast.artworkUrl)
    .put("feedUrl", podcast.feedUrl)
    .put("category", podcast.category)
    .put("subscribedAt", podcast.subscribedAt)

internal fun podcastFromJson(obj: JSONObject): Podcast? {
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

internal fun episodeToJson(episode: Episode): JSONObject = JSONObject()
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
    .apply {
        if (episode.chaptersUrl.isNotBlank()) put("chaptersUrl", episode.chaptersUrl)
        if (episode.chapters.isNotEmpty()) {
            put("chapters", JSONArray().apply {
                episode.chapters.forEach { put(JSONObject().put("at", it.startMs).put("title", it.title)) }
            })
        }
    }

internal fun episodeFromJson(obj: JSONObject): Episode? {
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
        chaptersUrl = obj.optString("chaptersUrl"),
        chapters = obj.optJSONArray("chapters")?.objectList().orEmpty()
            .map { Chapter(it.optLong("at"), it.optString("title")) },
    )
}

internal fun downloadToJson(record: DownloadRecord): JSONObject = JSONObject()
    .put("episode", episodeToJson(record.episode))
    .put("downloadId", record.downloadId)
    .put("localPath", record.localPath)
    .put("requestedAt", record.requestedAt)
    .put("sizeBytes", record.sizeBytes)

internal fun downloadFromJson(obj: JSONObject): DownloadRecord? {
    val episode = obj.optJSONObject("episode")?.let(::episodeFromJson) ?: return null
    val localPath = obj.optString("localPath")
    if (localPath.isBlank()) return null
    return DownloadRecord(
        episode = episode,
        downloadId = obj.optLong("downloadId", 0L),
        localPath = localPath,
        requestedAt = obj.optLong("requestedAt", 0L),
        sizeBytes = obj.optLong("sizeBytes", 0L),
    )
}

internal fun encodeJsonArray(items: List<JSONObject>): String = JSONArray().apply {
    items.forEach { put(it) }
}.toString()

internal fun encodePodcasts(podcasts: List<Podcast>): String =
    encodeJsonArray(podcasts.map(::podcastToJson))

internal fun encodeEpisodes(episodes: List<Episode>): String =
    encodeJsonArray(episodes.map(::episodeToJson))

internal fun encodeDiscover(discover: Map<String, List<Podcast>>): String = JSONObject().apply {
    discover.forEach { (topic, shows) ->
        put(topic, JSONArray().apply { shows.forEach { put(podcastToJson(it)) } })
    }
}.toString()

internal fun decodeDiscover(raw: String?): Map<String, List<Podcast>> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val obj = JSONObject(raw)
        obj.keys().asSequence().associateWith { topic ->
            obj.optJSONArray(topic)?.objectList()?.mapNotNull(::podcastFromJson).orEmpty()
        }
    }.getOrDefault(emptyMap())
}

internal fun encodeDownloads(downloads: List<DownloadRecord>): String =
    encodeJsonArray(downloads.map(::downloadToJson))

internal fun encodeStringSet(values: Set<String>): String = JSONArray().apply {
    values.forEach { put(it) }
}.toString()

internal fun encodeLongMap(values: Map<String, Long>): String = JSONObject().apply {
    values.forEach { (key, value) -> put(key, value) }
}.toString()

internal fun JSONArray.objectList(): List<JSONObject> =
    (0 until length()).mapNotNull { optJSONObject(it) }

internal fun decodeStringSet(raw: String?): Set<String> {
    if (raw.isNullOrBlank()) return emptySet()
    return runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }.toSet()
    }.getOrDefault(emptySet())
}

internal fun decodeLongMap(raw: String?): Map<String, Long> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val obj = JSONObject(raw)
        obj.keys().asSequence().associateWith { key -> obj.optLong(key, 0L) }
    }.getOrDefault(emptyMap())
}

internal fun encodeShowSettings(shows: Map<String, ShowSettings>): JSONObject = JSONObject().apply {
    shows.forEach { (id, settings) ->
        val show = JSONObject().put("intro", settings.introSeconds).put("outro", settings.outroSeconds)
        settings.speed?.let { show.put("speed", it.toDouble()) }
        put(id, show)
    }
}

/** Anything out of range counts as not set, since a backup may have been edited. */
internal fun decodeShowSettings(obj: JSONObject?): Map<String, ShowSettings> {
    if (obj == null) return emptyMap()
    return obj.keys().asSequence().associateWith { id ->
        val show = obj.optJSONObject(id)
        ShowSettings(
            speed = show?.optDouble("speed", 0.0)?.toFloat()?.takeIf { it in 0.5f..3f },
            introSeconds = show?.optInt("intro")?.takeIf { it in 0..600 } ?: 0,
            outroSeconds = show?.optInt("outro")?.takeIf { it in 0..600 } ?: 0,
        )
    }.filterValues { it != ShowSettings() }
}

internal fun encodeStamps(stamps: Map<String, FeedStamp>): JSONObject = JSONObject().apply {
    stamps.forEach { (id, stamp) ->
        put(id, JSONObject().put("etag", stamp.etag).put("lastModified", stamp.lastModified))
    }
}

internal fun decodeStamps(obj: JSONObject?): Map<String, FeedStamp> {
    if (obj == null) return emptyMap()
    return obj.keys().asSequence().associateWith { id ->
        val stamp = obj.optJSONObject(id)
        FeedStamp(stamp?.optString("etag").orEmpty(), stamp?.optString("lastModified").orEmpty())
    }
}
