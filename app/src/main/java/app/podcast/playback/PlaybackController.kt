package app.podcast.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.podcast.data.Episode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/** A snapshot of the player, readable by Compose. */
data class ControllerState(
    val connected: Boolean = false,
    val mediaId: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
    val ended: Boolean = false,
    val error: String? = null,
)

/**
 * Connects the UI to [PlaybackService] through a MediaController.
 * The service keeps playing when the activity goes away.
 */
class PlaybackController(
    context: Context,
    private val scope: CoroutineScope,
    private val onEnded: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)
    private val _state = MutableStateFlow(ControllerState())
    val state: StateFlow<ControllerState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var future: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private var pendingAction: (MediaController.() -> Unit)? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            publish(player)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                controller?.currentMediaItem?.mediaId?.let(onEnded)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update {
                it.copy(error = error.message ?: "Playback failed. Check your connection and try again.")
            }
        }
    }

    init {
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val connection = MediaController.Builder(appContext, token).buildAsync()
        future = connection
        connection.addListener({
            try {
                val connected = connection.get()
                controller = connected
                connected.addListener(listener)
                _state.update { it.copy(connected = true, error = null) }
                pendingAction?.invoke(connected)
                pendingAction = null
                publish(connected)
            } catch (error: Exception) {
                _state.update {
                    it.copy(error = error.message ?: "Could not connect to playback.")
                }
            }
        }, mainExecutor)

        // Keep the position fresh while audio plays.
        scope.launch {
            while (isActive) {
                val active = controller
                if (active != null && _state.value.isPlaying) publish(active)
                delay(500)
            }
        }
    }

    fun play(episode: Episode, localPath: String?, startPositionMs: Long, speed: Float) {
        val action: MediaController.() -> Unit = {
            val localFile = localPath?.let(::File)
            val uri = if (localFile != null && localFile.exists()) {
                Uri.fromFile(localFile)
            } else {
                episode.audioUrl.toUri()
            }
            val artwork = episode.artworkUrl.ifBlank { episode.podcastArtworkUrl }
            val item = MediaItem.Builder()
                .setMediaId(episode.id)
                .setUri(uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(episode.title)
                        .setArtist(episode.podcastTitle)
                        .setArtworkUri(artwork.takeIf { it.isNotBlank() }?.toUri())
                        .build(),
                )
                .build()
            _state.update { it.copy(error = null) }
            setMediaItem(item, startPositionMs.coerceAtLeast(0L))
            prepare()
            setPlaybackSpeed(speed)
            play()
        }
        val connected = controller
        if (connected != null) connected.action() else pendingAction = action
    }

    fun togglePlayback() {
        val active = controller ?: return
        when {
            active.playbackState == Player.STATE_ENDED -> {
                active.seekTo(0L)
                active.play()
            }

            active.isPlaying -> active.pause()
            else -> {
                if (active.playbackState == Player.STATE_IDLE) active.prepare()
                active.play()
            }
        }
    }

    fun pause() {
        controller?.pause()
    }

    /** Stops playback and removes the current item, so another episode can open paused. */
    fun clear() {
        val action: MediaController.() -> Unit = {
            pause()
            clearMediaItems()
        }
        val connected = controller
        if (connected != null) connected.action() else pendingAction = action
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun seekBy(deltaMs: Long) {
        val active = controller ?: return
        val target = (active.currentPosition + deltaMs).coerceAtLeast(0L)
        val duration = active.duration
        active.seekTo(if (duration != C.TIME_UNSET && duration > 0L) minOf(target, duration) else target)
    }

    fun setSpeed(speed: Float) {
        controller?.setPlaybackSpeed(speed)
    }

    fun release() {
        controller?.removeListener(listener)
        controller?.release()
        future?.let { MediaController.releaseFuture(it) }
        controller = null
        future = null
        pendingAction = null
    }

    private fun publish(player: Player) {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val position = player.currentPosition.coerceAtLeast(0L)
        _state.update { current ->
            current.copy(
                mediaId = player.currentMediaItem?.mediaId,
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                positionMs = if (duration > 0L) position.coerceAtMost(duration) else position,
                durationMs = duration,
                speed = player.playbackParameters.speed,
                ended = player.playbackState == Player.STATE_ENDED,
                error = if (player.playerError != null) {
                    player.playerError?.message ?: current.error
                } else {
                    null
                },
            )
        }
    }
}
