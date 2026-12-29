package app.listen.podcast.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.playback.QueueItem
import app.listen.podcast.ui.PodcastViewModel
import kotlinx.coroutines.flow.first

/**
 * Where the mini player's artwork is in the window, so the full player can shrink onto it. While
 * one screen replaces another there are briefly two mini players, so each reports its own place
 * and the newest one counts.
 */
@Stable
class MiniArtworkAnchor {
    private val places = mutableStateListOf<Pair<Any, Rect>>()

    /** Bounds of the newest mini player's artwork, or null when there's none. */
    val rect: Rect? get() = places.lastOrNull()?.second

    fun place(owner: Any, bounds: Rect) {
        val index = places.indexOfFirst { it.first === owner }
        if (index >= 0) places[index] = owner to bounds else places.add(owner to bounds)
    }

    fun remove(owner: Any) {
        places.removeAll { it.first === owner }
    }
}

/** Gives the full player access to the mini player's artwork position. */
val LocalMiniArtwork = staticCompositionLocalOf<MiniArtworkAnchor?> { null }

/** What dragging the mini player up does, step by step; the app frame moves the page (ScreenPull). */
interface MiniPlayerPull {
    /** A drag up began: Now playing opens in the mini player's place. */
    fun start()

    /** The finger moved [amount] pixels (negative upwards). */
    fun drag(amount: Float)

    /** The finger let go at [velocity] pixels a second, having to be [far] pixels up to open the page. */
    fun release(far: Float, velocity: Float)

    /** The drag was cut off with the mini player going away: the page opens. */
    fun interrupted()
}

/**
 * Dragging up from here pulls Now playing open. The finger's movements keep
 * coming here after the page opens over the mini player, since this is where it went down.
 */
@Composable
private fun Modifier.pullUp(pull: MiniPlayerPull): Modifier {
    val currentPull by rememberUpdatedState(pull)
    return pointerInput(Unit) {
        val far = 96.dp.toPx()
        val tracker = VelocityTracker()
        var pulling = false
        val letGo = { velocity: Float ->
            if (pulling) {
                pulling = false
                currentPull.release(far, velocity)
            }
        }
        try {
            detectVerticalDragGestures(
                onDragStart = { tracker.resetTracking() },
                onDragEnd = { letGo(tracker.calculateVelocity().y) },
                onDragCancel = { letGo(0f) },
                onVerticalDrag = { change, amount ->
                    change.consume()
                    tracker.addPointerInputChange(change)
                    // Downwards does nothing until the page has been pulled up some.
                    if (!pulling && amount < 0) {
                        pulling = true
                        currentPull.start()
                    }
                    if (pulling) currentPull.drag(amount)
                },
            )
        } finally {
            if (pulling) currentPull.interrupted()
        }
    }
}

/**
 * The bar at the bottom of every screen while an episode is loaded: artwork, titles, skip back,
 * play or pause, close, and a thin progress line. Tapping it opens Now playing, and so does dragging it
 * up, the player following the finger ([pull]).
 */
@Composable
fun MiniPlayer(viewModel: PodcastViewModel, onOpen: () -> Unit, pull: MiniPlayerPull) {
    val player by viewModel.player.collectAsStateWithLifecycle()
    val current = player.current
    var last by remember { mutableStateOf(current) }
    if (current != null) last = current
    AnimatedVisibility(
        visible = current != null,
        enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow), expandFrom = Alignment.Top) +
            fadeIn(tween(160)),
        exit = shrinkVertically(spring(stiffness = Spring.StiffnessMedium)) + fadeOut(tween(120)),
    ) {
        last?.let { item ->
            MiniPlayerBar(
                item = item,
                playing = player.wantsToPlay,
                buffering = player.isBuffering && player.wantsToPlay,
                onOpen = onOpen,
                pull = pull,
                onSkipBack = viewModel::skipBack,
                onToggle = viewModel::togglePlayback,
                onClose = viewModel::closePlayer,
                progress = { MiniProgress(viewModel, item.episodeId) },
            )
        }
    }
}

@Composable
private fun MiniPlayerBar(
    item: QueueItem,
    playing: Boolean,
    buffering: Boolean,
    onOpen: () -> Unit,
    pull: MiniPlayerPull,
    onSkipBack: () -> Unit,
    onToggle: () -> Unit,
    onClose: () -> Unit,
    progress: @Composable () -> Unit,
) {
    Surface(
        onClick = onOpen,
        color = MaterialTheme.colorScheme.surfaceBright,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.pullUp(pull).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, bottom = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val anchor = LocalMiniArtwork.current
                val owner = remember { Any() }
                DisposableEffect(anchor) { onDispose { anchor?.remove(owner) } }
                PodcastArtwork(
                    item.artworkUrl,
                    Modifier.size(44.dp).onGloballyPositioned { anchor?.place(owner, it.boundsInRoot()) },
                    corner = 10.dp,
                    iconSize = 20.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item.show,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (buffering) LoadingIndicator(Modifier.size(28.dp))
                IconButton(onClick = onSkipBack) {
                    Icon(Icons.Rounded.FastRewind, stringResource(R.string.skip_back))
                }
                IconButton(onClick = onToggle) {
                    Icon(
                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        stringResource(if (playing) R.string.pause else R.string.play),
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.close_player))
                }
            }
            progress()
        }
    }
}

/** The progress line on its own, so only it is redrawn as the position moves. */
@Composable
private fun MiniProgress(viewModel: PodcastViewModel, episodeId: String) {
    val position by viewModel.position.collectAsStateWithLifecycle()
    // Until the audio has been opened, the feed says how long it is.
    val listed = remember(episodeId) { viewModel.findEpisode(episodeId)?.durationMs ?: 0L }
    val duration = if (position.durationMs > 0L) position.durationMs else listed
    val done = if (duration > 0L) {
        (position.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    } else {
        0f
    }
    ProgressLine(done, Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp))
}
