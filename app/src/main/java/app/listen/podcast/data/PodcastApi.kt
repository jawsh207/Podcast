package app.listen.podcast.data

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

/**
 * Reads the open Podcast Index directory, the list of well-known shows and podcast RSS feeds.
 * Nothing here needs a key or an account.
 */
class PodcastApi {
    /** Shows matching [term]. */
    fun search(term: String): List<DirectoryListing> {
        val url = "$DIRECTORY/search?term=${encode(term.trim())}"
        return DirectoryParser.parseSearch(getText(url))
    }

    /** The chapters in the file an episode links to. */
    fun chapters(url: String): List<Chapter> = parseChapterFile(getText(url))

    /** The lists of well-known shows, which the project's charts.yml publishes every week. */
    fun charts(): Charts = DirectoryParser.parseCharts(getText(CHARTS))

    /**
     * Reads a show's feed. Returns null when the server says it hasn't changed since [stamp].
     * The second value is the feed's new stamp, empty when only part of it could be read. At most
     * [limit] episodes are read, newest first.
     */
    fun fetchFeed(
        podcast: Podcast,
        stamp: FeedStamp?,
        limit: Int = FeedParser.USUAL_EPISODES,
    ): Pair<FeedResult, FeedStamp>? {
        val link = cleanMediaUrl(podcast.feedUrl)
            ?: throw IllegalArgumentException("This show has no RSS feed link.")
        val headers = buildMap {
            if (!stamp?.etag.isNullOrBlank()) put("If-None-Match", stamp!!.etag)
            if (!stamp?.lastModified.isNullOrBlank()) put("If-Modified-Since", stamp!!.lastModified)
        }
        return request(link, headers) { connection, body ->
            if (body == null) return@request null
            val feed = FeedParser.parse(LimitedStream(body, MAX_FEED_BYTES), podcast, limit)
                ?: throw IllegalArgumentException("This link is not a valid podcast feed.")
            val fresh = if (feed.partial) FeedStamp() else FeedStamp(
                etag = connection.getHeaderField("ETag").orEmpty(),
                lastModified = connection.getHeaderField("Last-Modified").orEmpty(),
            )
            feed to fresh
        }
    }

    /** The feed link that the web page at [url] names, or null when it names none. */
    fun feedNamedOnPage(url: String): String? = feedNamedBy(getText(url), url)

    private fun getText(url: String): String =
        request(url, emptyMap()) { _, body ->
            LimitedStream(body ?: throw IOException("The directory sent nothing."), MAX_DIRECTORY_BYTES)
                .readBytes().toString(Charsets.UTF_8)
        }

    private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

    private companion object {
        const val DIRECTORY = "https://api.podcastindex.org"
        const val CHARTS = "https://raw.githubusercontent.com/jawsh207/Podcast/charts/charts.json"
        const val MAX_DIRECTORY_BYTES = 8L * 1024 * 1024
        const val MAX_FEED_BYTES = 80L * 1024 * 1024
    }
}

internal const val HTTP_USER_AGENT = "ListenPodcast/0.1 (Android; +https://github.com/jawsh207/Podcast)"
internal const val HTTP_MAX_REDIRECTS = 12

/** Shared timeout, redirect and header setup for directory, feed and download requests. */
internal fun HttpURLConnection.preparePodcastRequest(connectTimeoutMs: Int, readTimeoutMs: Int) {
    instanceFollowRedirects = false
    connectTimeout = connectTimeoutMs
    readTimeout = readTimeoutMs
    setRequestProperty("User-Agent", HTTP_USER_AGENT)
    setRequestProperty("Accept", "*/*")
}

/** Where a redirect leads. */
internal fun redirectTarget(from: URL, location: String): URL {
    val next = URL(from, location.trim())
    return URL(cleanMediaUrl(next.toString()) ?: throw IOException("The server sent an unusable redirect."))
}

/**
 * A GET that follows redirects itself, so http links can lead to https. [read] gets the unpacked
 * body, or null when the server answered "not modified".
 */
private fun <T> request(
    url: String,
    headers: Map<String, String>,
    read: (HttpURLConnection, InputStream?) -> T,
): T {
    var current = URL(url)
    repeat(HTTP_MAX_REDIRECTS) {
        val connection = current.openConnection() as HttpURLConnection
        connection.preparePodcastRequest(20_000, 25_000)
        connection.setRequestProperty("Accept-Encoding", "gzip")
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        try {
            val code = connection.responseCode
            when {
                code == HttpURLConnection.HTTP_NOT_MODIFIED -> return read(connection, null)
                code in 300..399 -> {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("The server sent a redirect without a destination.")
                    current = redirectTarget(current, location)
                    return@repeat
                }
                code !in 200..299 -> throw IOException("The server returned HTTP $code.")
            }
            val packed = connection.contentEncoding.orEmpty().contains("gzip", ignoreCase = true)
            return connection.inputStream.use { raw ->
                read(connection, if (packed) GZIPInputStream(raw) else raw)
            }
        } finally {
            connection.disconnect()
        }
    }
    throw IOException("The server redirected too many times.")
}

/** Fails once more than [limit] bytes have been read, so a broken server can't fill the phone's memory. */
internal class LimitedStream(source: InputStream, private val limit: Long) : FilterInputStream(source) {
    private var total = 0L

    override fun read(): Int = super.read().also { if (it >= 0) count(1) }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        super.read(buffer, offset, length).also { if (it > 0) count(it) }

    private fun count(bytes: Int) {
        total += bytes
        if (total > limit) throw IOException("The answer was too large.")
    }
}
