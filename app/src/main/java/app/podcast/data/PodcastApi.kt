package app.podcast.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Talks to the public Apple Podcasts directory and to podcast RSS feeds. No API key is needed. */
class PodcastApi {
    private val http = HttpFetcher()

    fun search(term: String): List<Podcast> {
        val encoded = URLEncoder.encode(term.trim(), "UTF-8")
        val url = "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=50&country=us&term=$encoded"
        val body = String(http.getBytes(url), Charsets.UTF_8)
        return DirectoryParser.parseLookup(body)
    }

    fun topShows(): List<Podcast> {
        val topBody = String(http.getBytes(TOP_SHOWS_URL), Charsets.UTF_8)
        val top = DirectoryParser.parseTop(topBody)
        if (top.isEmpty()) throw IOException(LOAD_SHOWS_ERROR)

        val ids = top.map { it.id.removePrefix("itunes:") }.distinct().joinToString(",")
        val lookupUrl = "https://itunes.apple.com/lookup?id=$ids&entity=podcast&country=us"
        val lookupBody = String(http.getBytes(lookupUrl), Charsets.UTF_8)
        val shows = DirectoryParser.enrichTop(top, lookupBody)
        if (shows.isEmpty()) throw IOException(LOAD_SHOWS_ERROR)
        return shows
    }

    fun fetchFeed(podcast: Podcast): FeedResult {
        if (!isFeedUrl(podcast.feedUrl)) {
            throw IllegalArgumentException("This show has no RSS feed link.")
        }
        val bytes = http.getBytes(podcast.feedUrl.trim())
        return FeedParser.parse(bytes, podcast)
            ?: throw IllegalArgumentException("This link is not a valid podcast feed.")
    }

    fun feedFromUrl(url: String, known: Podcast? = null): FeedResult {
        val clean = url.trim()
        if (!isFeedUrl(clean)) {
            throw IllegalArgumentException("Enter a full RSS feed link that starts with http:// or https://.")
        }
        val podcast = known?.copy(feedUrl = clean) ?: Podcast(
            id = "feed:" + sha256(clean).take(24),
            title = clean,
            feedUrl = clean,
        )
        return fetchFeed(podcast)
    }

    private companion object {
        const val TOP_SHOWS_URL =
            "https://rss.marketingtools.apple.com/api/v2/us/podcasts/top/25/podcasts.json"
        const val LOAD_SHOWS_ERROR = "Could not load shows. Try again."
    }
}

internal const val HTTP_USER_AGENT = "Podcast/1.0 (Android)"
internal const val HTTP_MAX_REDIRECTS = 12

/** Shared timeout, redirect and header setup for directory, feed and download requests. */
internal fun HttpURLConnection.preparePodcastRequest(connectTimeoutMs: Int, readTimeoutMs: Int) {
    instanceFollowRedirects = false
    connectTimeout = connectTimeoutMs
    readTimeout = readTimeoutMs
    setRequestProperty("User-Agent", HTTP_USER_AGENT)
    setRequestProperty("Accept", "*/*")
}

/** A small HTTP client with manual redirects, so http feeds can redirect to https. */
private class HttpFetcher {
    fun getBytes(url: String): ByteArray {
        var current = URL(url)
        repeat(HTTP_MAX_REDIRECTS) {
            val connection = current.openConnection() as HttpURLConnection
            connection.preparePodcastRequest(20_000, 25_000)
            connection.setRequestProperty("Accept-Encoding", "identity")
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("The server sent a redirect without a destination.")
                    current = URL(current, location)
                    return@repeat
                }
                if (code !in 200..299) {
                    throw IOException("The server returned HTTP $code.")
                }
                if (connection.contentLengthLong > MAX_RESPONSE_BYTES) {
                    throw IOException("The feed is too large.")
                }
                return connection.inputStream.use { input -> readLimited(input) }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("The server redirected too many times.")
    }

    private fun readLimited(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_RESPONSE_BYTES) throw IOException("The feed is too large.")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 10 * 1024 * 1024
    }
}
