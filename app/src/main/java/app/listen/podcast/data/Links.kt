package app.listen.podcast.data

import java.net.URL
import java.net.URLDecoder

// Finds the feed behind a link from another app. Plain functions, so they can be unit tested.

private val WEB_LINK = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE)

/** Link types that other apps and websites use for "subscribe to this podcast". */
private val SUBSCRIBE_LINK = Regex("^(?:feed|podcast|pcast|itpc|rss):(?://)?(.+)$", RegexOption.IGNORE_CASE)

/**
 * The web addresses to try for what another app sent, best first. [text] can be a subscribe link such
 * as feed://example.com/rss, or shared words with a link somewhere in them. Empty when there's none.
 */
fun linksToTry(text: String): List<String> {
    val subscribe = SUBSCRIBE_LINK.find(text.trim())
    if (subscribe != null) {
        val rest = subscribe.groupValues[1]
        if (rest.startsWith("http://", ignoreCase = true) || rest.startsWith("https://", ignoreCase = true)) {
            return listOfNotNull(cleanMediaUrl(rest))
        }
        return listOfNotNull(cleanMediaUrl("https://$rest"), cleanMediaUrl("http://$rest"))
    }
    val link = WEB_LINK.find(text)?.value?.trimEnd('.', ',', ')', ';', '!', '\'') ?: return emptyList()
    return listOfNotNull(cleanMediaUrl(feedInside(link) ?: link))
}

/** Some "subscribe" pages only pass a feed's link on, so it can be read from their own. */
private fun feedInside(link: String): String? {
    val url = runCatching { URL(link) }.getOrNull() ?: return null
    val path = url.path.orEmpty()
    return when (url.host.lowercase().removePrefix("www.")) {
        "antennapod.org" -> url.query.orEmpty().split('&').firstOrNull { it.startsWith("url=") }
            ?.let { runCatching { URLDecoder.decode(it.removePrefix("url="), "UTF-8") }.getOrNull() }
            ?.takeIf { path.startsWith("/deeplink") }
            ?.let { if ("://" in it) it else "https://$it" }
        "subscribeonandroid.com" -> path.trim('/').takeIf { it.isNotEmpty() }
            ?.let { "https://$it" + if (url.query.isNullOrEmpty()) "" else "?${url.query}" }
        else -> null
    }
}

private val LINK_TAG = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
private val FEED_TYPE = Regex("type\\s*=\\s*[\"']?application/(?:rss|atom)\\+xml", RegexOption.IGNORE_CASE)
private val HREF = Regex("href\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)

/** The feed that a web page names as its own, as most shows' websites do. [address] is the page's. */
internal fun feedNamedBy(page: String, address: String): String? =
    LINK_TAG.findAll(page).map { it.value }.filter { FEED_TYPE.containsMatchIn(it) }.firstNotNullOfOrNull { tag ->
        val href = HREF.find(tag)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.replace("&amp;", "&")
        href?.let { runCatching { URL(URL(address), it.trim()).toString() }.getOrNull() }?.let(::cleanMediaUrl)
    }
