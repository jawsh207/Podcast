package app.listen.podcast.data

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/**
 * Reads the subscription lists that podcast apps export, in the OPML format. Shows can be nested
 * in folders; the folders themselves are ignored.
 */
object OpmlParser {
    private const val MAX_BYTES = 10L * 1024 * 1024

    /** An "&" that doesn't start an XML entity. Some apps write feed links without escaping it. */
    private val BARE_AMPERSAND = Regex("&(?!(?:[a-zA-Z]+|#[0-9]+|#[xX][0-9a-fA-F]+);)")

    /**
     * The shows in [source], each once, in the file's order. Empty when there are none or it isn't
     * an OPML file. When the file breaks off part way, the shows up to there are returned.
     */
    fun parse(source: InputStream): List<Podcast> {
        val shows = Collector()
        try {
            val factory = SAXParserFactory.newInstance()
            listOf(
                "http://xml.org/sax/features/external-general-entities",
                "http://xml.org/sax/features/external-parameter-entities",
            ).forEach { feature -> runCatching { factory.setFeature(feature, false) } }
            factory.newSAXParser().parse(InputSource(repaired(LimitedStream(source, MAX_BYTES).readBytes())), shows)
        } catch (error: IOException) {
            throw error
        } catch (_: Exception) {
            // Not XML, or no longer: keep what was found.
        }
        return shows.found.values.toList()
    }

    /** Drops blank space before the XML and escapes bare ampersands. */
    private fun repaired(bytes: ByteArray): InputStream {
        val isUtf16 = bytes.size >= 2 && (bytes[0].toInt() and 0xFF) >= 0xFE && (bytes[1].toInt() and 0xFF) >= 0xFE
        if (isUtf16) return bytes.inputStream()
        // Latin-1 maps every byte to one character and back, whatever the file's real encoding is.
        val text = bytes.toString(Charsets.ISO_8859_1).trimStart(' ', '\t', '\r', '\n')
        return BARE_AMPERSAND.replace(text, "&amp;").toByteArray(Charsets.ISO_8859_1).inputStream()
    }

    private class Collector : DefaultHandler() {
        val found = LinkedHashMap<String, Podcast>()

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
            InputSource(StringReader(""))

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            val name = qName.orEmpty().ifEmpty { localName.orEmpty() }
            if (!name.equals("outline", ignoreCase = true)) return
            val link = cleanMediaUrl(attributes.named("xmlUrl") ?: attributes.named("url") ?: return) ?: return
            val title = listOf("title", "text").firstNotNullOfOrNull { attributes.named(it) } ?: link
            found.getOrPut(feedKey(link)) { Podcast(id = feedId(link), title = title, feedUrl = link) }
        }

        /** An attribute's text, whatever its capitals: apps write "xmlUrl", "xmlurl" and "xmlURL". */
        private fun Attributes.named(name: String): String? =
            (0 until length)
                .firstOrNull { getQName(it).orEmpty().ifEmpty { getLocalName(it) }.equals(name, ignoreCase = true) }
                ?.let { getValue(it).trim() }
                ?.ifEmpty { null }
    }
}
