package app.podcast.ui.show

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcast.R
import app.podcast.data.sameShow
import app.podcast.ui.PodcastViewModel
import app.podcast.ui.components.EmptyState
import app.podcast.ui.components.EpisodeCard
import app.podcast.ui.components.ErrorBanner
import app.podcast.ui.components.LoadingState
import app.podcast.ui.components.PodcastArtwork
import app.podcast.ui.components.SEGMENT_GAP
import app.podcast.ui.components.SectionHeader
import app.podcast.ui.components.segmentShape

/** A show's cover, Subscribe button, notes and full episode list. */
@Composable
fun ShowScreen(
    viewModel: PodcastViewModel,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
) {
    val show by viewModel.show.collectAsStateWithLifecycle()
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val downloadUi by viewModel.downloadUi.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val podcast = show.podcast
    val subscribed = podcast != null && stored.subscriptions.any { it.sameShow(podcast) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                }
                Text(
                    stringResource(R.string.show_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
            }

            if (podcast == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Column
            }

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PodcastArtwork(
                        podcast.artworkUrl,
                        Modifier.size(168.dp),
                        corner = 36.dp,
                        iconSize = 64.dp,
                    )
                    Spacer(Modifier.height(20.dp))
                    Text(
                        podcast.title,
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                    )
                    if (podcast.author.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            podcast.author,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (podcast.category.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            podcast.category,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    if (subscribed) {
                        OutlinedButton(onClick = { viewModel.toggleSubscription(podcast) }) {
                            Icon(Icons.Rounded.Close, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.unsubscribe))
                        }
                    } else {
                        Button(onClick = { viewModel.toggleSubscription(podcast) }) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.subscribe))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                if (podcast.description.isNotBlank()) {
                    ExpandableDescription(podcast.id, podcast.description)
                }

                SectionHeader(stringResource(R.string.episodes))
                if (show.episodes.isNotEmpty()) {
                    Text(
                        pluralStringResource(R.plurals.episodes_count, show.episodes.size, show.episodes.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 32.dp, bottom = 12.dp),
                    )
                    if (show.refreshing) {
                        LinearProgressIndicator(
                            Modifier.fillMaxWidth()
                                .padding(start = 32.dp, end = 32.dp, bottom = 12.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                when {
                    show.loading && show.episodes.isEmpty() ->
                        LoadingState(stringResource(R.string.loading_episodes))

                    show.error != null && show.episodes.isEmpty() -> EmptyState(
                        icon = Icons.Outlined.CloudOff,
                        title = stringResource(R.string.could_not_load_episodes),
                        body = show.error.orEmpty(),
                        action = {
                            Button(onClick = viewModel::refreshShow) {
                                Text(stringResource(R.string.retry))
                            }
                        },
                    )

                    show.episodes.isEmpty() && show.loaded -> EmptyState(
                        icon = Icons.Outlined.CloudOff,
                        title = stringResource(R.string.no_episodes),
                        body = stringResource(R.string.no_episodes_body),
                    )

                    show.episodes.isEmpty() -> LoadingState(stringResource(R.string.loading_episodes))

                    else -> Column(Modifier.padding(horizontal = 16.dp)) {
                        if (show.error != null) {
                            ErrorBanner(
                                message = show.error.orEmpty(),
                                onRetry = viewModel::refreshShow,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        show.episodes.forEachIndexed { index, episode ->
                            if (index > 0) Spacer(Modifier.height(SEGMENT_GAP))
                            val played = episode.id in stored.playedIds
                            EpisodeCard(
                                viewModel = viewModel,
                                episode = episode,
                                shape = segmentShape(index, show.episodes.size),
                                showPodcast = false,
                                played = played,
                                progressMs = if (played) 0L else stored.positions[episode.id] ?: 0L,
                                download = downloadUi[episode.id],
                                playback = playback,
                                playButtonOnCards = stored.settings.playButtonOnCards,
                                onOpenPlayer = onOpenPlayer,
                            )
                        }
                        Spacer(Modifier.height(128.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpandableDescription(podcastId: String, description: String) {
    var expanded by rememberSaveable(podcastId) { mutableStateOf(false) }
    val canExpand = description.length > 220
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(
            description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 5,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (canExpand) {
            TextButton(
                onClick = { expanded = !expanded },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
            ) {
                Text(stringResource(if (expanded) R.string.show_less else R.string.show_more))
            }
        }
    }
}
