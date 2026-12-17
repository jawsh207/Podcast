package app.listen.podcast.playback

import androidx.annotation.OptIn
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import app.listen.podcast.data.Chapter
import app.listen.podcast.data.tidyChapters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Chapters stored inside the audio file that's loaded, as many MP3s have. [PlaybackService] finds
 * them once the file is open and the player screen shows them; both run in the same process.
 */
object AudioChapters {
    data class Found(val episodeId: String, val chapters: List<Chapter>)

    private val _found = MutableStateFlow<Found?>(null)
    val found: StateFlow<Found?> = _found.asStateFlow()

    @OptIn(UnstableApi::class)
    internal fun read(episodeId: String, tracks: Tracks) {
        val chapters = ArrayList<Chapter>()
        for (group in tracks.groups) {
            for (track in 0 until group.length) {
                val metadata = group.getTrackFormat(track).metadata ?: continue
                for (index in 0 until metadata.length()) {
                    val frame = metadata.get(index) as? ChapterFrame ?: continue
                    chapters += Chapter(frame.startTimeMs.toLong(), titleOf(frame))
                }
            }
        }
        if (chapters.isNotEmpty()) _found.value = Found(episodeId, tidyChapters(chapters))
    }

    @OptIn(UnstableApi::class)
    private fun titleOf(frame: ChapterFrame): String =
        (0 until frame.subFrameCount).map(frame::getSubFrame)
            .filterIsInstance<TextInformationFrame>()
            .firstOrNull { it.id == "TIT2" }
            ?.values?.firstOrNull().orEmpty().trim()
}
