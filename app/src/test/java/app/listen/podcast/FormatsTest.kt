package app.listen.podcast

import app.listen.podcast.data.cleanMediaUrl
import app.listen.podcast.data.feedKey
import app.listen.podcast.data.fileExtension
import app.listen.podcast.data.formatBytes
import app.listen.podcast.data.formatClock
import app.listen.podcast.data.formatDuration
import app.listen.podcast.data.formatSpeed
import app.listen.podcast.data.isFeedUrl
import app.listen.podcast.data.mimeTypeFor
import app.listen.podcast.data.sha256
import app.listen.podcast.data.startPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun recognisesFeedLinks() {
        assertTrue(isFeedUrl("https://example.com/feed.xml"))
        assertTrue(isFeedUrl("http://my_show.example.com:8080/rss"))
        assertFalse(isFeedUrl("example.com/feed.xml"))
        assertFalse(isFeedUrl("https://"))
        assertFalse(isFeedUrl("https:///path"))
        assertFalse(isFeedUrl("not a link"))
    }

    @Test
    fun escapesOnlyWhatNeedsEscaping() {
        assertEquals("https://e.com/a%20b.mp3?x=1&y=%7C", cleanMediaUrl(" https://e.com/a b.mp3?x=1&y=| "))
        assertEquals("https://e.com/a%20b.mp3", cleanMediaUrl("https://e.com/a%20b.mp3"))
        assertEquals("https://e.com/100%25.mp3", cleanMediaUrl("https://e.com/100%.mp3"))
        assertEquals("https://e.com/caf%C3%A9.mp3", cleanMediaUrl("https://e.com/café.mp3"))
        assertEquals("https://e.com", cleanMediaUrl("https://e.com"))
        assertNull(cleanMediaUrl("ftp://e.com/a.mp3"))
    }

    @Test
    fun matchesTheSameFeedAcrossSchemes() {
        assertEquals(feedKey("http://www.Example.com/feed/"), feedKey("https://example.com/feed"))
        assertNotEquals(feedKey("https://example.com/Feed"), feedKey("https://example.com/feed"))
    }

    @Test
    fun resumesUnlessFinished() {
        val threeHours = 3 * 3_600_000L
        assertEquals(threeHours - 180_000L, startPosition(threeHours - 180_000L, threeHours, played = false))
        assertEquals(0L, startPosition(threeHours - 5_000L, threeHours, played = false))
        assertEquals(0L, startPosition(60_000L, threeHours, played = true))
        // The file can be longer than the feed says.
        assertEquals(threeHours + 60_000L, startPosition(threeHours + 60_000L, threeHours, played = false))
        assertEquals(60_000L, startPosition(60_000L, 0L, played = false))
    }
}
