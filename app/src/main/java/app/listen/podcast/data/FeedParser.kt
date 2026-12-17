package app.listen.podcast.data

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.io.StringReader
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/**
 * Reads RSS podcast feeds (and Atom ones with audio links), including the iTunes, media and
 * content namespaces. The feed is read as a stream and only the newest episodes are kept, so a
 * show with thousands of episodes takes little memory. It uses the standard SAX parser, so the
 * same code runs on Android and in JVM tests.
 */
object FeedParser {
    private const val MAX_DESCRIPTION = 4_000

    /** How many episodes are read unless more are asked for. */
    const val USUAL_EPISODES = 150

    /** Enough for any show, and still a limit. */
    const val ALL_EPISODES = 10_000

    /** Longest raw text kept for one element, before its HTML is cleaned up. */
    private const val MAX_RAW_TEXT = 60_000

    private val SCRIPT_OR_STYLE = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
    private val LINE_BREAK = Regex("(?i)<br\\s*/?>")
    private val BLOCK_END = Regex("(?i)</(p|div|li|h[1-6]|tr)>")
    private val INLINE_TAG = Regex(
        "(?i)</?(a|abbr|b|bdi|bdo|cite|code|em|font|i|mark|s|small|span|strong|sub|sup|u)\\b[^>]*>",
    )
    private val ANY_TAG = Regex("(?s)<[^>]+>")
    private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);")

    private val MAIL_DATE = Regex(
        "(\\d{1,2})[ -]+([A-Za-z]{3,9})\\.?,?[ -]+(\\d{4}|\\d{2})[ ,]+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?:\\.\\d+)?\\s*([A-Za-z]+|[+-]\\d{2}:?\\d{2})?",
    )
    private val NUMERIC_ZONE = Regex("^([+-])(\\d{2}):?(\\d{2})$")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val NAMED_ZONES = mapOf(
        "EST" to -5, "EDT" to -4, "CST" to -6, "CDT" to -5, "MST" to -7, "MDT" to -6,
        "PST" to -8, "PDT" to -7, "AKST" to -9, "AKDT" to -8, "HST" to -10,
        "BST" to 1, "CET" to 1, "CEST" to 2, "EET" to 2, "EEST" to 3, "JST" to 9, "AEST" to 10, "AEDT" to 11,
    )

    fun parse(xml: ByteArray, podcast: Podcast, limit: Int = USUAL_EPISODES): FeedResult? =
        parse(ByteArrayInputStream(xml), podcast, limit)

    /**
     * Reads the newest [limit] episodes of [podcast]'s feed, or returns null when it isn't a feed. When the feed breaks
     * off or turns invalid part way, the episodes read up to there are returned as partial.
     */
    fun parse(xml: InputStream, podcast: Podcast, limit: Int = USUAL_EPISODES): FeedResult? {
        val handler = FeedHandler(limit)
        val complete = try {
            newParser().parse(InputSource(skipLeadingSpace(xml)), handler)
            true
        } catch (error: Exception) {
            if (handler.items.isEmpty()) {
                if (error is java.io.IOException) throw error
                return null
            }
            false
        }
        if (!handler.foundChannel) return null

        val show = podcast.copy(
            title = handler.channelText("title")?.let(::cleanInline).orEmpty().ifBlank { podcast.title },
            author = handler.channelText("author", "managingEditor", "creator")
                ?.let(::cleanInline).orEmpty().ifBlank { podcast.author },
            description = handler.channelText("description", "summary", "subtitle")
                ?.let(::cleanDescription).orEmpty().ifBlank { podcast.description },
            artworkUrl = handler.channelArtwork.orEmpty().ifBlank { podcast.artworkUrl },
            category = handler.category?.let(::cleanInline).orEmpty().ifBlank { podcast.category },
        )
        val episodes = newest(handler.items.values, limit).map { it.toEpisode(show) }
        return FeedResult(podcast = show, episodes = episodes, partial = !complete)
    }

    private fun newParser() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = true
        listOf(
            "http://xml.org/sax/features/external-general-entities",
            "http://xml.org/sax/features/external-parameter-entities",
            "http://apache.org/xml/features/nonvalidating/load-external-dtd",
        ).forEach { feature -> runCatching { setFeature(feature, false) } }
    }.newSAXParser()

    /** Some feeds start with blank lines, which XML doesn't allow before its declaration. */
    private fun skipLeadingSpace(source: InputStream): InputStream {
        val stream = PushbackInputStream(source, 3)
        while (true) {
            val next = stream.read()
            if (next < 0) return stream
            if (next != ' '.code && next != '\n'.code && next != '\r'.code && next != '\t'.code) {
                stream.unread(next)
                return stream
            }
        }
    }

    /** The newest items first; items without a date follow, in the feed's own order. */
    private fun newest(items: Collection<FeedItem>, limit: Int): List<FeedItem> =
        items.sortedByDescending { it.publishedAt }.take(limit)

    /** One episode as read from the feed, before the show's own details are known. */
    private class FeedItem(
        val identity: String,
        val title: String,
        val description: String,
        val publishedAt: Long,
        val durationMs: Long,
        val audioUrl: String,
        val artworkUrl: String,
        val chaptersUrl: String,
        val chapters: List<Chapter>,
    ) {
        fun toEpisode(show: Podcast) = Episode(
            id = show.id + ":" + sha256(identity).take(32),
            podcastId = show.id,
            podcastTitle = show.title,
            podcastArtworkUrl = show.artworkUrl,
            title = title,
            description = description,
            publishedAt = publishedAt,
            durationMs = durationMs,
            audioUrl = audioUrl,
            artworkUrl = artworkUrl.ifBlank { show.artworkUrl },
            chaptersUrl = chaptersUrl,
            chapters = chapters,
        )
    }

    /** Collects the channel's details and its playable items as the parser walks the feed. */
    private class FeedHandler(private val limit: Int) : DefaultHandler() {
        val items = LinkedHashMap<String, FeedItem>()
        var foundChannel = false
        var category: String? = null
        val channelArtwork: String? get() = channelImage ?: channelImageFallback

        private var channelImage: String? = null
        private var channelImageFallback: String? = null
        private val channelTexts = HashMap<String, String>()

        private var depth = 0
        private var channelDepth = -1
        private var itemDepth = -1

        private var itemTexts = HashMap<String, String>()
        private var itemImage: String? = null
        private var itemAudio: String? = null
        private var itemAudioFallback: String? = null
        private var itemChaptersUrl: String? = null
        private var itemChapters = ArrayList<Chapter>()

        /** The direct child of the channel or item whose text is being collected. */
        private var field: String? = null
        private var fieldDepth = -1
        private val text = StringBuilder()

        fun channelText(vararg names: String): String? = names.firstNotNullOfOrNull { channelTexts[it] }

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
            InputSource(StringReader(""))

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            val name = simpleName(localName, qName)
            depth++
            when {
                itemDepth < 0 && (name == "item" || name == "entry") -> {
                    itemDepth = depth
                    itemTexts = HashMap()
                    itemImage = null
                    itemAudio = null
                    itemAudioFallback = null
                    itemChaptersUrl = null
                    itemChapters = ArrayList()
                    field = null
                }

                channelDepth < 0 && (name == "channel" || (name == "feed" && depth == 1)) -> {
                    channelDepth = depth
                    foundChannel = true
                }

                itemDepth > 0 -> startInItem(name, attributes)
                channelDepth > 0 -> startInChannel(name, attributes)
            }
        }

        private fun startInItem(name: String, attributes: Attributes) {
            readAudio(name, attributes)
            readChapters(name, attributes)
            if (depth != itemDepth + 1) return
            if (name == "image" || name == "thumbnail") {
                val link = attributes.getValue("href") ?: attributes.getValue("url")
                if (itemImage == null) itemImage = link?.let(::cleanMediaUrl)
            }
            startField(name)
        }

        /** Chapters come as a link to a file, or as a list in the feed. */
        private fun readChapters(name: String, attributes: Attributes) {
            if (name == "chapters" && itemChaptersUrl == null) {
                itemChaptersUrl = attributes.getValue("url")?.let(::cleanMediaUrl)
            }
            if (name == "chapter") {
                val start = attributes.getValue("start")?.let(::parseChapterTime) ?: return
                itemChapters += Chapter(start, attributes.getValue("title").orEmpty().trim())
            }
        }

        private fun startInChannel(name: String, attributes: Attributes) {
            if (depth == channelDepth + 2 && name == "url" && field == "image") {
                text.setLength(0)
                return
            }
            if (depth != channelDepth + 1) return
            when (name) {
                "image", "thumbnail" ->
                    if (channelImage == null) channelImage = attributes.getValue("href")?.let(::cleanMediaUrl)
                "category" -> if (category == null) {
                    category = attributes.getValue("text")?.takeIf { it.isNotBlank() }
                }
            }
            startField(name)
        }

        private fun startField(name: String) {
            field = name
            fieldDepth = depth
            text.setLength(0)
        }

        /** Takes the first audio file; a file of an unknown kind is kept in case there's no other. */
        private fun readAudio(name: String, attributes: Attributes) {
            val type = attributes.getValue("type").orEmpty().lowercase(Locale.US)
            val link = when (name) {
                "enclosure" -> attributes.getValue("url")
                "link" -> attributes.getValue("href")
                    .takeIf { attributes.getValue("rel").equals("enclosure", ignoreCase = true) }
                "content" -> attributes.getValue("url")
                    .takeIf { type.startsWith("audio") || attributes.getValue("medium") == "audio" }
                else -> null
            }?.trim() ?: return
            if (cleanMediaUrl(link) == null) return
            when {
                type.startsWith("image") || type.startsWith("text") || type == "application/pdf" -> Unit
                type.startsWith("audio") -> if (itemAudio == null) itemAudio = link
                itemAudioFallback == null -> itemAudioFallback = link
            }
        }

        override fun characters(chars: CharArray, start: Int, length: Int) {
            if (field == null) return
            val room = MAX_RAW_TEXT - text.length
            if (room > 0) text.append(chars, start, minOf(length, room))
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val name = simpleName(localName, qName)
            when {
                depth == itemDepth -> {
                    finishItem()
                    itemDepth = -1
                    field = null
                }

                field != null && depth == fieldDepth -> finishField()

                itemDepth < 0 && field == "image" && name == "url" && channelImageFallback == null ->
                    channelImageFallback = cleanMediaUrl(text.toString())
            }
            depth--
        }

        private fun finishField() {
            val name = field ?: return
            val target = if (itemDepth > 0) itemTexts else channelTexts
            if (name !in target && text.isNotBlank()) target[name] = text.toString()
            field = null
        }

        private fun finishItem() {
            val rawAudio = itemAudio ?: itemAudioFallback ?: return
            fun itemText(vararg names: String) = names.firstNotNullOfOrNull { itemTexts[it] }
            val identity = itemText("guid", "id")?.trim().orEmpty().ifBlank { rawAudio }
            if (identity in items) return
            items[identity] = FeedItem(
                identity = identity,
                title = itemText("title")?.let(::cleanInline).orEmpty().ifBlank { "Untitled episode" },
                description = itemText("description", "encoded", "summary", "content")
                    ?.let(::cleanDescription).orEmpty(),
                publishedAt = parseFeedDate(itemText("pubDate", "published", "updated", "created", "date")),
                durationMs = parseDurationMs(itemText("duration")),
                audioUrl = cleanMediaUrl(rawAudio) ?: rawAudio,
                artworkUrl = itemImage.orEmpty(),
                chaptersUrl = itemChaptersUrl.orEmpty(),
                chapters = tidyChapters(itemChapters),
            )
            if (items.size >= limit * 4) {
                val kept = newest(items.values, limit)
                items.clear()
                kept.forEach { items[it.identity] = it }
            }
        }

        private fun simpleName(localName: String?, qName: String?): String =
            localName?.ifBlank { null } ?: qName.orEmpty().substringAfter(':')
    }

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

    /** Parses the dates found in podcast feeds. Returns 0 when the date is missing or invalid. */
    internal fun parseFeedDate(raw: String?): Long {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0L
        parseMailDate(text)?.let { return it }
        val iso = text.replaceFirst(' ', 'T')
        runCatching { return OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC).toEpochMilli() }
        runCatching { return LocalDate.parse(text).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }
        return 0L
    }

    /**
     * Reads "Tue, 1 Dec 2026 10:00:00 EST" and its many variations. The weekday is ignored, since
     * feeds often get it wrong, and so are full or four-letter month names.
     */
    private fun parseMailDate(text: String): Long? {
        val match = MAIL_DATE.find(text) ?: return null
        val (day, monthName, yearText, hour, minute, second, zone) = match.destructured
        val month = MONTHS.indexOf(monthName.take(3).lowercase(Locale.US)) + 1
        if (month == 0) return null
        val year = yearText.toInt().let { if (it < 70) it + 2000 else if (it < 100) it + 1900 else it }
        return runCatching {
            LocalDateTime.of(year, month, day.toInt(), hour.toInt(), minute.toInt(), (second.toIntOrNull() ?: 0).coerceAtMost(59))
                .toInstant(zoneOffset(zone)).toEpochMilli()
        }.getOrNull()
    }

    /** "+0100", "-08:00", "GMT" or a North American zone name; anything else counts as UTC. */
    private fun zoneOffset(zone: String): ZoneOffset {
        val name = zone.trim().uppercase(Locale.US)
        NAMED_ZONES[name]?.let { return ZoneOffset.ofHours(it) }
        val match = NUMERIC_ZONE.find(name) ?: return ZoneOffset.UTC
        val (sign, hours, minutes) = match.destructured
        val total = hours.toInt() * 60 + minutes.toInt()
        return ZoneOffset.ofTotalSeconds((if (sign == "-") -total else total) * 60)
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
