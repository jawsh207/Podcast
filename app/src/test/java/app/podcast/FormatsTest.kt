package app.podcast

import app.podcast.data.fileExtension
import app.podcast.data.formatBytes
import app.podcast.data.formatClock
import app.podcast.data.formatDuration
import app.podcast.data.formatSpeed
import app.podcast.data.mimeTypeFor
import app.podcast.data.sha256
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatsTest {
    @Test
    fun formatsDurationsAndClocks() {
        assertEquals("", formatDuration(0L))
        assertEquals("Under 1 min", formatDuration(30_000L))
        assertEquals("5 min", formatDuration(5 * 60_000L))
        assertEquals("1 hr 5 min", formatDuration(65 * 60_000L))
        assertEquals("2 hr", formatDuration(120 * 60_000L))

        assertEquals("0:00", formatClock(0L))
        assertEquals("42:10", formatClock(42 * 60_000L + 10_000L))
        assertEquals("1:02:03", formatClock(3_723_000L))
        assertEquals("0:00", formatClock(-500L))
    }

    @Test
    fun formatsBytesAndSpeed() {
        assertEquals("0 B", formatBytes(0L))
        assertEquals("512 B", formatBytes(512L))
        assertEquals("1.5 KB", formatBytes(1536L))
        assertEquals("2.0 MB", formatBytes(2L * 1024L * 1024L))

        assertEquals("1x", formatSpeed(1f))
        assertEquals("1.25x", formatSpeed(1.25f))
        assertEquals("1.5x", formatSpeed(1.5f))
        assertEquals("2x", formatSpeed(2f))
    }

    @Test
    fun picksAudioFileExtensionsAndMimeTypes() {
        assertEquals("mp3", fileExtension("https://example.com/audio/episode.mp3?token=abc"))
        assertEquals("m4a", fileExtension("https://example.com/audio/episode.M4A"))
        assertEquals("ogg", fileExtension("https://example.com/audio/episode.ogg#t=10"))
        assertEquals("mp3", fileExtension("https://example.com/audio/episode"))
        assertEquals("audio/mpeg", mimeTypeFor("mp3"))
        assertEquals("audio/mp4", mimeTypeFor("m4a"))
    }

    @Test
    fun hashesTextToStableHex() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            sha256("abc"),
        )
    }
}
