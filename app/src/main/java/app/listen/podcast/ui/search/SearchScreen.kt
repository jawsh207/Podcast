package app.listen.podcast.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.data.Followed
import app.listen.podcast.data.isFeedUrl
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.Screen
import app.listen.podcast.ui.components.EmptyState
import app.listen.podcast.ui.components.LoadingState
import app.listen.podcast.ui.components.ShowRow
import app.listen.podcast.ui.theme.searchBar

/**
 * Searches the open Podcast Index directory, or adds a pasted RSS feed link. Past searches show
 * until something is typed.
 */
@Composable
fun SearchScreen(
    viewModel: PodcastViewModel,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
    miniPlayer: @Composable () -> Unit,
) {
    val state by viewModel.search.collectAsStateWithLifecycle()
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val followed = remember(stored.subscriptions) { Followed(stored.subscriptions) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // The keyboard opens with the screen, but not again when coming back to a list of results.
    LaunchedEffect(Unit) { if (viewModel.search.value.query.isEmpty()) focus.requestFocus() }

    val query = state.query.trim()
    Scaffold(
        topBar = {
            Box(Modifier.background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
                SearchField(
                    text = state.query,
                    onChange = viewModel::search,
                    onSubmit = {
                        focusManager.clearFocus()
                        viewModel.rememberSearch()
                    },
                    onBack = onBack,
                    modifier = Modifier.focusRequester(focus),
                )
            }
        },
        bottomBar = { Box(Modifier.navigationBarsPadding()) { miniPlayer() } },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).imePadding(),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            when {
                query.isEmpty() -> {
                    item(key = "hint") {
                        Text(
                            stringResource(R.string.search_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        )
                    }
                    items(stored.searches, key = { "past:$it" }) { term ->
                        PastSearch(
                            term,
                            onPick = {
                                focusManager.clearFocus()
                                viewModel.search(term)
                            },
                            onForget = { viewModel.forgetSearch(term) },
                        )
                    }
                }
                isFeedUrl(query) -> item(key = "feed") {
                    FeedCard(query, state.addingFeed, state.feedError, onAdd = { viewModel.addFeed(query) })
                }
                state.loading -> item(key = "loading") { LoadingState(stringResource(R.string.searching_podcasts)) }
                state.error != null -> item(key = "error") {
                    EmptyState(
                        icon = Icons.Outlined.CloudOff,
                        title = stringResource(R.string.search_failed),
                        body = state.error.orEmpty(),
                        modifier = Modifier.fillParentMaxHeight(),
                        action = {
                            Button(onClick = { viewModel.search(state.query) }) {
                                Text(stringResource(R.string.retry))
                            }
                        },
                    )
                }
                state.hasSearched && state.results.isEmpty() -> item(key = "none") {
                    EmptyState(
                        icon = Icons.Rounded.Search,
                        title = stringResource(R.string.no_results),
                        body = stringResource(R.string.no_results_body),
                        modifier = Modifier.fillParentMaxHeight(),
                    )
                }
                else -> items(state.results, key = { it.id }) { show ->
                    ShowRow(
                        show,
                        followed = show in followed,
                        onClick = {
                            viewModel.rememberSearch()
                            onOpen(Screen.Show(viewModel.openShow(show)))
                        },
                        onToggleFollow = { viewModel.toggleSubscription(show) },
                    )
                }
            }
        }
    }
}

/** The search pill as a text field, with Back at its start and a clear button at its end. */
@Composable
private fun SearchField(
    text: String,
    onChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.searchBar,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(56.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
            }
            TextField(
                value = text,
                onValueChange = onChange,
                placeholder = { Text(stringResource(R.string.search_podcasts)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = modifier.weight(1f),
            )
            if (text.isNotEmpty()) {
                IconButton(onClick = { onChange("") }, modifier = Modifier.padding(end = 4.dp)) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.clear_search))
                }
            }
        }
    }
}

/** An earlier search, with a cross to forget it. */
@Composable
private fun PastSearch(term: String, onPick: () -> Unit, onForget: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onPick).padding(start = 24.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(term, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = onForget) {
            Icon(
                Icons.Rounded.Close,
                stringResource(R.string.forget_search),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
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
    }
}
