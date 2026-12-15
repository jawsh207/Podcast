package app.listen.podcast.data

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The speeds offered in Settings and the player. */
val PLAYBACK_SPEEDS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f)

fun sha256(text: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { byte ->
        (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
    }
}

private val LINK = Regex("(?i)^(https?)://([^/?#]+)([^\\r\\n]*)$")
private val HOST = Regex("^(\\[[0-9a-fA-F:.]+]|[\\p{L}\\p{N}._-]+)(:\\d{1,5})?$")

/** True when the text is a full http(s) link with a host. */
fun isFeedUrl(text: String): Boolean {
    val match = LINK.find(text.trim()) ?: return false
    val host = match.groupValues[2].substringAfterLast('@')
    return HOST.matches(host) && host.any { it.isLetterOrDigit() }
}

/**
 * [raw] as a link that can be requested: spaces, brackets, pipes and other characters that feeds
 * leave unescaped are percent-encoded, and everything already encoded is left alone. Null when it
 * isn't an http(s) link at all.
 */
fun cleanMediaUrl(raw: String): String? {
    val text = raw.trim()
    if (!isFeedUrl(text)) return null
    val match = LINK.find(text) ?: return null
    val (scheme, host, rest) = match.destructured
    val out = StringBuilder(text.length + 16).append(scheme.lowercase(Locale.US)).append("://").append(host)
    var index = 0
    while (index < rest.length) {
        val codePoint = rest.codePointAt(index)
        val length = Character.charCount(codePoint)
        val char = rest[index]
        when {
            char == '%' && !isPercentCode(rest, index) -> out.append("%25")
            codePoint <= 0x20 || codePoint >= 0x7F || char in "[]|{}^`\\\"<>" ->
                rest.substring(index, index + length).toByteArray(Charsets.UTF_8).forEach { byte ->
                    out.append('%').append(String.format(Locale.US, "%02X", byte.toInt() and 0xFF))
                }
            else -> out.append(char)
        }
        index += length
    }
    return out.toString()
}

private fun isPercentCode(text: String, index: Int): Boolean =
    index + 2 < text.length && text[index + 1].isHexDigit() && text[index + 2].isHexDigit()

private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

/** A feed link reduced to what identifies the feed, so http/https and "www." variants match. */
fun feedKey(url: String): String {
    val text = url.trim()
    val match = LINK.find(text) ?: return text
    val host = match.groupValues[2].lowercase(Locale.US).removePrefix("www.")
    return host + match.groupValues[3].substringBefore('#').trimEnd('/')
}

/**
 * Where to start an episode: its saved position, or the beginning when it was played through or
 * has only a few seconds left.
 */
fun startPosition(positionMs: Long, durationMs: Long, played: Boolean): Long = when {
    played || positionMs <= 0L -> 0L
    durationMs > 0L && positionMs in (durationMs - NEARLY_DONE_MS)..durationMs -> 0L
    else -> positionMs
}

/** An episode with less than this left counts as finished. */
const val NEARLY_DONE_MS = 10_000L

/** "1 hr 5 min", "42 min", "Under 1 min", or empty when the duration is unknown. */
fun formatDuration(ms: Long): String {
    if (ms <= 0L) return ""
    if (ms < 60_000L) return "Under 1 min"
    val minutes = (ms + 30_000L) / 60_000L
    val hours = minutes / 60L
    val rest = minutes % 60L
    return when {
        hours == 0L -> "$minutes min"
        rest == 0L -> "$hours hr"
        else -> "$hours hr $rest min"
    }
}

/** "1:05:09" or "42:10" for the player's time labels. */
fun formatClock(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/** "Today", "Yesterday", "15 Dec", or "15 Dec 2025". */
fun formatDate(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val locale = Locale.getDefault()
    return when {
        date == today -> "Today"
        date == today.minusDays(1) -> "Yesterday"
        date.year == today.year -> date.format(DateTimeFormatter.ofPattern("d MMM", locale))
        else -> date.format(DateTimeFormatter.ofPattern("d MMM yyyy", locale))
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", value, units[unit])
}

/** "1x", "1.25x", "1.5x", "2x". */
fun formatSpeed(speed: Float): String {
    val rounded = (speed * 100f).toInt() / 100f
    val text = if (rounded % 1f == 0f) rounded.toInt().toString() else rounded.toString()
    return "${text}x"
}

/** A safe file extension for the audio link, defaulting to mp3. */
fun fileExtension(audioUrl: String): String {
    val path = runCatching { URI(audioUrl.trim()).path }.getOrNull()
        ?: audioUrl.substringBefore('?').substringBefore('#')
    val ext = path.substringAfterLast('.', "").lowercase(Locale.US)
    return ext.takeIf {
        it in setOf("mp3", "m4a", "m4b", "mp4", "aac", "ogg", "oga", "opus", "wav", "flac")
    } ?: "mp3"
}

fun mimeTypeFor(ext: String): String = when (ext.lowercase(Locale.US)) {
    "m4a", "m4b", "mp4" -> "audio/mp4"
    "aac" -> "audio/aac"
    "ogg", "oga", "opus" -> "audio/ogg"
    "wav" -> "audio/wav"
    "flac" -> "audio/flac"
    else -> "audio/mpeg"
}

/** Podcast Index turned down the key saved in Settings. */
class DirectoryKeyException : java.io.IOException("Key not accepted")

/** A short message that makes sense to a listener. */
fun friendlyError(error: Throwable): String = when (error) {
    is UnknownHostException -> "No internet connection."
    is DirectoryKeyException -> "Podcast Index did not accept your key. Check it in Settings."
    is SocketTimeoutException -> "The server took too long to answer."
    is ConnectException -> "Could not connect to the server."
    else -> error.message?.takeIf { it.isNotBlank() } ?: "Something went wrong."
}
