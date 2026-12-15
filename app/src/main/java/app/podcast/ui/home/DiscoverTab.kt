package app.podcast.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcast.R
import app.podcast.data.Podcast
import app.podcast.data.sameShow
import app.podcast.ui.PodcastViewModel
import app.podcast.ui.components.EmptyState
import app.podcast.ui.components.LoadingState
import app.podcast.ui.components.PodcastRow
import app.podcast.ui.components.SEGMENT_GAP
import app.podcast.ui.components.SectionHeader
import app.podcast.ui.components.segmentShape

private val TOPICS = listOf(
    "News", "True Crime", "Comedy", "Technology", "Business", "Science", "History",
    "Health & Fitness", "Society & Culture", "Sports", "Arts", "Kids & Family",
    "Education", "TV & Film", "Music", "Leisure",
)

/** Discovery: ranked top shows and topic search in the same grouped-card style as Clock. */
@Composable
fun DiscoverTab(
    viewModel: PodcastViewModel,
    contentPadding: PaddingValues,
    onOpenPodcast: (Podcast) -> Unit,
) {
    val state by viewModel.discover.collectAsStateWithLifecycle()
    val stored by viewModel.stored.collectAsStateWithLifecycle()

    Column(
        Modifier.fillMaxSize().padding(contentPadding).verticalScroll(rememberScrollState()),
    ) {
        SectionHeader(stringResource(R.string.browse_topics))
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "top") {
                TopicChip(
                    label = stringResource(R.string.top_shows),
                    selected = state.topic == null,
                    onClick = { viewModel.loadDiscover(null) },
                )
            }
            items(TOPICS, key = { it }) { topic ->
                TopicChip(
                    label = topic,
                    selected = state.topic == topic,
                    onClick = { viewModel.loadDiscover(topic) },
                )
            }
        }

        val topic = state.topic
        SectionHeader(
            if (topic == null) {
                stringResource(R.string.top_shows)
            } else {
                stringResource(R.string.top_in_topic, topic)
            },
        )

        when {
            state.loading && state.shows.isEmpty() -> LoadingState(stringResource(R.string.loading_shows))

            state.error != null && state.shows.isEmpty() -> EmptyState(
                icon = Icons.Outlined.CloudOff,
                title = stringResource(R.string.could_not_load_shows),
                body = state.error.orEmpty(),
                action = {
                    Button(onClick = { viewModel.loadDiscover(state.topic) }) {
                        Text(stringResource(R.string.retry))
                    }
                },
            )

            state.shows.isEmpty() -> EmptyState(
                icon = Icons.Rounded.Search,
                title = stringResource(R.string.no_shows_found),
                body = stringResource(R.string.no_shows_found_body),
                action = {
                    Button(onClick = { viewModel.loadDiscover(state.topic) }) {
                        Text(stringResource(R.string.retry))
                    }
                },
            )

            else -> Column(Modifier.padding(horizontal = 16.dp)) {
                if (state.loading) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                state.shows.forEachIndexed { index, podcast ->
                    if (index > 0) Spacer(Modifier.height(SEGMENT_GAP))
                    PodcastRow(
                        podcast = podcast,
                        subscribed = stored.subscriptions.any { it.sameShow(podcast) },
                        shape = segmentShape(index, state.shows.size),
                        onClick = { onOpenPodcast(podcast) },
                        onToggleSubscribe = { viewModel.toggleSubscription(podcast) },
                    )
                }
                if (state.error != null) {
                    Text(
                        state.error.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                    )
                }
                Spacer(Modifier.height(96.dp))
            }
        }
    }
}

@Composable
private fun TopicChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceBright
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}
