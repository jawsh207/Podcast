package app.listen.podcast.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.listen.podcast.R
import app.listen.podcast.data.DownloadProgress
import app.listen.podcast.data.DownloadState
import app.listen.podcast.data.Episode
import app.listen.podcast.data.Podcast
import app.listen.podcast.data.StoredState
import app.listen.podcast.data.displayArtworkUrl
import app.listen.podcast.data.formatDate
import app.listen.podcast.data.formatDuration
import app.listen.podcast.data.startPositionOf
import app.listen.podcast.playback.ControllerState
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.Screen
import kotlin.math.roundToInt

/** The layout shared by show, episode and library rows: artwork, text, and controls at the end. */
@Composable
fun MediaRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    artwork: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    titleColor: Color = Color.Unspecified,
    titleLines: Int = 1,
    subtitleIcon: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(start = 16.dp, end = if (trailing == null) 16.dp else 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        artwork()
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = titleColor,
                maxLines = titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    subtitleIcon?.invoke()
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            below?.invoke()
        }
        trailing?.invoke(this)
    }
}

/** A show, with a button that follows or unfollows it. */
@Composable
fun ShowRow(podcast: Podcast, followed: Boolean, onClick: () -> Unit, onToggleFollow: (() -> Unit)?) {
    MediaRow(
        title = podcast.title,
        subtitle = listOf(podcast.author, podcast.category).filter { it.isNotBlank() }.distinct().joinToString(" · "),
        onClick = onClick,
        artwork = { PodcastArtwork(podcast.artworkUrl, Modifier.size(56.dp)) },
        trailing = if (onToggleFollow == null) null else {
            {
                IconButton(onClick = onToggleFollow) {
                    Icon(
                        if (followed) Icons.Rounded.Check else Icons.Rounded.Add,
                        stringResource(
                            if (followed) R.string.unsubscribe_from else R.string.subscribe_to,
                            podcast.title,
                        ),
                        tint = if (followed) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        },
    )
}

/**
 * An episode: tapping it opens its page, the button plays or pauses it, and the menu has the
 * rest. Only plain values come from [stored], so a row is redrawn only when its own episode
 * changes.
 */
@Composable
fun EpisodeRow(
    viewModel: PodcastViewModel,
    episode: Episode,
    stored: StoredState,
    download: DownloadProgress?,
    player: ControllerState,
    onOpen: (Screen) -> Unit,
    showName: Boolean = true,
) {
    val isCurrent = player.current?.episodeId == episode.id
    EpisodeRowContent(
        viewModel = viewModel,
        episode = episode,
        played = episode.id in stored.playedIds,
        startMs = stored.startPositionOf(episode),
        download = download,
        isCurrent = isCurrent,
        isPlaying = isCurrent && player.wantsToPlay,
        onOpen = onOpen,
        showName = showName,
    )
}

@Composable
private fun EpisodeRowContent(
    viewModel: PodcastViewModel,
    episode: Episode,
    played: Boolean,
    startMs: Long,
    download: DownloadProgress?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onOpen: (Screen) -> Unit,
    showName: Boolean,
) {
    val failed = download?.state == DownloadState.Failed
    val saved = download?.state == DownloadState.Completed
    // The show's name comes last: it can be long, and the artwork says it too.
    val details = listOf(
        if (played) stringResource(R.string.played) else "",
        if (saved) "" else downloadLabel(download),
        formatDate(episode.publishedAt),
        formatDuration(episode.durationMs),
        if (showName) episode.podcastTitle else "",
    ).filter { it.isNotBlank() }.joinToString(" · ")
    MediaRow(
        title = episode.title,
        subtitle = details,
        titleLines = 2,
        titleColor = when {
            isCurrent -> MaterialTheme.colorScheme.primary
            played -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.onSurface
        },
        onClick = { onOpen(Screen.Episode(episode.id)) },
        artwork = { PodcastArtwork(episode.displayArtworkUrl, Modifier.size(56.dp)) },
        subtitleIcon = if (!saved) null else {
            {
                Icon(
                    Icons.Rounded.DownloadDone,
                    stringResource(R.string.downloaded),
                    Modifier.padding(end = 4.dp).size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        below = {
            if (failed) {
                Text(
                    download?.message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                )
            }
            if (startMs > 0L && episode.durationMs > 0L) {
                Spacer(Modifier.height(6.dp))
                ProgressLine((startMs.toFloat() / episode.durationMs).coerceIn(0f, 1f))
            }
        },
    ) {
        if (failed) {
            IconButton(onClick = { viewModel.download(episode) }) {
                Icon(
                    Icons.Rounded.Refresh,
                    stringResource(R.string.retry_download),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
        IconButton(onClick = { viewModel.play(episode) }) {
            Icon(
                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                stringResource(if (isPlaying) R.string.pause else R.string.play),
            )
        }
        EpisodeMenu(viewModel, episode, played, download, onOpenShow = { onOpen(Screen.Show(episode.podcastId)) }, isCurrent = isCurrent)
    }
}

/** "Downloaded", "Downloading 40%" or "Waiting to download", or nothing. */
@Composable
fun downloadLabel(download: DownloadProgress?): String = when (download?.state) {
    DownloadState.Completed -> stringResource(R.string.downloaded)
    DownloadState.Downloading ->
        stringResource(R.string.downloading_percent, ((download.fraction ?: 0f) * 100f).roundToInt())
    DownloadState.Queued -> stringResource(R.string.waiting_to_download)
    DownloadState.Failed, null -> ""
}

/** The ⋮ button and menu with everything that can be done with an episode. */
@Composable
fun EpisodeMenu(
    viewModel: PodcastViewModel,
    episode: Episode,
    played: Boolean,
    download: DownloadProgress?,
    onOpenShow: (() -> Unit)?,
    isCurrent: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    val close = { open = false }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                Icons.Rounded.MoreVert,
                stringResource(R.string.more_options),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = close) {
            // The episode that's playing can't also wait in the queue.
            if (!isCurrent) {
                MenuItem(Icons.AutoMirrored.Rounded.QueueMusic, R.string.play_next, close) {
                    viewModel.playNext(episode)
                }
                MenuItem(Icons.AutoMirrored.Rounded.PlaylistAdd, R.string.add_to_queue, close) {
                    viewModel.addToQueue(episode)
                }
            }
            when (download?.state) {
                null -> MenuItem(Icons.Rounded.Download, R.string.download, close) { viewModel.download(episode) }
                DownloadState.Queued, DownloadState.Downloading ->
                    MenuItem(Icons.Rounded.Close, R.string.cancel_download, close) { viewModel.removeDownload(episode) }
                DownloadState.Completed ->
                    MenuItem(Icons.Rounded.DeleteOutline, R.string.remove_download, close) {
                        viewModel.removeDownload(episode)
                    }
                DownloadState.Failed -> {
                    MenuItem(Icons.Rounded.Refresh, R.string.retry_download, close) { viewModel.download(episode) }
                    MenuItem(Icons.Rounded.DeleteOutline, R.string.remove_download, close) {
                        viewModel.removeDownload(episode)
                    }
                }
            }
            MenuItem(
                if (played) Icons.Outlined.CheckCircle else Icons.Rounded.CheckCircle,
                if (played) R.string.mark_unplayed else R.string.mark_played,
                close,
            ) { viewModel.togglePlayed(episode) }
            if (onOpenShow != null) MenuItem(Icons.Rounded.Podcasts, R.string.go_to_show, close, onOpenShow)
        }
    }
}

/** One menu entry, which closes the menu and then does [onClick]. */
@Composable
fun MenuItem(icon: ImageVector, @StringRes label: Int, close: () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, null) },
        onClick = {
            close()
            onClick()
        },
    )
}
