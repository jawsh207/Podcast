package app.listen.podcast.data

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Reads the open Podcast Index directory and podcast RSS feeds. Searching needs no key. The
 * trending charts need the listener's own free key: the index's terms don't allow one to be built
 * into an open-source app.
 */
class PodcastApi {
    /** Shows matching [term]. */
    fun search(term: String): List<DirectoryListing> {
        val url = "$DIRECTORY/search?term=${encode(term.trim())}"
        return DirectoryParser.parseSearch(getText(url))
    }

    /** What's trending now, overall or in [categories]. */
    fun trending(key: String, secret: String, categories: List<String> = emptyList()): List<DirectoryListing> {
        val language = Locale.getDefault().language.ifBlank { "en" }
        val filter = if (categories.isEmpty()) "" else "&cat=" + encode(categories.joinToString(","))
        val url = "$DIRECTORY/api/1.0/podcasts/trending?max=40&lang=${encode(language)}$filter"
        val now = (System.currentTimeMillis() / 1000L).toString()
        val headers = mapOf(
            "X-Auth-Key" to key,
            "X-Auth-Date" to now,
            "Authorization" to sha1(key + secret + now),
        )
        return DirectoryParser.parseFeeds(getText(url, headers))
    }

    /**
     * Reads a show's feed. Returns null when the server says it hasn't changed since [stamp].
     * The second value is the feed's new stamp, empty when only part of it could be read.
     */
    fun fetchFeed(podcast: Podcast, stamp: FeedStamp?): Pair<FeedResult, FeedStamp>? {
        val link = cleanMediaUrl(podcast.feedUrl)
            ?: throw IllegalArgumentException("This show has no RSS feed link.")
        val headers = buildMap {
            if (!stamp?.etag.isNullOrBlank()) put("If-None-Match", stamp!!.etag)
            if (!stamp?.lastModified.isNullOrBlank()) put("If-Modified-Since", stamp!!.lastModified)
        }
        return request(link, headers) { connection, body ->
            if (body == null) return@request null
            val feed = FeedParser.parse(LimitedStream(body, MAX_FEED_BYTES), podcast)
                ?: throw IllegalArgumentException("This link is not a valid podcast feed.")
            val fresh = if (feed.partial) FeedStamp() else FeedStamp(
                etag = connection.getHeaderField("ETag").orEmpty(),
                lastModified = connection.getHeaderField("Last-Modified").orEmpty(),
            )
            feed to fresh
        }
    }

    private fun getText(url: String, headers: Map<String, String> = emptyMap()): String =
        request(url, headers) { _, body ->
            LimitedStream(body ?: throw IOException("The directory sent nothing."), MAX_DIRECTORY_BYTES)
                .readBytes().toString(Charsets.UTF_8)
        }

    private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

    private companion object {
        const val DIRECTORY = "https://api.podcastindex.org"
        const val MAX_DIRECTORY_BYTES = 8L * 1024 * 1024
        const val MAX_FEED_BYTES = 80L * 1024 * 1024
    }
}

internal const val HTTP_USER_AGENT = "Podcast/1.1 (Android; +https://github.com/jawsh207/Podcast)"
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
 * body, or null when the server answered "not modified". Keys go to the first address only.
 */
private fun <T> request(
    url: String,
    headers: Map<String, String>,
    read: (HttpURLConnection, InputStream?) -> T,
): T {
    var current = URL(url)
    val firstHost = current.host
    repeat(HTTP_MAX_REDIRECTS) {
        val connection = current.openConnection() as HttpURLConnection
        connection.preparePodcastRequest(20_000, 25_000)
        connection.setRequestProperty("Accept-Encoding", "gzip")
        headers.forEach { (name, value) ->
            val secret = name == "Authorization" || name.startsWith("X-Auth")
            if (!secret || current.host == firstHost) connection.setRequestProperty(name, value)
        }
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
                code == HttpURLConnection.HTTP_UNAUTHORIZED && "Authorization" in headers ->
                    throw DirectoryKeyException()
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

internal fun sha1(text: String): String =
    MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xFF) }
