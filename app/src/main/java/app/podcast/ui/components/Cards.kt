package app.podcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.podcast.R
import app.podcast.data.DownloadProgress
import app.podcast.data.DownloadState
import app.podcast.data.Episode
import app.podcast.data.Podcast
import app.podcast.data.displayArtworkUrl
import app.podcast.data.formatDate
import app.podcast.data.formatDuration
import app.podcast.ui.PlaybackUiState
import app.podcast.ui.PodcastViewModel
import coil3.compose.AsyncImage

/** A show or episode image with a soft placeholder. A missing image keeps the podcast glyph. */
@Composable
fun PodcastArtwork(
    url: String,
    modifier: Modifier = Modifier,
    corner: Dp = 16.dp,
    iconSize: Dp = 28.dp,
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Podcasts,
            null,
            Modifier.size(iconSize),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        )
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/** The plus / check button that subscribes or unsubscribes. */
@Composable
fun SubscribeIconButton(
    subscribed: Boolean,
    podcastTitle: String,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = if (subscribed) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
            contentColor = if (subscribed) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            },
        ),
    ) {
        Icon(
            if (subscribed) Icons.Rounded.Check else Icons.Rounded.Add,
            contentDescription = stringResource(
                if (subscribed) R.string.unsubscribe_from else R.string.subscribe_to,
                podcastTitle,
            ),
        )
    }
}

/**
 * One show as a grouped card: artwork, title, author and category, plus either a subscribe
 * button or a chevron.
 */
@Composable
fun PodcastRow(
    podcast: Podcast,
    subscribed: Boolean,
    shape: Shape,
    onClick: () -> Unit,
    onToggleSubscribe: () -> Unit,
    modifier: Modifier = Modifier,
    showSubscribeAction: Boolean = true,
    subtitleOverride: String? = null,
) {
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceBright,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(
                start = 16.dp,
                end = if (showSubscribeAction) 12.dp else 16.dp,
                top = 12.dp,
                bottom = 12.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PodcastArtwork(
                podcast.artworkUrl,
                Modifier.size(60.dp),
                corner = 16.dp,
                iconSize = 26.dp,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    podcast.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = subtitleOverride ?: listOf(podcast.author, podcast.category)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showSubscribeAction) {
                SubscribeIconButton(subscribed, podcast.title, onToggleSubscribe)
            } else {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * One episode as a grouped card. Tapping it opens the episode; the trailing button downloads,
 * cancels, retries, or shows the completed state, unless [playInsteadOfDownload] is set.
 */
@Composable
fun EpisodeRow(
    episode: Episode,
    shape: Shape,
    showPodcast: Boolean,
    played: Boolean,
    progressMs: Long,
    download: DownloadProgress?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onDownloadAction: () -> Unit,
    modifier: Modifier = Modifier,
    playInsteadOfDownload: Boolean = false,
    onPlayAction: () -> Unit = {},
) {
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceBright,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EpisodeArtwork(
                episode = episode,
                isPlaying = isCurrent && isPlaying,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    episode.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = when {
                        isCurrent -> MaterialTheme.colorScheme.primary
                        played -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showPodcast && episode.podcastTitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        episode.podcastTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val meta = listOf(
                    if (played) stringResource(R.string.played) else "",
                    formatDate(episode.publishedAt),
                    formatDuration(episode.durationMs),
                ).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (progressMs > 0L) {
                    val fraction = if (episode.durationMs > 0L) {
                        (progressMs.toFloat() / episode.durationMs).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Spacer(Modifier.height(6.dp))
                    ProgressLine(fraction)
                }
                if (download?.state == DownloadState.Downloading) {
                    Spacer(Modifier.height(6.dp))
                    ProgressLine(download.fraction ?: 0f)
                }
            }
            if (playInsteadOfDownload) {
                PlayActionButton(isPlaying = isPlaying, onClick = onPlayAction)
            } else {
                DownloadActionButton(download = download, onClick = onDownloadAction)
            }
        }
    }
}

/** Episode artwork with a pause overlay while that episode is playing. */
@Composable
fun EpisodeArtwork(
    episode: Episode,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    corner: Dp = 14.dp,
    iconSize: Dp = 24.dp,
) {
    Box(modifier) {
        PodcastArtwork(
            episode.displayArtworkUrl,
            Modifier.matchParentSize(),
            corner = corner,
            iconSize = iconSize,
        )
        if (isPlaying) {
            Box(
                Modifier.matchParentSize().clip(RoundedCornerShape(corner))
                    .background(Color.Black.copy(alpha = 0.38f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Pause, null, Modifier.size(24.dp), tint = Color.White)
            }
        }
    }
}

/** A thin rounded progress line used on episode and download cards. */
@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        progress = { fraction },
        modifier = modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
    )
}

/** Episode row wired to the view model's open, download and play actions. */
@Composable
fun EpisodeCard(
    viewModel: PodcastViewModel,
    episode: Episode,
    shape: Shape,
    showPodcast: Boolean,
    played: Boolean,
    progressMs: Long,
    download: DownloadProgress?,
    playback: PlaybackUiState,
    playButtonOnCards: Boolean,
    onOpenPlayer: () -> Unit,
) {
    val isCurrent = playback.episode?.id == episode.id
    EpisodeRow(
        episode = episode,
        shape = shape,
        showPodcast = showPodcast,
        played = played,
        progressMs = progressMs,
        download = download,
        isCurrent = isCurrent,
        isPlaying = isCurrent && playback.isPlaying,
        playInsteadOfDownload = playButtonOnCards,
        onClick = {
            viewModel.openEpisode(episode)
            onOpenPlayer()
        },
        onDownloadAction = { viewModel.handleDownloadAction(episode) },
        onPlayAction = {
            val playing = isCurrent && playback.isPlaying
            viewModel.playEpisode(episode)
            if (!playing) onOpenPlayer()
        },
    )
}

@Composable
private fun PlayActionButton(isPlaying: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (isPlaying) R.string.pause else R.string.play_or_stream_episode),
        )
    }
}

@Composable
private fun DownloadActionButton(download: DownloadProgress?, onClick: () -> Unit) {
    when (download?.state) {
        null -> IconButton(onClick = onClick) {
            Icon(Icons.Rounded.Download, stringResource(R.string.download_episode))
        }

        DownloadState.Completed -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Rounded.DownloadDone,
                stringResource(R.string.downloaded),
                tint = MaterialTheme.colorScheme.primary,
            )
        }

        DownloadState.Downloading -> IconButton(onClick = onClick) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { download.fraction ?: 0f },
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                )
                Icon(
                    Icons.Rounded.Close,
                    stringResource(R.string.cancel_download),
                    Modifier.size(12.dp),
                )
            }
        }

        DownloadState.Queued -> IconButton(onClick = onClick) {
            Icon(
                Icons.Rounded.HourglassTop,
                stringResource(R.string.cancel_download),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        DownloadState.Failed -> IconButton(onClick = onClick) {
            Icon(
                Icons.Rounded.Refresh,
                stringResource(R.string.retry_download),
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}
