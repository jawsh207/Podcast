package app.listen.podcast.ui.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.data.Followed
import app.listen.podcast.data.TOPICS
import app.listen.podcast.data.Topic
import app.listen.podcast.data.discoverKey
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.Screen
import app.listen.podcast.ui.components.ErrorBanner
import app.listen.podcast.ui.components.Page
import app.listen.podcast.ui.components.ShelfHeader
import app.listen.podcast.ui.components.ShowRow
import app.listen.podcast.ui.components.ShowShelf
import app.listen.podcast.ui.components.rememberTabListState

/**
 * The Explore tab: a row of shows for each topic, from the open Podcast Index directory, with
 * what's trending on top when the listener has added a key. Rows load as they scroll into view.
 */
@Composable
fun ExploreTab(viewModel: PodcastViewModel, onOpen: (Screen) -> Unit, modifier: Modifier = Modifier) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val explore by viewModel.explore.collectAsStateWithLifecycle()
    val list = rememberTabListState()
    val hasKey = stored.settings.hasDirectoryKey
    val rows: List<Topic?> = remember(hasKey) { if (hasKey) listOf<Topic?>(null) + TOPICS else TOPICS }

    PullToRefreshBox(
        isRefreshing = explore.values.any { it.loading },
        onRefresh = {
            list.layoutInfo.visibleItemsInfo.forEach { row ->
                if (row.index in rows.indices) viewModel.loadTopic(rows[row.index], again = true)
            }
        },
        modifier = modifier.fillMaxSize(),
        // Each row shows its own progress.
        indicator = {},
    ) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
            items(rows, key = { discoverKey(it?.name) }) { topic -> TopicShelf(viewModel, topic, onOpen) }
        }
    }
}

/** One topic's row of shows, or the trending row when [topic] is null. */
@Composable
fun TopicShelf(viewModel: PodcastViewModel, topic: Topic?, onOpen: (Screen) -> Unit) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val explore by viewModel.explore.collectAsStateWithLifecycle()
    val ready by viewModel.ready.collectAsStateWithLifecycle()
    val key = discoverKey(topic?.name)
    val shows = stored.discoverByTopic[key].orEmpty()
    val load = explore[key]
    LaunchedEffect(key, ready, stored.settings.directoryKey) { if (ready) viewModel.loadTopic(topic) }

    Column {
        ShelfHeader(
            topic?.name ?: stringResource(R.string.trending),
            onShowAll = if (shows.isEmpty()) null else ({ onOpen(Screen.TopicShows(topic?.name)) }),
        )
        when {
            shows.isNotEmpty() -> ShowShelf(shows.take(20)) { onOpen(Screen.Show(viewModel.openShow(it))) }
            load?.error != null -> ErrorBanner(
                load.error,
                onRetry = { viewModel.loadTopic(topic, again = true) },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            else -> Box(Modifier.fillMaxWidth().height(190.dp), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        }
    }
}

/** Every show in one Explore row, as a list. */
@Composable
fun TopicScreen(
    viewModel: PodcastViewModel,
    name: String?,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
    miniPlayer: @Composable () -> Unit,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val shows = stored.discoverByTopic[discoverKey(name)].orEmpty()
    val followed = remember(stored.subscriptions) { Followed(stored.subscriptions) }
    Page(name ?: stringResource(R.string.trending), onBack, miniPlayer) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(shows, key = { it.id }) { show ->
                ShowRow(
                    show,
                    followed = show in followed,
                    onClick = { onOpen(Screen.Show(viewModel.openShow(show))) },
                    onToggleFollow = { viewModel.toggleSubscription(show) },
                )
            }
        }
    }
}
