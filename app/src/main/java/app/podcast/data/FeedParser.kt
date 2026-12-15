package app.podcast.data

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads RSS 2.0 podcast feeds, including the iTunes and content namespaces.
 * XML parsing uses the standard DOM parser, so the same code runs on Android and in JVM tests.
 */
object FeedParser {
    private const val MAX_DESCRIPTION = 4_000
    private const val MAX_EPISODES = 150

    private val SCRIPT_OR_STYLE = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
    private val LINE_BREAK = Regex("(?i)<br\\s*/?>")
    private val BLOCK_END = Regex("(?i)</(p|div|li|h[1-6]|tr)>")
    private val INLINE_TAG = Regex(
        "(?i)</?(a|abbr|b|bdi|bdo|cite|code|em|font|i|mark|s|small|span|strong|sub|sup|u)\\b[^>]*>",
    )
    private val ANY_TAG = Regex("(?s)<[^>]+>")
    private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);")

    private val FEED_DATE_FORMATTERS = listOf(
        DateTimeFormatter.RFC_1123_DATE_TIME,
        DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm Z", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm zzz", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss zzz", Locale.ENGLISH),
    )

    fun parse(xml: ByteArray, podcast: Podcast): FeedResult? {
        val document = parseDocument(xml) ?: return null
        val root = document.documentElement ?: return null
        val channel = if (root.localNameOrName() == "channel") root
        else root.children().firstOrNull { it.localNameOrName() == "channel" } ?: return null

        val title = channel.firstText("title")?.let(::cleanInline).orEmpty().ifBlank { podcast.title }
        val author = channel.firstText("author", "managingEditor", "creator")
            ?.let(::cleanInline).orEmpty().ifBlank { podcast.author }
        val description = channel.firstText("description", "summary")
            ?.let(::cleanDescription).orEmpty().ifBlank { podcast.description }
        val artwork = channelArtwork(channel).orEmpty().ifBlank { podcast.artworkUrl }
        val category = channel.children()
            .firstOrNull { it.localNameOrName() == "category" && it.getAttribute("text").isNotBlank() }
            ?.getAttribute("text")?.let(::cleanInline).orEmpty().ifBlank { podcast.category }

        val show = podcast.copy(
            title = title,
            author = author,
            description = description,
            artworkUrl = artwork,
            category = category,
        )

        val episodes = channel.children()
            .filter { it.localNameOrName() == "item" }
            .mapNotNull { parseItem(it, show) }
            .distinctBy { it.id }
            .sortedWith(compareByDescending<Episode> { it.publishedAt }.thenByDescending { it.title })
            .take(MAX_EPISODES)

        return FeedResult(podcast = show, episodes = episodes)
    }

    private fun parseDocument(xml: ByteArray): Document? = try {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isExpandEntityReferences = false
        runCatching { factory.isXIncludeAware = false }
        runCatching { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        runCatching {
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        }
        runCatching {
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        runCatching {
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        builder.parse(ByteArrayInputStream(xml))
    } catch (_: Exception) {
        null
    }

    private fun parseItem(item: Element, podcast: Podcast): Episode? {
        val audioUrl = itemAudioUrl(item) ?: return null
        val title = item.firstText("title")?.let(::cleanInline).orEmpty().ifBlank { "Untitled episode" }
        val guid = item.firstText("guid")?.trim().orEmpty()
        val description = item.firstText("description", "summary", "encoded")
            ?.let(::cleanDescription).orEmpty().take(MAX_DESCRIPTION)
        val durationMs = parseDurationMs(item.firstText("duration"))
        val publishedAt = parseFeedDate(item.firstText("pubDate", "published", "updated", "created"))
        val artwork = item.children()
            .firstOrNull {
                (it.localNameOrName() == "image" || it.localNameOrName() == "thumbnail") &&
                    it.getAttribute("href").isNotBlank()
            }
            ?.getAttribute("href")?.trim()?.takeIf(::isFeedUrl)
            ?: podcast.artworkUrl

        val identity = guid.ifBlank { audioUrl }
        return Episode(
            id = podcast.id + ":" + sha256(identity).take(32),
            podcastId = podcast.id,
            podcastTitle = podcast.title,
            podcastArtworkUrl = podcast.artworkUrl,
            title = title,
            description = description,
            publishedAt = publishedAt,
            durationMs = durationMs,
            audioUrl = audioUrl,
            artworkUrl = artwork,
        )
    }

    private fun itemAudioUrl(item: Element): String? {
        for (child in item.children()) {
            when (child.localNameOrName()) {
                "enclosure" -> {
                    val url = child.getAttribute("url").trim()
                    if (isFeedUrl(url)) return url
                }

                "link" -> {
                    if (child.getAttribute("rel").equals("enclosure", ignoreCase = true)) {
                        val url = child.getAttribute("href").trim()
                        if (isFeedUrl(url)) return url
                    }
                }

                "content" -> {
                    val url = child.getAttribute("url").trim()
                    val type = child.getAttribute("type").lowercase(Locale.US)
                    val medium = child.getAttribute("medium").lowercase(Locale.US)
                    if (isFeedUrl(url) && (type.startsWith("audio") || medium == "audio")) return url
                }
            }
        }
        return null
    }

    private fun channelArtwork(channel: Element): String? {
        for (child in channel.children()) {
            val name = child.localNameOrName()
            if (name != "image" && name != "thumbnail") continue
            val href = child.getAttribute("href").trim()
            if (isFeedUrl(href)) return href
            val nested = child.children()
                .firstOrNull { it.localNameOrName() == "url" }
                ?.textContent?.trim().orEmpty()
            if (isFeedUrl(nested)) return nested
        }
        return null
    }

    private fun Element.firstText(vararg names: String): String? {
        for (name in names) {
            val child = children().firstOrNull { it.localNameOrName() == name } ?: continue
            val text = child.textContent?.takeIf { it.isNotBlank() }
            if (text != null) return text
        }
        return null
    }

    private fun Element.children(): List<Element> {
        val result = ArrayList<Element>()
        var node = firstChild
        while (node != null) {
            if (node is Element) result.add(node)
            node = node.nextSibling
        }
        return result
    }

    private fun Element.localNameOrName(): String = localName ?: nodeName.substringAfter(':')

    /** Accepts "HH:MM:SS", "MM:SS", or a plain number of seconds. */
    internal fun parseDurationMs(raw: String?): Long {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0L
        if (text.matches(Regex("^\\d+(\\.\\d+)?$"))) {
            return (text.toDouble() * 1000.0).toLong()
        }
        val parts = text.split(":").map { it.trim() }
        if (parts.any { it.isEmpty() || it.toDoubleOrNull() == null }) return 0L
        val numbers = parts.map { it.toDouble() }
        return when (numbers.size) {
            2 -> ((numbers[0] * 60.0) + numbers[1]).times(1000.0).toLong()
            3 -> ((numbers[0] * 3600.0) + (numbers[1] * 60.0) + numbers[2]).times(1000.0).toLong()
            else -> 0L
        }
    }

    /** Parses the date formats used by podcast feeds. Returns 0 when the date is missing or invalid. */
    internal fun parseFeedDate(raw: String?): Long {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0L

        for (formatter in FEED_DATE_FORMATTERS) {
            runCatching { return OffsetDateTime.parse(text, formatter).toInstant().toEpochMilli() }
            runCatching { return ZonedDateTime.parse(text, formatter).toInstant().toEpochMilli() }
        }
        runCatching { return Instant.parse(text).toEpochMilli() }
        runCatching {
            return OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
        }
        runCatching {
            return LocalDateTime.parse(text, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                .toInstant(ZoneOffset.UTC).toEpochMilli()
        }
        runCatching {
            return LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE)
                .atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        }
        return 0L
    }

    /** Converts HTML episode notes into readable plain text. */
    internal fun stripHtml(input: String): String {
        if (input.isBlank()) return ""
        var text = SCRIPT_OR_STYLE.replace(input, " ")
        text = LINE_BREAK.replace(text, "\n")
        text = BLOCK_END.replace(text, "\n")
        // Inline tags must vanish without adding a space before punctuation. "<i>notes</i>."
        text = INLINE_TAG.replace(text, "")
        text = ANY_TAG.replace(text, " ")
        text = decodeEntities(text)
        return text
            .replace('\u00A0', ' ')
            .replace(Regex("[\\t\\r ]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun cleanInline(text: String): String = stripHtml(text).replace(Regex("\\s+"), " ").trim()

    private fun cleanDescription(text: String): String = stripHtml(text).take(MAX_DESCRIPTION)

    private fun decodeEntities(text: String): String = ENTITY.replace(text) { match ->
        val body = match.groupValues[1]
        when {
            body.startsWith("#x", ignoreCase = true) ->
                body.substring(2).toIntOrNull(16)?.let(::codePointString) ?: match.value

            body.startsWith("#") ->
                body.substring(1).toIntOrNull()?.let(::codePointString) ?: match.value

            else -> when (body.lowercase(Locale.US)) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                "ndash" -> "–"
                "mdash" -> "—"
                "hellip" -> "…"
                "rsquo" -> "’"
                "lsquo" -> "‘"
                "ldquo" -> "“"
                "rdquo" -> "”"
                "copy" -> "©"
                else -> match.value
            }
        }
    }

    private fun codePointString(codePoint: Int): String =
        if (Character.isValidCodePoint(codePoint)) String(Character.toChars(codePoint)) else ""
}
