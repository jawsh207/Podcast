package app.listen.podcast.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** One show from the directory, with every category it is filed under. */
data class DirectoryListing(val podcast: Podcast, val genres: List<String>)

/** Lists of well-known shows: one overall, and one for each topic by its name. */
data class Charts(val wellKnown: List<Podcast>, val topics: Map<String, List<Podcast>>)

/** Turns Podcast Index's answers and the published lists into app models. */
object DirectoryParser {
    /** Reads the keyless search, which answers in the format many podcast apps already use. */
    fun parseSearch(json: String): List<DirectoryListing> =
        JSONObject(json).optJSONArray("results").objects()
            .mapNotNull(::listingFromSearch)
            .distinctBy { it.podcast.id }

    /** Reads the published lists of well-known shows. */
    fun parseCharts(json: String): Charts {
        val root = JSONObject(json)
        val topics = root.optJSONObject("topics")
        return Charts(
            wellKnown = chart(root.optJSONArray("wellKnown")),
            topics = topics?.keys()?.asSequence()
                ?.associateWith { chart(topics.optJSONArray(it)) }.orEmpty(),
        )
    }

    private fun chart(shows: JSONArray?): List<Podcast> =
        shows.objects().mapNotNull(::listingFromChart).map { it.podcast }.distinctBy { it.id }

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

    private fun listingFromChart(obj: JSONObject): DirectoryListing? {
        val categories = obj.optJSONArray("categories").strings()
        return listing(
            itunesId = obj.optLong("itunesId", 0L),
            feedUrl = obj.text("feed"),
            title = obj.text("title"),
            author = obj.text("author"),
            description = "",
            artwork = obj.text("image"),
            // The index writes its categories in lower case.
            category = categories.firstOrNull().orEmpty().replaceFirstChar { it.titlecase(Locale.US) },
            genres = categories,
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
