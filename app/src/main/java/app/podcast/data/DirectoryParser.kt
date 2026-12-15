package app.podcast.data

import org.json.JSONArray
import org.json.JSONObject

/** Parses the public Apple Podcasts directory JSON into app models. */
object DirectoryParser {
    data class TopEntry(val id: String, val category: String)

    fun parseTop(json: String): List<TopEntry> {
        val root = JSONObject(json)
        val results = root.optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
        val entries = ArrayList<TopEntry>()
        for (i in 0 until results.length()) {
            val obj = results.optJSONObject(i) ?: continue
            val rawId = obj.optString("id").trim()
            if (rawId.isBlank()) continue
            val id = if (rawId.startsWith("itunes:")) rawId else "itunes:$rawId"
            val category = obj.optJSONArray("genres")
                ?.optJSONObject(0)?.optString("name").orEmpty().trim()
            entries.add(TopEntry(id = id, category = category))
        }
        return entries.distinctBy { it.id }
    }

    fun parseLookup(json: String): List<Podcast> {
        val root = JSONObject(json)
        val results = root.optJSONArray("results") ?: return emptyList()
        return results.objects().mapNotNull(::podcastFromJson).distinctBy { it.id }
    }

    /** Joins ranked top-chart entries with their lookup details, keeping the chart order. */
    fun enrichTop(entries: List<TopEntry>, lookupJson: String): List<Podcast> {
        val byId = parseLookup(lookupJson).associateBy { it.id }
        return entries.mapNotNull { entry ->
            byId[entry.id]?.let { podcast ->
                podcast.copy(category = entry.category.ifBlank { podcast.category })
            }
        }
    }

    private fun podcastFromJson(obj: JSONObject): Podcast? {
        val feedUrl = obj.optString("feedUrl").trim()
        if (!isFeedUrl(feedUrl)) return null

        val collectionId = obj.optLong("collectionId", 0L).takeIf { it > 0L }
            ?: obj.optLong("trackId", 0L).takeIf { it > 0L }
        val id = if (collectionId != null) "itunes:$collectionId" else "feed:" + sha256(feedUrl).take(24)
        val title = firstNonBlank(
            obj.optString("collectionName"),
            obj.optString("trackName"),
            obj.optString("artistName"),
        )
        if (title.isBlank()) return null

        val artwork = firstNonBlank(
            obj.optString("artworkUrl600"),
            obj.optString("artworkUrl100"),
            obj.optString("artworkUrl60"),
        )
        return Podcast(
            id = id,
            title = title,
            author = obj.optString("artistName").trim(),
            description = obj.optString("description").trim(),
            artworkUrl = artwork,
            feedUrl = feedUrl,
            category = obj.optString("primaryGenreName").trim(),
        )
    }

    private fun firstNonBlank(vararg values: String): String =
        values.firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    private fun JSONArray.objects(): List<JSONObject> =
        (0 until length()).mapNotNull { optJSONObject(it) }
}
