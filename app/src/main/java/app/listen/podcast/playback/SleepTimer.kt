package app.listen.podcast.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** When playback should pause by itself. */
sealed interface SleepChoice {
    /** At this time, in milliseconds since 1970. */
    data class At(val time: Long) : SleepChoice

    data object EndOfEpisode : SleepChoice
}

/** The sleep timer the screens set and [PlaybackService] carries out. Both run in the same process. */
object SleepTimer {
    private val _choice = MutableStateFlow<SleepChoice?>(null)

    /** The timer that's running, or null. */
    val choice: StateFlow<SleepChoice?> = _choice.asStateFlow()

    fun pauseIn(minutes: Int) {
        _choice.value = SleepChoice.At(System.currentTimeMillis() + minutes * 60_000L)
    }

    fun pauseAtEndOfEpisode() {
        _choice.value = SleepChoice.EndOfEpisode
    }

    fun cancel() {
        _choice.value = null
    }
}
