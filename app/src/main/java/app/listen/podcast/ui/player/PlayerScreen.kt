package app.listen.podcast.ui.player

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.data.Episode
import app.listen.podcast.data.findEpisode
import app.listen.podcast.data.formatClock
import app.listen.podcast.data.formatSpeed
import app.listen.podcast.playback.ControllerState
import app.listen.podcast.playback.PlaybackProblem
import app.listen.podcast.playback.QueueItem
import app.listen.podcast.playback.SleepChoice
import app.listen.podcast.playback.SleepTimer
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.components.EpisodeMenu
import app.listen.podcast.ui.components.ErrorBanner
import app.listen.podcast.ui.components.LocalMiniArtwork
import app.listen.podcast.ui.components.MediaRow
import app.listen.podcast.ui.components.PodcastArtwork
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The full player, on one screen: artwork (or the episode's notes), title, seek bar, and speed,
 * skip, play and sleep timer controls, with the queue and everything else in the top bar. On wide
 * screens the artwork sits beside the controls.
 *
 * Pulling the screen down shrinks it onto the mini player's artwork; letting go early springs it
 * back. The down arrow and Back do the same.
 */
@Composable
fun PlayerScreen(
    viewModel: PodcastViewModel,
    onBack: () -> Unit,
    onOpenShow: (String) -> Unit,
    reopenTicket: Int = 0,
    closeTicket: Int = 0,
) {
    val player by viewModel.player.collectAsStateWithLifecycle()
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val current = player.current
    val episode = remember(current?.episodeId, stored.recent, stored.episodesByPodcast) {
        current?.let { stored.findEpisode(it.episodeId) }
    }
    // With nothing left to play there's nothing to show. The wait covers connecting at launch.
    LaunchedEffect(current == null) {
        if (current == null) {
            delay(1_500)
            onBack()
        }
    }

    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(0f) }
    val target = LocalMiniArtwork.current?.rect
    val windowHeight = LocalWindowInfo.current.containerSize.height.toFloat()
    val distance = (target?.top ?: windowHeight).coerceAtLeast(1f)
    val pullState = rememberDraggableState { movement ->
        scope.launch { pull.snapTo((pull.value + movement).coerceIn(0f, distance)) }
    }
    var shrinking by remember { mutableStateOf<Job?>(null) }
    val springBack = spring<Float>(Spring.DampingRatioLowBouncy, Spring.StiffnessMedium)
    val shrink: () -> Unit = {
        if (shrinking?.isActive != true) {
            shrinking = scope.launch {
                pull.animateTo(distance, spring(stiffness = Spring.StiffnessMediumLow))
                onBack()
            }
        }
    }
    LaunchedEffect(reopenTicket) {
        if (reopenTicket > 0) {
            shrinking?.cancel()
            shrinking = null
            pull.animateTo(0f, springBack)
        }
    }
    LaunchedEffect(closeTicket) { if (closeTicket > 0) shrink() }

    var showNotes by rememberSaveable { mutableStateOf(false) }
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var showSleep by rememberSaveable { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val amount = (pull.value / distance).coerceIn(0f, 1f)
                if (target == null) {
                    translationY = pull.value
                } else {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = 1f - (1f - target.width / size.width) * amount
                    scaleY = 1f - (1f - target.height / size.height) * amount
                    translationX = target.left * amount
                    translationY = target.top * amount
                    alpha = 1f - 0.55f * amount
                }
                shape = RoundedCornerShape((amount * 400f).coerceAtMost(32f).dp)
                clip = amount > 0f
            }
            .draggable(
                state = pullState,
                orientation = Orientation.Vertical,
                onDragStopped = { speed ->
                    if (pull.value >= distance / 4f || speed > 2000f) {
                        shrink()
                    } else {
                        scope.launch { pull.animateTo(0f, springBack) }
                    }
                },
            ),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = shrink) {
                    Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.minimize_player))
                }
                Text(
                    stringResource(R.string.now_playing),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                IconToggleButton(checked = showNotes, onCheckedChange = { showNotes = it }) {
                    Icon(
                        Icons.Outlined.Info,
                        stringResource(R.string.episode_notes),
                        tint = if (showNotes) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                IconButton(onClick = { showQueue = true }) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.queue))
                }
                if (episode != null) PlayerMenu(viewModel, episode, onOpenShow)
            }
            if (current == null) return@Column

            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (maxWidth > maxHeight) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        ArtworkOrNotes(current, episode, showNotes, Modifier.weight(1f).fillMaxHeight())
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            Details(viewModel, player, current, episode, onOpenShow) { showSleep = true }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        ArtworkOrNotes(current, episode, showNotes, Modifier.weight(1f).fillMaxWidth())
                        Details(viewModel, player, current, episode, onOpenShow) { showSleep = true }
                    }
                }
            }
        }
    }

    if (showQueue) {
        ModalBottomSheet(onDismissRequest = { showQueue = false }) { QueueList(viewModel, player.upNext) }
    }
    if (showSleep) SleepTimerDialog(onDismiss = { showSleep = false })
}

