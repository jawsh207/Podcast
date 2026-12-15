package app.podcast.ui.search

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcast.R
import app.podcast.data.Podcast
import app.podcast.data.isFeedUrl
import app.podcast.data.sameShow
import app.podcast.ui.PodcastViewModel
import app.podcast.ui.components.EmptyState
import app.podcast.ui.components.LoadingState
import app.podcast.ui.components.PodcastRow
import app.podcast.ui.components.SEGMENT_GAP
import app.podcast.ui.components.segmentShape
import app.podcast.ui.theme.searchBar

/**
 * Search podcasts in the public directory, or paste a direct RSS feed link. The search pill is
 * the same one used on Clock's search screen.
 */
@Composable
fun SearchScreen(
    viewModel: PodcastViewModel,
    onBack: () -> Unit,
    onOpenShow: (Podcast) -> Unit,
) {
    val state by viewModel.search.collectAsStateWithLifecycle()
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val query = state.query.trim()
    val feedLink = isFeedUrl(query)

    // The page colour, as in Clock: Surface also sets the text colour.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.searchBar,
                modifier = Modifier.fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)
                    .height(56.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
                    }
                    TextField(
                        value = state.query,
                        onValueChange = viewModel::search,
                        placeholder = { Text(stringResource(R.string.search)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.weight(1f).focusRequester(focus),
                    )
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.search("") }, modifier = Modifier.padding(end = 4.dp)) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.clear_search))
                        }
                    }
                }
            }

            when {
                query.isEmpty() -> Text(
                    stringResource(R.string.search_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )

                feedLink -> FeedCard(
                    url = query,
                    adding = state.addingFeed,
                    error = state.feedError,
                    onAdd = { viewModel.addFeedFromUrl(query) },
                )

                state.loading -> LoadingState(stringResource(R.string.searching_podcasts))

                state.error != null -> EmptyState(
                    icon = Icons.Rounded.Search,
                    title = stringResource(R.string.search_failed),
                    body = state.error.orEmpty(),
                    action = {
                        Button(onClick = { viewModel.search(state.query) }) {
                            Text(stringResource(R.string.retry))
                        }
                    },
                )

                state.hasSearched && state.results.isEmpty() -> EmptyState(
                    icon = Icons.Rounded.Search,
                    title = stringResource(R.string.no_results),
                    body = stringResource(R.string.no_results_body),
                )

                else -> {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                    ) {
                        state.results.forEachIndexed { index, podcast ->
                            if (index > 0) Spacer(Modifier.height(SEGMENT_GAP))
                            PodcastRow(
                                podcast = podcast,
                                subscribed = stored.subscriptions.any { it.sameShow(podcast) },
                                shape = segmentShape(index, state.results.size),
                                onClick = { onOpenShow(podcast) },
                                onToggleSubscribe = { viewModel.toggleSubscription(podcast) },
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
private fun FeedCard(
    url: String,
    adding: Boolean,
    error: String?,
    onAdd: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Surface(
            onClick = { if (!adding) onAdd() },
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceBright,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.RssFeed,
                    null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.add_rss_feed), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (adding) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (adding) {
            Text(
                stringResource(R.string.reading_feed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, top = 12.dp),
            )
        }
        if (error != null) {
            Text(
                error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 8.dp, top = 12.dp),
            )
        }
        Spacer(Modifier.height(128.dp))
    }
}
