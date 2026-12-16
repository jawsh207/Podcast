package app.listen.podcast.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.listen.podcast.MainActivity
import app.listen.podcast.data.HTTP_USER_AGENT
import app.listen.podcast.data.PodcastRepository
import app.listen.podcast.data.queueToRestore
import app.listen.podcast.data.startPositionOf
import app.listen.podcast.data.withProgress
import app.listen.podcast.data.withRecent
import app.listen.podcast.widget.PlayerWidget
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Plays episodes, on screen or in the background, and gives Android a media session for the
 * notification, lock screen and headphone controls.
 *
 * It also saves how far each episode has been played. That belongs here rather than in the
 * screens because playback carries on after the app has been swiped away.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var repository: PodcastRepository

    override fun onCreate() {
        super.onCreate()
        repository = PodcastRepository.get(this)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        // Many feeds list http links that lead to https ones, which the player refuses by default.
        val network = DefaultHttpDataSource.Factory()
            .setUserAgent(HTTP_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, network)))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(ProgressKeeper(player))
        mediaSession = MediaSession.Builder(this, SkippingPlayer(player))
            .setCallback(Resumption())
            .setSessionActivity(openAppIntent())
            .setMediaButtonPreferences(
                listOf(
                    CommandButton.Builder(CommandButton.ICON_SKIP_BACK)
                        .setPlayerCommand(Player.COMMAND_SEEK_BACK)
                        .setDisplayName("Skip back")
                        .build(),
                    CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD)
                        .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                        .setDisplayName("Skip forward")
                        .build(),
                ),
            )
            .build()
        if (repository.ready.value) {
            restoreQueue(player)
        } else {
            scope.launch { if (repository.load()) restoreQueue(player) }
        }
        scope.launch { saveWhilePlaying(player) }
        scope.launch { runSleepTimer(player) }
    }

    /** Loads the queue as it was left, ready to play but without using the network yet. */
    private fun restoreQueue(player: Player) {
        if (player.mediaItemCount > 0) return
        val (items, startMs) = savedQueue() ?: return
        player.setMediaItems(items, 0, startMs)
        player.setPlaybackSpeed(repository.state.value.settings.speed)
    }

    /** The saved queue and where its first episode was left, or null when nothing was. */
    private fun savedQueue(): Pair<List<MediaItem>, Long>? {
        val saved = repository.state.value
        val queue = saved.queueToRestore().ifEmpty { return null }
        return queue.map { playableItem(it, repository.downloads.fileFor(it.id)) } to saved.startPositionOf(queue.first())
    }

    /** Remembers the current episode and the ones after it. */
    private fun saveQueue(player: Player) {
        val ids = (player.currentMediaItemIndex until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        repository.edit { state -> state.copy(queue = ids.mapNotNull { repository.findEpisode(it, state) }) }
    }

    /** Puts the current episode in History, once it's really being played. */
    private fun noteRecent(player: Player) {
        val id = player.currentMediaItem?.mediaId ?: return
        repository.edit { state -> repository.findEpisode(id, state)?.let(state::withRecent) ?: state }
    }

    private fun updateWidget(player: Player) {
        val item = player.currentMediaItem?.mediaMetadata
        PlayerWidget.show(
            this,
            item?.let {
                PlayerWidget.Content(
                    title = it.title?.toString().orEmpty(),
                    show = it.artist?.toString().orEmpty(),
                    artworkUrl = it.artworkUri?.toString().orEmpty(),
                    playing = player.playWhenReady && player.playerError == null &&
                        player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE,
                )
            },
        )
    }

    private suspend fun saveWhilePlaying(player: Player) {
        while (true) {
            delay(SAVE_EVERY_MS)
            if (player.isPlaying) savePosition(player)
        }
    }

    private suspend fun runSleepTimer(player: ExoPlayer) {
        SleepTimer.choice.collectLatest { choice ->
            player.pauseAtEndOfMediaItems = choice == SleepChoice.EndOfEpisode
            if (choice is SleepChoice.At) {
                // Waiting stands still while the phone sleeps, so the clock is checked every so often.
                while (true) {
                    val left = choice.time - System.currentTimeMillis()
                    if (left <= 0L) break
                    delay(left.coerceAtMost(TIMER_CHECK_MS))
                }
                player.pause()
                SleepTimer.cancel()
            }
        }
    }

    /** Saves the current position. Playing an episode again takes its played mark away. */
    private fun savePosition(player: Player) {
        val id = player.currentMediaItem?.mediaId ?: return
        if (player.playbackState == Player.STATE_ENDED) return
        // An idle player has no position of its own, except after an error.
        if (player.playbackState == Player.STATE_IDLE && player.playerError == null) return
        save(id, player.currentPosition, played = if (player.isPlaying) false else null)
    }

    private fun save(episodeId: String, positionMs: Long, played: Boolean?) {
        val now = System.currentTimeMillis()
        repository.edit { it.withProgress(episodeId, positionMs, now, played) }
    }

    /** Records progress as episodes start, pause, skip, change and end. */
    private inner class ProgressKeeper(private val player: ExoPlayer) : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) noteRecent(player)
            savePosition(player)
        }

        override fun onEvents(player: Player, events: Player.Events) = updateWidget(player)

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) saveQueue(player)
        }

        override fun onTracksChanged(tracks: Tracks) {
            player.currentMediaItem?.let { AudioChapters.read(it.mediaId, tracks) }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            val old = oldPosition.mediaItem?.mediaId
            val new = newPosition.mediaItem?.mediaId
            when {
                old != null && old != new && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION ->
                    save(old, oldPosition.positionMs, played = true)
                old != null && old != new -> save(old, oldPosition.positionMs, played = null)
                new != null && reason == Player.DISCONTINUITY_REASON_SEEK -> save(new, newPosition.positionMs, played = null)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId ?: return
            saveQueue(player)
            if (player.isPlaying) noteRecent(player)
            val state = repository.state.value
            val episode = repository.findEpisode(id) ?: return
            // The next episode in the queue carries on from where it was left.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                val start = state.startPositionOf(episode)
                if (start > 0L) player.seekTo(start)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_ENDED) return
            player.currentMediaItem?.mediaId?.let { save(it, player.currentPosition, played = true) }
            if (SleepTimer.choice.value == SleepChoice.EndOfEpisode) SleepTimer.cancel()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // A timer that ran out while playback was paused has nothing left to stop.
            val timer = SleepTimer.choice.value
            if (playWhenReady && timer is SleepChoice.At && timer.time <= System.currentTimeMillis()) SleepTimer.cancel()
            if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) return
            // The sleep timer stopped playback at the end of an episode with more in the queue.
            player.currentMediaItem?.mediaId?.let { save(it, player.currentPosition, played = true) }
            SleepTimer.cancel()
        }
    }

    /** Carries on with the saved queue when a headset's play button is pressed with nothing loaded. */
    private inner class Resumption : MediaSession.Callback {
        @Deprecated("The newer version of this calls it, and needs nothing more.")
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val answer = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            scope.launch {
                repository.load()
                val saved = savedQueue()
                if (saved == null) {
                    answer.setException(UnsupportedOperationException("There is nothing to resume."))
                } else {
                    answer.set(MediaSession.MediaItemsWithStartPosition(saved.first, 0, saved.second))
                }
            }
            return answer
        }
    }

    /**
     * Skips by the lengths chosen in Settings. A headset's next and previous buttons skip too:
     * jumping to another episode, or back to the start, is rarely what's wanted mid-episode.
     */
    private inner class SkippingPlayer(player: Player) : ForwardingPlayer(player) {
        private val settings get() = repository.state.value.settings

        override fun getSeekBackIncrement(): Long = settings.skipBackSeconds * 1_000L
        override fun getSeekForwardIncrement(): Long = settings.skipForwardSeconds * 1_000L
        override fun seekBack() = skip(-seekBackIncrement)
        override fun seekForward() = skip(seekForwardIncrement)
        override fun seekToPrevious() = seekBack()
        override fun seekToNext() = seekForward()

        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .build()

        override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

        private fun skip(byMs: Long) {
            val length = duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
            seekTo((currentPosition + byMs).coerceIn(0L, length))
        }
    }

    /** Opens the app and asks it to show Now playing when the notification is tapped. */
    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_PLAYER
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    /** Swiping the app away stops the service, unless something is playing. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        SleepTimer.cancel()
        mediaSession?.run {
            savePosition(player)
            player.pause()
            updateWidget(player)
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private companion object {
        const val SAVE_EVERY_MS = 5_000L
        const val TIMER_CHECK_MS = 20_000L
    }
}