/** The episode menu, as on episode rows, for the episode that's playing. */
@Composable
private fun PlayerMenu(viewModel: PodcastViewModel, episode: Episode, onOpenShow: (String) -> Unit) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    EpisodeMenu(
        viewModel,
        episode,
        played = episode.id in stored.playedIds,
        download = downloads[episode.id],
        onOpenShow = { onOpenShow(episode.podcastId) },
        isCurrent = true,
    )
}

@Composable
private fun ArtworkOrNotes(current: QueueItem, episode: Episode?, showNotes: Boolean, modifier: Modifier) {
    AnimatedContent(
        targetState = showNotes,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        modifier = modifier,
        label = "artworkOrNotes",
    ) { notes ->
        if (notes) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                Text(
                    episode?.description.orEmpty().ifBlank { stringResource(R.string.no_notes) },
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                PodcastArtwork(
                    current.artworkUrl,
                    Modifier.size(minOf(maxWidth, maxHeight)),
                    corner = 28.dp,
                    iconSize = 72.dp,
                )
            }
        }
    }
}

/** Title, show, seek bar and controls. */
@Composable
private fun Details(
    viewModel: PodcastViewModel,
    player: ControllerState,
    current: QueueItem,
    episode: Episode?,
    onOpenShow: (String) -> Unit,
    onSleepTimer: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(
            current.title,
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            current.show,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = if (episode == null) Modifier else Modifier.clickable { onOpenShow(episode.podcastId) },
        )
        player.problem?.let { problem ->
            Spacer(Modifier.height(8.dp))
            ErrorBanner(stringResource(problemText(problem)), onRetry = viewModel::togglePlayback)
        }
        Spacer(Modifier.height(16.dp))
        SeekBar(viewModel, episode?.durationMs ?: 0L)
        Spacer(Modifier.height(8.dp))
        Controls(viewModel, player, onSleepTimer)
        Spacer(Modifier.height(24.dp))
    }
}

@StringRes
private fun problemText(problem: PlaybackProblem): Int = when (problem) {
    PlaybackProblem.Offline -> R.string.problem_offline
    PlaybackProblem.Refused -> R.string.problem_refused
    PlaybackProblem.Unplayable -> R.string.problem_unplayable
    PlaybackProblem.NotConnected -> R.string.problem_not_connected
}

