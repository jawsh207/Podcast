package app.listen.podcast.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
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
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.Screen
import app.listen.podcast.ui.components.EmptyState
import app.listen.podcast.ui.components.EpisodeRow
import app.listen.podcast.ui.components.ShelfCard
import app.listen.podcast.ui.components.ShelfHeader
import app.listen.podcast.ui.components.ShowShelf
import app.listen.podcast.ui.components.StayAtStart
import app.listen.podcast.ui.components.rememberTabListState

/**
 * The Home tab: what to carry on with, new episodes and followed shows. Until a show is followed, it
 * says there's nothing yet, under anything that can be carried on with. Pull down to look for new
 * episodes.
 */
@Composable
fun HomeTab(viewModel: PodcastViewModel, onOpen: (Screen) -> Unit, modifier: Modifier = Modifier) {
    val home by viewModel.home.collectAsStateWithLifecycle()
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val ready by viewModel.ready.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val nothingFollowed = ready && stored.subscriptions.isEmpty()
    if (nothingFollowed && home.continueListening.isEmpty()) {
        NothingYet(modifier)
        return
    }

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
        onRefresh = { viewModel.refreshSubscriptions() },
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
            if (nothingFollowed) {
                item(key = "nothing") { NothingYet(Modifier.padding(top = 32.dp)) }
            }
        }
    }
}

/** What Home says before any show is followed, as in Siphon and Pluck. */
@Composable
private fun NothingYet(modifier: Modifier) {
    EmptyState(Icons.Rounded.AutoAwesome, stringResource(R.string.home_empty_title), stringResource(R.string.home_empty_body), modifier)
}
