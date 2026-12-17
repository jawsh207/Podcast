package app.listen.podcast.data

/** Writes followed shows as an OPML file, which other podcast apps can import. */
object OpmlWriter {
    fun write(shows: List<Podcast>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n")
        append("  <head><title>Podcast subscriptions</title></head>\n  <body>\n")
        shows.filter { it.feedUrl.isNotBlank() }.forEach { show ->
            val title = escape(show.title)
            append("    <outline type=\"rss\" text=\"$title\" title=\"$title\" xmlUrl=\"${escape(show.feedUrl)}\"/>\n")
        }
        append("  </body>\n</opml>\n")
    }

    private fun escape(text: String): String = buildString {
        text.forEach { char ->
            when {
                char == '&' -> append("&amp;")
                char == '<' -> append("&lt;")
                char == '>' -> append("&gt;")
                char == '"' -> append("&quot;")
                // XML has no way to write these.
                char < ' ' || char == '￾' || char == '￿' -> append(' ')
                else -> append(char)
            }
        }
    }
}
