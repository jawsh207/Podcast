package app.listen.podcast.ui.episode

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.data.DownloadState
import app.listen.podcast.data.Episode
import app.listen.podcast.data.displayArtworkUrl
import app.listen.podcast.data.findEpisode
import app.listen.podcast.data.formatDate
import app.listen.podcast.data.formatDuration
import app.listen.podcast.data.startPositionOf
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.Screen
import app.listen.podcast.ui.components.EpisodeMenu
import app.listen.podcast.ui.components.ErrorBanner
import app.listen.podcast.ui.components.Page
import app.listen.podcast.ui.components.PodcastArtwork
import app.listen.podcast.ui.components.ProgressLine
import app.listen.podcast.ui.components.downloadLabel
import kotlinx.coroutines.cancel

/**
 * An episode's page: what it is, buttons to play, download or mark it, and its notes. Opening it
 * leaves whatever is playing alone.
 */
@Composable
fun EpisodeScreen(
    viewModel: PodcastViewModel,
    id: String,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
    miniPlayer: @Composable () -> Unit,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val ready by viewModel.ready.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    // Kept while the page is open, even if the library lets go of the episode meanwhile.
    var episode by remember(id) { mutableStateOf<Episode?>(null) }
    LaunchedEffect(id, ready, stored.episodesByPodcast) { stored.findEpisode(id)?.let { episode = it } }

    val shown = episode
    val played = id in stored.playedIds
    val download = downloads[id]
    Page(
        title = shown?.podcastTitle.orEmpty(),
        onBack = onBack,
        miniPlayer = miniPlayer,
        actions = {
            if (shown != null) {
                EpisodeMenu(
                    viewModel,
                    shown,
                    played,
                    download,
                    onOpenShow = { onOpen(Screen.Show(shown.podcastId)) },
                    isCurrent = player.current?.episodeId == id,
                )
            }
        },
    ) { padding ->
        if (shown == null) {
            if (ready) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.episode_not_saved), style = MaterialTheme.typography.bodyMedium)
                }
            }
            return@Page
        }
        val isPlaying = player.current?.episodeId == id && player.wantsToPlay
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PodcastArtwork(shown.displayArtworkUrl, Modifier.size(96.dp), corner = 16.dp, iconSize = 36.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(shown.title, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        listOf(
                            if (played) stringResource(R.string.played) else "",
                            downloadLabel(download),
                            formatDate(shown.publishedAt),
                            formatDuration(shown.durationMs),
                        ).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val start = stored.startPositionOf(shown)
            if (start > 0L && shown.durationMs > 0L) {
                Spacer(Modifier.height(16.dp))
                ProgressLine((start.toFloat() / shown.durationMs).coerceIn(0f, 1f))
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { viewModel.play(shown) }, modifier = Modifier.weight(1f)) {
                    Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(
                            when {
                                isPlaying -> R.string.pause
                                start > 0L -> R.string.resume
                                else -> R.string.play
                            },
                        ),
                    )
                }
                val waiting = download?.state == DownloadState.Queued || download?.state == DownloadState.Downloading
                val saved = download?.state == DownloadState.Completed
                FilledTonalButton(
                    onClick = {
                        if (waiting || saved) viewModel.removeDownload(shown) else viewModel.download(shown)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        when {
                            waiting -> Icons.Rounded.Close
                            saved -> Icons.Rounded.DeleteOutline
                            else -> Icons.Rounded.Download
                        },
                        null,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(
                            when {
                                waiting -> R.string.cancel
                                saved -> R.string.remove
                                else -> R.string.download
                            },
                        ),
                    )
                }
            }
            if (download?.state == DownloadState.Failed) {
                Spacer(Modifier.height(12.dp))
                ErrorBanner(download.message.orEmpty(), onRetry = { viewModel.download(shown) })
            }
            if (shown.description.isNotBlank()) {
                Spacer(Modifier.height(24.dp))
                SelectionContainer {
                    Text(
                        shown.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
