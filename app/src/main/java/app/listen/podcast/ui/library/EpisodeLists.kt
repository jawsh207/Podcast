package app.listen.podcast.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.data.Episode
import app.listen.podcast.data.formatBytes
import app.listen.podcast.data.newEpisodes
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.Screen
import app.listen.podcast.ui.components.EmptyState
import app.listen.podcast.ui.components.EpisodeRow
import app.listen.podcast.ui.components.Page
import kotlinx.coroutines.flow.map

/** Every episode kept for offline listening, with how much space they take. */
@Composable
fun DownloadsScreen(
    viewModel: PodcastViewModel,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
    miniPlayer: @Composable () -> Unit,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val episodes = remember(stored.downloads) {
        stored.downloads.sortedByDescending { it.requestedAt }.map { it.episode }
    }
    val bytes = remember(stored.downloads) { stored.downloads.sumOf { it.sizeBytes } }
    EpisodeListPage(
        viewModel = viewModel,
        title = stringResource(R.string.downloads),
        episodes = episodes,
        empty = { modifier ->
            EmptyState(
                Icons.Outlined.Download,
                stringResource(R.string.no_downloads),
                stringResource(R.string.no_downloads_body),
                modifier,
            )
        },
        note = if (bytes > 0L) stringResource(R.string.space_used, formatBytes(bytes)) else null,
        onBack = onBack,
        onOpen = onOpen,
        miniPlayer = miniPlayer,
    )
}

/** Recently played episodes, latest first, whether or not their show is followed. */
@Composable
fun HistoryScreen(
    viewModel: PodcastViewModel,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
    miniPlayer: @Composable () -> Unit,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    EpisodeListPage(
        viewModel = viewModel,
        title = stringResource(R.string.history),
        episodes = stored.recent,
        empty = { modifier ->
            EmptyState(
                Icons.Rounded.History,
                stringResource(R.string.no_history),
                stringResource(R.string.no_history_body),
                modifier,
            )
        },
        onBack = onBack,
        onOpen = onOpen,
        miniPlayer = miniPlayer,
    )
}

/** The newest episodes from every followed show. */
@Composable
fun NewEpisodesScreen(
    viewModel: PodcastViewModel,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
    miniPlayer: @Composable () -> Unit,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val episodes = remember(stored.subscriptions, stored.episodesByPodcast) { stored.newEpisodes(200) }
    EpisodeListPage(
        viewModel = viewModel,
        title = stringResource(R.string.new_episodes),
        episodes = episodes,
        empty = { modifier ->
            EmptyState(
                Icons.Rounded.Podcasts,
                stringResource(R.string.no_episodes_yet),
                stringResource(R.string.no_subscriptions_body),
                modifier,
            )
        },
        onBack = onBack,
        onOpen = onOpen,
        miniPlayer = miniPlayer,
    )
}

/** The page shared by the episode lists above. */
@Composable
private fun EpisodeListPage(
    viewModel: PodcastViewModel,
    title: String,
    episodes: List<Episode>,
    empty: @Composable (Modifier) -> Unit,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
    miniPlayer: @Composable () -> Unit,
    note: String? = null,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    Page(title, onBack, miniPlayer) { padding ->
        if (episodes.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { empty(Modifier) }
            return@Page
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (note != null) {
                item(key = "note") {
                    Text(
                        note,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            items(episodes, key = { "episode:${it.id}" }) { episode ->
                EpisodeRow(viewModel, episode, stored, downloads[episode.id], player, onOpen)
            }
        }
    }
}
