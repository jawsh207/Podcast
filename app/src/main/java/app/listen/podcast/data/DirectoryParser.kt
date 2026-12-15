package app.listen.podcast.data

import org.json.JSONArray
import org.json.JSONObject

/** One show from the directory, with every category it is filed under. */
data class DirectoryListing(val podcast: Podcast, val genres: List<String>)

/** Turns Podcast Index's answers into app models. */
object DirectoryParser {
    /** Reads the keyless search, which answers in the format many podcast apps already use. */
    fun parseSearch(json: String): List<DirectoryListing> =
        JSONObject(json).optJSONArray("results").objects()
            .mapNotNull(::listingFromSearch)
            .distinctBy { it.podcast.id }

    /** Reads the trending list, in the index's own format. */
    fun parseFeeds(json: String): List<DirectoryListing> =
        JSONObject(json).optJSONArray("feeds").objects()
            .mapNotNull(::listingFromFeed)
            .distinctBy { it.podcast.id }

    private fun listingFromSearch(obj: JSONObject): DirectoryListing? {
        val genres = obj.optJSONArray("genres").strings().filterNot { it.startsWith("Podca", ignoreCase = true) }
        return listing(
            itunesId = obj.optLong("collectionId", 0L).takeIf { it > 0L } ?: obj.optLong("trackId", 0L),
            feedUrl = obj.text("feedUrl"),
            title = firstNonBlank(obj.text("collectionName"), obj.text("trackName")),
            author = obj.text("artistName"),
            description = "",
            artwork = firstNonBlank(obj.text("artworkUrl600"), obj.text("artworkUrl100"), obj.text("artworkUrl60")),
            category = firstNonBlank(obj.text("primaryGenreName"), genres.firstOrNull().orEmpty()),
            genres = genres + listOf(obj.text("primaryGenreName")).filter { it.isNotBlank() },
        )
    }

    private fun listingFromFeed(obj: JSONObject): DirectoryListing? {
        if (obj.optInt("dead", 0) == 1) return null
        val categories = obj.optJSONObject("categories")
        val genres = categories?.keys()?.asSequence()
            ?.map { categories.text(it) }?.filter { it.isNotBlank() }?.toList().orEmpty()
        return listing(
            itunesId = obj.optLong("itunesId", 0L),
            feedUrl = obj.text("url"),
            title = obj.text("title"),
            author = firstNonBlank(obj.text("author"), obj.text("ownerName")),
            description = FeedParser.stripHtml(obj.text("description")),
            artwork = firstNonBlank(obj.text("artwork"), obj.text("image")),
            category = genres.firstOrNull().orEmpty(),
            genres = genres,
        )
    }

    private fun listing(
        itunesId: Long,
        feedUrl: String,
        title: String,
        author: String,
        description: String,
        artwork: String,
        category: String,
        genres: List<String>,
    ): DirectoryListing? {
        val link = cleanMediaUrl(feedUrl) ?: return null
        if (title.isBlank()) return null
        return DirectoryListing(
            Podcast(
                id = if (itunesId > 0L) "itunes:$itunesId" else feedId(link),
                title = title,
                author = author,
                description = description,
                artworkUrl = cleanMediaUrl(artwork).orEmpty(),
                feedUrl = link,
                category = category,
            ),
            genres,
        )
    }

    private fun firstNonBlank(vararg values: String): String = values.firstOrNull { it.isNotBlank() }.orEmpty()

    /** The value as trimmed text; a JSON null counts as empty rather than the word "null". */
    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key).trim()

    private fun JSONArray?.objects(): List<JSONObject> =
        this?.let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it) } }.orEmpty()

    private fun JSONArray?.strings(): List<String> =
        this?.let { array -> (0 until array.length()).map { array.optString(it).trim() } }.orEmpty()
            .filter { it.isNotBlank() }
}

/** The id of a show known only by its feed link. */
fun feedId(feedUrl: String): String = "feed:" + sha256(feedUrl).take(24)
