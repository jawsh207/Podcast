package app.podcast.ui.downloads

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcast.R
import app.podcast.data.DownloadProgress
import app.podcast.data.DownloadState
import app.podcast.data.Episode
import app.podcast.data.formatBytes
import app.podcast.ui.PodcastViewModel
import app.podcast.ui.components.EmptyState
import app.podcast.ui.components.EpisodeArtwork
import app.podcast.ui.components.ProgressLine
import app.podcast.ui.components.SEGMENT_GAP
import app.podcast.ui.components.SectionHeader
import app.podcast.ui.components.segmentShape
import kotlin.math.roundToInt

/** Episodes saved for offline listening, with live progress and a remove button. */
@Composable
fun DownloadsTab(
    viewModel: PodcastViewModel,
    contentPadding: PaddingValues,
    onOpenPlayer: () -> Unit,
    onFindPodcasts: () -> Unit,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val uiMap by viewModel.downloadUi.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val records = remember(stored.downloads) {
        stored.downloads.sortedByDescending { it.requestedAt }
    }
    val completed = records.count { uiMap[it.episode.id]?.state == DownloadState.Completed }
    val active = records.count {
        val state = uiMap[it.episode.id]?.state
        state == DownloadState.Queued || state == DownloadState.Downloading
    }
    val totalBytes = records.mapNotNull { uiMap[it.episode.id] }
        .filter { it.state == DownloadState.Completed }
        .sumOf { it.sizeBytes }

    Column(
        Modifier.fillMaxSize().padding(contentPadding).verticalScroll(rememberScrollState()),
    ) {
        SectionHeader(stringResource(R.string.tab_downloads))
        if (records.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.Download,
                title = stringResource(R.string.no_downloads),
                body = stringResource(R.string.no_downloads_body),
                action = {
                    Button(onClick = onFindPodcasts) { Text(stringResource(R.string.find_podcasts)) }
                },
            )
        } else {
            Text(
                if (active > 0) {
                    pluralStringResource(
                        R.plurals.downloads_summary_active,
                        completed,
                        completed,
                        formatBytes(totalBytes),
                        active,
                    )
                } else {
                    pluralStringResource(
                        R.plurals.downloads_summary,
                        completed,
                        completed,
                        formatBytes(totalBytes),
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 32.dp, bottom = 12.dp),
            )
            Column(Modifier.padding(horizontal = 16.dp)) {
                records.forEachIndexed { index, record ->
                    if (index > 0) Spacer(Modifier.height(SEGMENT_GAP))
                    val ui = uiMap[record.episode.id]
                        ?: DownloadProgress(DownloadState.Queued, null, 0L)
                    DownloadRow(
                        episode = record.episode,
                        ui = ui,
                        shape = segmentShape(index, records.size),
                        isCurrent = playback.episode?.id == record.episode.id,
                        isPlaying = playback.episode?.id == record.episode.id && playback.isPlaying,
                        onClick = {
                            viewModel.openEpisode(record.episode)
                            onOpenPlayer()
                        },
                        onRemove = { viewModel.removeDownload(record.episode.id) },
                    )
                }
                Spacer(Modifier.height(96.dp))
            }
        }
    }
}

@Composable
private fun DownloadRow(
    episode: Episode,
    ui: DownloadProgress,
    shape: Shape,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceBright,
        modifier = Modifier.fillMaxWidth(),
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
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (episode.podcastTitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        episode.podcastTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val percent = ((ui.fraction ?: 0f) * 100f).roundToInt()
                val status = when (ui.state) {
                    DownloadState.Completed -> stringResource(
                        R.string.downloaded_size,
                        formatBytes(ui.sizeBytes),
                    )

                    DownloadState.Downloading -> stringResource(R.string.downloading_percent, percent)
                    DownloadState.Queued -> stringResource(R.string.waiting_to_download)
                    DownloadState.Failed -> ui.message ?: stringResource(R.string.download_failed)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = when (ui.state) {
                        DownloadState.Completed -> MaterialTheme.colorScheme.primary
                        DownloadState.Failed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (ui.state == DownloadState.Downloading) {
                    Spacer(Modifier.height(6.dp))
                    ProgressLine(ui.fraction ?: 0f)
                }
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Rounded.Close, stringResource(R.string.remove_download))
            }
        }
    }
}
