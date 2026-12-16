package app.listen.podcast.data

import org.json.JSONException
import org.json.JSONObject

/** A named part of an episode. It runs until the next one starts. */
data class Chapter(val startMs: Long, val title: String)

private const val MAX_CHAPTERS = 500

/** In order, without unnamed or repeated ones. */
fun tidyChapters(chapters: List<Chapter>): List<Chapter> =
    chapters.filter { it.startMs >= 0L && it.title.isNotBlank() }
        .sortedBy { it.startMs }
        .distinctBy { it.startMs }
        .take(MAX_CHAPTERS)

/** Reads the JSON chapter file a feed can link to. Chapters marked as not for the list are left out. */
internal fun parseChapterFile(text: String): List<Chapter> = try {
    val listed = JSONObject(text).optJSONArray("chapters")?.objectList().orEmpty()
    tidyChapters(
        listed.filter { it.optBoolean("toc", true) }.mapNotNull { chapter ->
            val start = chapter.optDouble("startTime", -1.0)
            if (start.isNaN() || start < 0.0) null else Chapter((start * 1_000.0).toLong(), chapter.optString("title").trim())
        },
    )
} catch (_: JSONException) {
    emptyList()
}

/** "1:02:03.5", "02:03" or "123.5" in milliseconds, or null when it isn't a time. */
internal fun parseChapterTime(text: String): Long? {
    val parts = text.trim().split(":").map { it.toDoubleOrNull() ?: return null }
    if (parts.size > 3 || parts.any { it < 0.0 || !it.isFinite() }) return null
    return (parts.fold(0.0) { total, part -> total * 60.0 + part } * 1_000.0).toLong()
}

/** The index of the chapter playing at [positionMs], or -1 before the first one. */
fun List<Chapter>.indexAt(positionMs: Long): Int = indexOfLast { it.startMs <= positionMs }
