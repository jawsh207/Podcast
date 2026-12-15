package app.podcast.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.podcast.R
import app.podcast.data.Episode
import app.podcast.data.displayArtworkUrl
import app.podcast.ui.PlaybackUiState

/**
 * Window position of the small artwork in the mini player. The bar fills this in while it is
 * visible; the full player uses it as the destination rectangle for its shrink animation.
 */
@Stable
class MiniArtworkAnchor {
    /** Bounds of the visible mini player artwork, or null when the bar is hidden. */
    var rect: Rect? by mutableStateOf(null)
}

/** Gives the full player access to the mini player's artwork position. */
val LocalMiniArtwork = staticCompositionLocalOf<MiniArtworkAnchor?> { null }

/**
 * Compact playback bar shown while an episode is loaded. It carries the artwork, episode and
 * show names, a play/pause button and a thin progress line. The bar expands and fades in when
 * an episode starts, and collapses and fades away when playback is cleared.
 */
@Composable
fun MiniPlayer(
    playback: PlaybackUiState,
    onClick: () -> Unit,
    onPlayPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = playback.episode
    var last by remember { mutableStateOf<PlaybackUiState?>(null) }
    if (active != null) last = playback

    val expand = spring<IntSize>(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
    val collapse = spring<IntSize>(stiffness = Spring.StiffnessMedium)
    AnimatedVisibility(
        visible = active != null,
        enter = expandVertically(expand, expandFrom = Alignment.Top) + fadeIn(tween(160)),
        exit = shrinkVertically(collapse) + fadeOut(tween(120)),
        modifier = modifier,
    ) {
        val shown = last ?: return@AnimatedVisibility
        val episode = shown.episode ?: return@AnimatedVisibility
        MiniPlayerBar(episode, shown, onClick, onPlayPause)
    }
}

@Composable
private fun MiniPlayerBar(
    episode: Episode,
    playback: PlaybackUiState,
    onClick: () -> Unit,
    onPlayPause: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceBright,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, bottom = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val anchor = LocalMiniArtwork.current
                DisposableEffect(anchor) {
                    onDispose { anchor?.rect = null }
                }
                PodcastArtwork(
                    episode.displayArtworkUrl,
                    Modifier.size(44.dp).onGloballyPositioned { anchor?.rect = it.boundsInRoot() },
                    corner = 10.dp,
                    iconSize = 20.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        episode.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        episode.podcastTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onPlayPause, shapes = IconButtonDefaults.shapes()) {
                    if (playback.isBuffering) {
                        LoadingIndicator(Modifier.size(40.dp))
                    } else {
                        Icon(
                            if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            stringResource(if (playback.isPlaying) R.string.pause else R.string.play),
                        )
                    }
                }
            }
            val done = if (playback.durationMs > 0L) {
                (playback.positionMs.toFloat() / playback.durationMs).coerceIn(0f, 1f)
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { done },
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 6.dp)
                    .height(3.dp),
            )
        }
    }
}
