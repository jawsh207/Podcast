package app.listen.podcast.playback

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
import app.listen.podcast.data.Episode
import app.listen.podcast.data.displayArtworkUrl
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Why an episode won't play. */
enum class PlaybackProblem { Offline, Refused, Unplayable, NotConnected }

/** One episode in the queue. */
data class QueueItem(val index: Int, val episodeId: String, val title: String, val show: String, val artworkUrl: String)

/** What the player is doing. The position is separate, since it changes all the time. */
data class ControllerState(
    val current: QueueItem? = null,
    /** True while the player means to play, including while it's still loading. */
    val wantsToPlay: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val speed: Float = 1f,
    val problem: PlaybackProblem? = null,
    /** The episodes after the current one. */
    val upNext: List<QueueItem> = emptyList(),
)

/** How far into the current episode playback is; the length is 0 until it's known. */
data class PlaybackPosition(val positionMs: Long = 0L, val durationMs: Long = 0L)

/**
 * Connects the screens to [PlaybackService]. The service keeps playing when the app goes away, and
 * the connection is made again when it's needed after the service has stopped.
 */
class PlaybackController(context: Context, scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(ControllerState())
    val state: StateFlow<ControllerState> = _state.asStateFlow()

    private val _position = MutableStateFlow(PlaybackPosition())
    val position: StateFlow<PlaybackPosition> = _position.asStateFlow()

    private var controller: MediaController? = null
    private var connecting: ListenableFuture<MediaController>? = null

    /** What to do once connected, in order. */
    private val waiting = ArrayDeque<(MediaController) -> Unit>()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish(player)
    }

    init {
        connect()
        scope.launch {
            state.map { it.isPlaying }.distinctUntilChanged().collectLatest { playing ->
                while (playing) {
                    controller?.let(::publishPosition)
                    delay(500)
                }
            }
        }
    }

    private fun connect() {
        if (connecting != null) return
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token)
            .setListener(
                object : MediaController.Listener {
                    override fun onDisconnected(controller: MediaController) = disconnected()
                },
            )
            .buildAsync()
        connecting = future
        future.addListener(
            {
                if (connecting !== future) return@addListener
                val connected = runCatching { future.get() }.getOrNull()
                if (connected == null) {
                    connecting = null
                    if (waiting.isNotEmpty()) _state.value = _state.value.copy(problem = PlaybackProblem.NotConnected)
                    waiting.clear()
                    return@addListener
                }
                controller = connected
                connected.addListener(listener)
                while (waiting.isNotEmpty()) waiting.removeFirst()(connected)
                publish(connected)
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    private fun disconnected() {
        controller = null
        connecting = null
        _state.value = ControllerState()
        _position.value = PlaybackPosition()
    }

    private fun withController(action: (MediaController) -> Unit) {
        val connected = controller
        if (connected != null) {
            action(connected)
        } else {
            waiting.addLast(action)
            connect()
        }
    }

    /** Plays [episode] now. The episode it replaces leaves the queue; the ones after it stay. */
    fun play(episode: Episode, file: File?, startPositionMs: Long, speed: Float) = withController { player ->
        val item = playableItem(episode, file)
        val replaced = player.currentMediaItemIndex
        if (player.mediaItemCount == 0) {
            player.setMediaItem(item, startPositionMs)
        } else {
            player.addMediaItem(replaced + 1, item)
            player.startAt(replaced + 1, startPositionMs)
            for (index in player.mediaItemCount - 1 downTo 1) {
                if (player.getMediaItemAt(index).mediaId == episode.id) player.removeMediaItem(index)
            }
        }
        player.setPlaybackSpeed(speed)
        player.prepare()
        player.play()
    }

    /** Puts [episode] right after the current one, or at the end of the queue. */
    fun enqueue(episode: Episode, file: File?, startPositionMs: Long, speed: Float, next: Boolean) = withController { player ->
        if (player.mediaItemCount == 0) {
            // Nothing to wait behind: it becomes the current episode, ready to play.
            player.setMediaItem(playableItem(episode, file), startPositionMs)
            player.setPlaybackSpeed(speed)
            player.prepare()
            return@withController
        }
        for (index in player.mediaItemCount - 1 downTo 0) {
            if (index == player.currentMediaItemIndex) continue
            if (player.getMediaItemAt(index).mediaId == episode.id) player.removeMediaItem(index)
        }
        val item = playableItem(episode, file)
        if (next) {
            player.addMediaItem(player.currentMediaItemIndex + 1, item)
        } else {
            player.addMediaItem(item)
        }
    }

    /** Plays an episode further on in the queue now. The ones it jumps over stay up next. */
    fun playFromQueue(item: QueueItem, startPositionMs: Long) = withController { player ->
        val index = indexOf(player, item) ?: return@withController
        val next = player.currentMediaItemIndex + 1
        if (index > next) player.moveMediaItem(index, next)
        player.startAt(minOf(index, next), startPositionMs)
        player.prepare()
        player.play()
    }

    /** Makes [item] number [place] of the episodes up next, counting from 0. */
    fun moveInQueue(item: QueueItem, place: Int) = withController { player ->
        val index = indexOf(player, item) ?: return@withController
        val target = (player.currentMediaItemIndex + 1 + place).coerceAtMost(player.mediaItemCount - 1)
        if (target != index) player.moveMediaItem(index, target)
    }

    /** Stops and lets go of everything loaded. */
    fun clear() = withController { player ->
        player.pause()
        player.stop()
        player.clearMediaItems()
    }

    /** Loads [episodes] with their downloaded files, paused, when nothing else is loaded. */
    fun load(episodes: List<Pair<Episode, File?>>, startPositionMs: Long, speed: Float) = withController { player ->
        if (player.mediaItemCount > 0 || episodes.isEmpty()) return@withController
        player.setMediaItems(episodes.map { (episode, file) -> playableItem(episode, file) }, 0, startPositionMs)
        player.setPlaybackSpeed(speed)
    }

    fun removeFromQueue(item: QueueItem) = withController { player ->
        indexOf(player, item)?.let(player::removeMediaItem)
    }

    private fun indexOf(player: Player, item: QueueItem): Int? =
        (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == item.episodeId }

    /** Moves the current episode from its file to the internet, when the file is about to go. */
    fun streamInstead(episode: Episode) {
        val player = controller ?: return
        val index = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == episode.id } ?: return
        val position = player.currentPosition
        val current = index == player.currentMediaItemIndex
        player.replaceMediaItem(index, playableItem(episode, null))
        if (current) player.seekTo(index, position)
    }

    fun togglePlayback() = withController { it.playOrPause() }

    fun pause() {
        controller?.pause()
    }

    fun seekTo(positionMs: Long) {
        val player = controller ?: return
        player.seekTo(positionMs.coerceAtLeast(0L))
        publishPosition(player)
    }

    fun seekBy(deltaMs: Long) {
        val player = controller ?: return
        val length = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
        seekTo((player.currentPosition + deltaMs).coerceIn(0L, length))
    }

    fun setSpeed(speed: Float) {
        controller?.setPlaybackSpeed(speed)
    }

    fun release() {
        waiting.clear()
        controller?.removeListener(listener)
        controller = null
        connecting?.let { MediaController.releaseFuture(it) }
        connecting = null
    }

    private fun publish(player: Player) {
        val index = player.currentMediaItemIndex
        _state.value = ControllerState(
            current = player.currentMediaItem?.let { queueItem(index, it) },
            wantsToPlay = player.playWhenReady && player.playerError == null &&
                player.playbackState != Player.STATE_ENDED,
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            speed = player.playbackParameters.speed,
            problem = player.playerError?.let(::problemOf),
            upNext = (index + 1 until player.mediaItemCount).map { queueItem(it, player.getMediaItemAt(it)) },
        )
        publishPosition(player)
    }

    private fun publishPosition(player: Player) {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val position = player.currentPosition.coerceAtLeast(0L)
        _position.value = PlaybackPosition(if (duration > 0L) position.coerceAtMost(duration) else position, duration)
    }

    private fun queueItem(index: Int, item: MediaItem) = QueueItem(
        index = index,
        episodeId = item.mediaId,
        title = item.mediaMetadata.title?.toString().orEmpty(),
        show = item.mediaMetadata.artist?.toString().orEmpty(),
        artworkUrl = item.mediaMetadata.artworkUri?.toString().orEmpty(),
    )

    private fun problemOf(error: PlaybackException): PlaybackProblem = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        -> PlaybackProblem.Offline
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        -> PlaybackProblem.Refused
        else -> PlaybackProblem.Unplayable
    }
}

/** Starts the episode at [index] and lets go of everything before it. */
private fun Player.startAt(index: Int, positionMs: Long) {
    seekTo(index, positionMs)
    removeMediaItems(0, index)
}

/** What the play button does, whether playback is running, paused, finished, broken or not loaded yet. */
internal fun Player.playOrPause() {
    when {
        playerError != null -> {
            prepare()
            play()
        }
        playbackState == Player.STATE_ENDED -> {
            seekTo(0L)
            play()
        }
        playWhenReady && playbackState != Player.STATE_IDLE -> pause()
        else -> {
            if (playbackState == Player.STATE_IDLE) prepare()
            play()
        }
    }
}

/** [episode] as the player wants it, from its downloaded [file] when there is one. */
internal fun playableItem(episode: Episode, file: File?): MediaItem =
    MediaItem.Builder()
        .setMediaId(episode.id)
        .setUri(if (file != null) Uri.fromFile(file) else episode.audioUrl.toUri())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(episode.title)
                .setArtist(episode.podcastTitle)
                .setArtworkUri(episode.displayArtworkUrl.takeIf { it.isNotBlank() }?.toUri())
                .build(),
        )
        .build()
