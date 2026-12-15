package app.podcast.ui.episodes

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcast.R
import app.podcast.ui.PodcastViewModel
import app.podcast.ui.components.EmptyState
import app.podcast.ui.components.EpisodeCard
import app.podcast.ui.components.LoadingState
import app.podcast.ui.components.SEGMENT_GAP
import app.podcast.ui.components.SectionHeader
import app.podcast.ui.components.segmentShape

/** In-progress episodes and the newest episodes from subscribed shows. */
@Composable
fun EpisodesTab(
    viewModel: PodcastViewModel,
    contentPadding: PaddingValues,
    onOpenPlayer: () -> Unit,
    onFindPodcasts: () -> Unit,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshingSubscriptions.collectAsStateWithLifecycle()
    val downloadUi by viewModel.downloadUi.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val playButtonOnCards = stored.settings.playButtonOnCards

    val subscribedIds = remember(stored.subscriptions) { stored.subscriptions.map { it.id }.toSet() }
    val latest = remember(stored.episodesByPodcast, subscribedIds) {
        stored.episodesByPodcast
            .filterKeys { it in subscribedIds }
            .values
            .flatten()
            .distinctBy { it.id }
            .sortedByDescending { it.publishedAt }
            .take(60)
    }
    val continueListening = remember(
        stored.episodesByPodcast,
        stored.subscriptions,
        stored.downloads,
        stored.positions,
        stored.playedIds,
        stored.lastPlayed,
        playback.episode,
    ) {
        val all = (
            stored.subscriptions.flatMap { stored.episodesByPodcast[it.id].orEmpty() } +
                stored.downloads.map { it.episode } +
                listOfNotNull(playback.episode)
            ).distinctBy { it.id }
        all.filter { episode ->
            val position = stored.positions[episode.id] ?: 0L
            val duration = episode.durationMs
            episode.id !in stored.playedIds &&
                position > 10_000L &&
                (duration <= 0L || position < duration - 15_000L)
        }.sortedByDescending { stored.lastPlayed[it.id] ?: 0L }.take(10)
    }

    Column(
        Modifier.fillMaxSize().padding(contentPadding).verticalScroll(rememberScrollState()),
    ) {
        SectionHeader(stringResource(R.string.tab_episodes))

        when {
            stored.subscriptions.isEmpty() && continueListening.isEmpty() -> {
                if (refreshing) {
                    LoadingState(stringResource(R.string.loading_your_episodes))
                } else {
                    EmptyState(
                        icon = Icons.Outlined.PlayCircle,
                        title = stringResource(R.string.no_episodes_yet),
                        body = stringResource(R.string.no_episodes_tab_body),
                        action = {
                            Button(onClick = onFindPodcasts) {
                                Text(stringResource(R.string.find_podcasts))
                            }
                        },
                    )
                }
            }

            else -> {
                if (latest.isNotEmpty()) {
                    Text(
                        pluralStringResource(R.plurals.episodes_count, latest.size, latest.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 32.dp, bottom = 4.dp),
                    )
                }

                if (continueListening.isNotEmpty()) {
                    SectionHeader(stringResource(R.string.continue_listening))
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        continueListening.forEachIndexed { index, episode ->
                            if (index > 0) Spacer(Modifier.height(SEGMENT_GAP))
                            EpisodeCard(
                                viewModel = viewModel,
                                episode = episode,
                                shape = segmentShape(index, continueListening.size),
                                showPodcast = true,
                                played = episode.id in stored.playedIds,
                                progressMs = if (episode.id in stored.playedIds) {
                                    0L
                                } else {
                                    stored.positions[episode.id] ?: 0L
                                },
                                download = downloadUi[episode.id],
                                playback = playback,
                                playButtonOnCards = playButtonOnCards,
                                onOpenPlayer = onOpenPlayer,
                            )
                        }
                    }
                }

                SectionHeader(stringResource(R.string.latest_episodes))
                when {
                    latest.isEmpty() && refreshing -> LoadingState(stringResource(R.string.loading_your_episodes))

                    latest.isEmpty() -> EmptyState(
                        icon = Icons.Outlined.PlayCircle,
                        title = stringResource(R.string.no_episodes_yet),
                        body = stringResource(R.string.no_latest_episodes_body),
                        action = {
                            Button(onClick = { viewModel.refreshSubscriptions() }) {
                                Text(stringResource(R.string.refresh))
                            }
                        },
                    )

                    else -> Column(Modifier.padding(horizontal = 16.dp)) {
                        latest.forEachIndexed { index, episode ->
                            if (index > 0) Spacer(Modifier.height(SEGMENT_GAP))
                            EpisodeCard(
                                viewModel = viewModel,
                                episode = episode,
                                shape = segmentShape(index, latest.size),
                                showPodcast = true,
                                played = episode.id in stored.playedIds,
                                progressMs = if (episode.id in stored.playedIds) {
                                    0L
                                } else {
                                    stored.positions[episode.id] ?: 0L
                                },
                                download = downloadUi[episode.id],
                                playback = playback,
                                playButtonOnCards = playButtonOnCards,
                                onOpenPlayer = onOpenPlayer,
                            )
                        }
                        Spacer(Modifier.height(96.dp))
                    }
                }
            }
        }
    }
}
