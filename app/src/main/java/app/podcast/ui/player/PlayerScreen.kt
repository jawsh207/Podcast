package app.podcast.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcast.R
import app.podcast.data.DownloadState
import app.podcast.data.displayArtworkUrl
import app.podcast.data.formatClock
import app.podcast.data.formatSpeed
import app.podcast.ui.PodcastViewModel
import app.podcast.ui.components.ErrorBanner
import app.podcast.ui.components.LocalMiniArtwork
import app.podcast.ui.components.PodcastArtwork
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Full-screen episode player: large rounded artwork, title and show, seek bar, skip and play
 * controls, then speed, download and played actions, with the episode notes below. Pulling down
 * on the top bar or the artwork animates the whole screen onto the mini player's artwork rect;
 * releasing early springs it back, and the down button performs the same shrink.
 */
@Composable
fun PlayerScreen(
    viewModel: PodcastViewModel,
    onBack: () -> Unit,
    reopenTicket: Int = 0,
    closeTicket: Int = 0,
) {
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val downloadUi by viewModel.downloadUi.collectAsStateWithLifecycle()
    val episode = playback.episode

    // The pull distance runs from 0 to the top of the mini artwork. When there is no mini player
    // to land on, the same distance simply moves the screen off the bottom of the window.
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(0f) }
    val artworkRect = LocalMiniArtwork.current?.rect
    val windowHeight = LocalWindowInfo.current.containerSize.height.toFloat()
    val shrinkDistance = (artworkRect?.top ?: windowHeight).coerceAtLeast(1f)
    val pullState = rememberDraggableState { movement ->
        scope.launch {
            pull.snapTo((pull.value + movement).coerceIn(0f, shrinkDistance))
        }
    }
    val settleBack = spring<Float>(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessMedium,
    )
    var shrinkJob by remember { mutableStateOf<Job?>(null) }
    val shrinkNow: () -> Unit = {
        if (shrinkJob?.isActive != true) {
            shrinkJob = scope.launch {
                pull.animateTo(shrinkDistance, spring(stiffness = Spring.StiffnessMediumLow))
                ensureActive()
                onBack()
            }
        }
    }
    val finishPull: suspend (Float) -> Unit = { speed ->
        shrinkJob?.cancel()
        val shouldClose = pull.value >= shrinkDistance / 4f || speed > 2000f
        if (shouldClose) {
            shrinkNow()
        } else {
            shrinkJob = scope.launch { pull.animateTo(0f, settleBack) }
        }
    }
    // A tap on the mini player or the playback notification while the player is shrinking
    // cancels the close and springs the screen back to its full size.
    LaunchedEffect(reopenTicket) {
        if (reopenTicket > 0) {
            shrinkJob?.cancel()
            shrinkJob = null
            pull.animateTo(0f, settleBack)
        }
    }
    // System Back asks the player to shrink onto the mini player before it closes.
    LaunchedEffect(closeTicket) {
        if (closeTicket > 0) shrinkNow()
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val amount = (pull.value / shrinkDistance).coerceIn(0f, 1f)
                val target = artworkRect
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
            },
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth()
                    .draggable(
                        state = pullState,
                        orientation = Orientation.Vertical,
                        onDragStopped = { speed -> finishPull(speed) },
                    )
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = shrinkNow) {
                    Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.minimize_player))
                }
                Text(
                    stringResource(R.string.now_playing),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.size(48.dp))
            }

            if (episode == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.nothing_playing_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@Column
            }

            val duration = playback.durationMs.takeIf { it > 0L } ?: episode.durationMs
            var dragFraction by remember(episode.id) { mutableStateOf<Float?>(null) }
            val liveFraction = if (duration > 0L) {
                (playback.positionMs.toFloat() / duration).coerceIn(0f, 1f)
            } else {
                0f
            }
            val draggingFraction = dragFraction
            val shownFraction = draggingFraction ?: liveFraction
            val shownPosition = if (draggingFraction != null && duration > 0L) {
                (draggingFraction * duration).toLong()
            } else {
                playback.positionMs
            }
            val skipBack = stored.settings.skipBackSeconds
            val skipForward = stored.settings.skipForwardSeconds
            val played = episode.id in stored.playedIds
            val download = downloadUi[episode.id]

            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
            ) {
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier.fillMaxWidth().draggable(
                        state = pullState,
                        orientation = Orientation.Vertical,
                        onDragStopped = { speed -> finishPull(speed) },
                    ),
                ) {
                    PodcastArtwork(
                        episode.displayArtworkUrl,
                        Modifier.fillMaxWidth().aspectRatio(1f),
                        corner = 28.dp,
                        iconSize = 72.dp,
                    )
                }
                Spacer(Modifier.height(24.dp))
                Text(
                    episode.title,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    episode.podcastTitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(20.dp))

                Slider(
                    value = shownFraction,
                    onValueChange = { dragFraction = it.coerceIn(0f, 1f) },
                    onValueChangeFinished = {
                        val fraction = dragFraction ?: liveFraction
                        dragFraction = null
                        if (duration > 0L) viewModel.seekTo((fraction * duration).toLong())
                    },
                    enabled = duration > 0L,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        formatClock(shownPosition),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (duration > 0L) formatClock(duration) else "--:--",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FilledTonalIconButton(
                            onClick = { viewModel.seekBy(-skipBack * 1000L) },
                            modifier = Modifier.size(56.dp),
                        ) {
                            Icon(
                                Icons.Rounded.FastRewind,
                                pluralStringResource(R.plurals.skip_back_cd, skipBack, skipBack),
                                Modifier.size(28.dp),
                            )
                        }
                        Text(
                            "${skipBack}s",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(24.dp))
                    FilledIconButton(
                        onClick = viewModel::togglePlayPause,
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.size(80.dp),
                    ) {
                        if (playback.isBuffering) {
                            CircularProgressIndicator(
                                Modifier.size(30.dp),
                                strokeWidth = 3.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                stringResource(if (playback.isPlaying) R.string.pause else R.string.play),
                                Modifier.size(40.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(24.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FilledTonalIconButton(
                            onClick = { viewModel.seekBy(skipForward * 1000L) },
                            modifier = Modifier.size(56.dp),
                        ) {
                            Icon(
                                Icons.Rounded.FastForward,
                                pluralStringResource(R.plurals.skip_forward_cd, skipForward, skipForward),
                                Modifier.size(28.dp),
                            )
                        }
                        Text(
                            "${skipForward}s",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.Top,
                ) {
                    val speed = formatSpeed(playback.speed)
                    PlayerAction(
                        icon = Icons.Rounded.Speed,
                        label = speed,
                        description = stringResource(R.string.playback_speed, speed),
                        onClick = viewModel::cyclePlaybackSpeed,
                    )
                    when (download?.state) {
                        null -> PlayerAction(
                            icon = Icons.Rounded.Download,
                            label = stringResource(R.string.download),
                            description = stringResource(R.string.download_episode),
                            onClick = { viewModel.handleDownloadAction(episode) },
                        )

                        DownloadState.Queued -> PlayerAction(
                            icon = Icons.Rounded.HourglassTop,
                            label = "Waiting",
                            description = stringResource(R.string.cancel_download),
                            onClick = { viewModel.handleDownloadAction(episode) },
                        )

                        DownloadState.Downloading -> PlayerAction(
                            icon = Icons.Rounded.Close,
                            label = "${((download.fraction ?: 0f) * 100f).roundToInt()}%",
                            description = stringResource(R.string.cancel_download),
                            onClick = { viewModel.handleDownloadAction(episode) },
                        )

                        DownloadState.Completed -> PlayerAction(
                            icon = Icons.Rounded.DownloadDone,
                            label = stringResource(R.string.downloaded),
                            description = stringResource(R.string.downloaded),
                            enabled = false,
                            selected = true,
                            onClick = {},
                        )

                        DownloadState.Failed -> PlayerAction(
                            icon = Icons.Rounded.Refresh,
                            label = "Retry",
                            description = stringResource(R.string.retry_download),
                            onClick = { viewModel.handleDownloadAction(episode) },
                        )
                    }
                    PlayerAction(
                        icon = if (played) Icons.Rounded.CheckCircle else Icons.Outlined.CheckCircle,
                        label = if (played) {
                            stringResource(R.string.played)
                        } else {
                            stringResource(R.string.mark_played)
                        },
                        description = stringResource(
                            if (played) R.string.mark_unplayed else R.string.mark_played,
                        ),
                        selected = played,
                        onClick = { viewModel.togglePlayed(episode) },
                    )
                }

                val playbackError = playback.error
                if (playbackError != null) {
                    Spacer(Modifier.height(16.dp))
                    ErrorBanner(
                        message = playbackError,
                        onRetry = viewModel::retryPlayback,
                    )
                }

                if (episode.description.isNotBlank()) {
                    Spacer(Modifier.height(24.dp))
                    Text(
                        stringResource(R.string.about_this_episode),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        episode.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(48.dp))
            }
        }
    }
}

@Composable
private fun PlayerAction(
    icon: ImageVector,
    label: String,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    selected: Boolean = false,
) {
    Column(Modifier.width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(52.dp),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                contentColor = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
            ),
        ) {
            Icon(icon, description, Modifier.size(24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
