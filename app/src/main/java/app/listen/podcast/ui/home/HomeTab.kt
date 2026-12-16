package app.listen.podcast.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.data.displayArtworkUrl
import app.listen.podcast.data.formatDuration
import app.listen.podcast.data.startPositionOf
import app.listen.podcast.data.topicNamed
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.Screen
import app.listen.podcast.ui.components.EpisodeRow
import app.listen.podcast.ui.components.ShelfCard
import app.listen.podcast.ui.components.ShelfHeader
import app.listen.podcast.ui.components.ShowShelf
import app.listen.podcast.ui.components.StayAtStart
import app.listen.podcast.ui.components.rememberTabListState
import app.listen.podcast.ui.explore.TopicShelf

/** Explore rows shown on Home until the listener follows a show or plays something; null is the overall one. */
private val STARTER_ROWS = listOf(null) + listOf("News", "Comedy", "True Crime").map(::topicNamed)

/**
 * The Home tab: what to carry on with, new episodes and followed shows. Until there are any, it
 * shows a few Explore rows instead of an empty page. Pull down to look for new episodes.
 */
@Composable
fun HomeTab(viewModel: PodcastViewModel, onOpen: (Screen) -> Unit, modifier: Modifier = Modifier) {
    val home by viewModel.home.collectAsStateWithLifecycle()
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val ready by viewModel.ready.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val starting = ready && stored.subscriptions.isEmpty() && stored.recent.isEmpty()

    val list = rememberTabListState()
    StayAtStart(
        list,
        first = when {
            home.continueListening.isNotEmpty() -> "continue"
            home.shows.isNotEmpty() -> "shows"
            home.newEpisodes.isNotEmpty() -> "new"
            else -> null
        },
    )

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            if (starting) {
                STARTER_ROWS.forEach { viewModel.loadTopic(it, again = true) }
            } else {
                viewModel.refreshSubscriptions()
            }
        },
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            if (home.continueListening.isNotEmpty()) {
                item(key = "continue") {
                    ShelfHeader(stringResource(R.string.continue_listening))
                    val row = rememberLazyListState()
                    StayAtStart(row, home.continueListening.first().id)
                    LazyRow(state = row, contentPadding = PaddingValues(horizontal = 16.dp)) {
                        items(home.continueListening, key = { it.id }) { episode ->
                            val at = stored.startPositionOf(episode)
                            ShelfCard(
                                episode.displayArtworkUrl,
                                episode.title,
                                if (episode.durationMs > at) {
                                    stringResource(R.string.time_left, formatDuration(episode.durationMs - at))
                                } else {
                                    episode.podcastTitle
                                },
                                onClick = { onOpen(Screen.Episode(episode.id)) },
                                progress = if (episode.durationMs > 0L) {
                                    (at.toFloat() / episode.durationMs).coerceIn(0f, 1f)
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
            if (home.shows.isNotEmpty()) {
                item(key = "shows") {
                    ShelfHeader(stringResource(R.string.your_shows))
                    ShowShelf(home.shows) { onOpen(Screen.Show(it.id)) }
                }
            }
            if (home.newEpisodes.isNotEmpty()) {
                item(key = "new") {
                    ShelfHeader(stringResource(R.string.new_episodes), onShowAll = { onOpen(Screen.NewEpisodes) })
                }
                items(home.newEpisodes, key = { "episode:${it.id}" }) { episode ->
                    EpisodeRow(viewModel, episode, stored, downloads[episode.id], player, onOpen)
                }
            }
            if (starting) {
                item(key = "welcome") {
                    Text(
                        stringResource(R.string.home_welcome),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 12.dp),
                    )
                }
                items(STARTER_ROWS, key = { "topic:${it?.name}" }) { topic ->
                    TopicShelf(viewModel, topic, onOpen)
                }
            }
        }
    }
}