/** The seek bar and its times. Dragging previews the time; letting go jumps there. */
@Composable
private fun SeekBar(viewModel: PodcastViewModel, feedDurationMs: Long) {
    val position by viewModel.position.collectAsStateWithLifecycle()
    var dragged by remember { mutableStateOf<Float?>(null) }
    val known = position.durationMs > 0L
    val duration = if (known) position.durationMs else feedDurationMs
    val live = if (duration > 0L) (position.positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Slider(
        value = dragged ?: live,
        onValueChange = { dragged = it },
        onValueChangeFinished = {
            dragged?.let { viewModel.seekTo((it * duration).toLong()) }
            dragged = null
        },
        enabled = known,
    )
    Row(Modifier.fillMaxWidth()) {
        Text(
            formatClock(dragged?.let { (it * duration).toLong() } ?: position.positionMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            if (duration > 0L) formatClock(duration) else "",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Speed, skip back, play or pause, skip forward and the sleep timer. */
@Composable
private fun Controls(viewModel: PodcastViewModel, player: ControllerState, onSleepTimer: () -> Unit) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val sleep by SleepTimer.choice.collectAsStateWithLifecycle()
    val back = stored.settings.skipBackSeconds
    val forward = stored.settings.skipForwardSeconds
    val speed = formatSpeed(player.speed)
    val speedLabel = stringResource(R.string.playback_speed, speed)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).clickable(onClick = viewModel::cyclePlaybackSpeed)
                .semantics { contentDescription = speedLabel },
            contentAlignment = Alignment.Center,
        ) {
            Text(speed, style = MaterialTheme.typography.labelLarge)
        }
        SkipButton(
            Icons.Rounded.FastRewind,
            pluralStringResource(R.plurals.skip_back_cd, back, back),
            back,
            viewModel::skipBack,
        )
        FilledIconButton(
            onClick = viewModel::togglePlayback,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.size(80.dp),
        ) {
            // Still a working pause button while loading; the ring shows that it's waiting.
            if (player.isBuffering && player.wantsToPlay) {
                CircularProgressIndicator(
                    Modifier.size(60.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 3.dp,
                )
            }
            Icon(
                if (player.wantsToPlay) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                stringResource(if (player.wantsToPlay) R.string.pause else R.string.play),
                Modifier.size(40.dp),
            )
        }
        SkipButton(
            Icons.Rounded.FastForward,
            pluralStringResource(R.plurals.skip_forward_cd, forward, forward),
            forward,
            viewModel::skipForward,
        )
        IconButton(onClick = onSleepTimer, modifier = Modifier.size(56.dp)) {
            Icon(
                Icons.Rounded.Bedtime,
                stringResource(R.string.sleep_timer),
                tint = if (sleep != null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun SkipButton(icon: ImageVector, description: String, seconds: Int, onClick: () -> Unit) {
    Column(
        Modifier.size(56.dp).clip(CircleShape).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, description, Modifier.size(30.dp))
        Text(
            "$seconds",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The episodes up next. Tapping one plays it now; the cross takes it out. */
@Composable
private fun QueueList(viewModel: PodcastViewModel, upNext: List<QueueItem>) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text(
            stringResource(R.string.up_next),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        if (upNext.isEmpty()) {
            Text(
                stringResource(R.string.queue_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
        LazyColumn {
            items(upNext, key = { it.episodeId }) { item ->
                MediaRow(
                    title = item.title,
                    subtitle = item.show,
                    onClick = { viewModel.playFromQueue(item) },
                    artwork = { PodcastArtwork(item.artworkUrl, Modifier.size(56.dp)) },
                    trailing = {
                        IconButton(onClick = { viewModel.removeFromQueue(item) }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.remove_from_queue))
                        }
                    },
                )
            }
        }
    }
}

private val SLEEP_MINUTES = listOf(5, 15, 30, 45, 60)

/** Chooses when playback should pause, or turns a running timer off. */
@Composable
private fun SleepTimerDialog(onDismiss: () -> Unit) {
    val choice by SleepTimer.choice.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sleep_timer)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (val running = choice) {
                    is SleepChoice.At -> {
                        val left = ((running.time - System.currentTimeMillis()) / 60_000L + 1L).toInt().coerceAtLeast(1)
                        Text(pluralStringResource(R.plurals.sleep_running, left, left))
                    }
                    SleepChoice.EndOfEpisode -> Text(stringResource(R.string.sleep_end_running))
                    null -> Unit
                }
                SLEEP_MINUTES.forEach { minutes ->
                    SleepOption(pluralStringResource(R.plurals.minutes_count, minutes, minutes)) {
                        SleepTimer.pauseIn(minutes)
                        onDismiss()
                    }
                }
                SleepOption(stringResource(R.string.sleep_end_of_episode)) {
                    SleepTimer.pauseAtEndOfEpisode()
                    onDismiss()
                }
            }
        },
        confirmButton = {
            if (choice != null) {
                TextButton(
                    onClick = {
                        SleepTimer.cancel()
                        onDismiss()
                    },
                ) { Text(stringResource(R.string.turn_off)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun SleepOption(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
    )
}
