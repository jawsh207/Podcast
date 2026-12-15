package app.podcast.ui.subscriptions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Subscriptions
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
import app.podcast.data.Podcast
import app.podcast.ui.PodcastViewModel
import app.podcast.ui.components.EmptyState
import app.podcast.ui.components.LoadingState
import app.podcast.ui.components.PodcastRow
import app.podcast.ui.components.SEGMENT_GAP
import app.podcast.ui.components.SectionHeader
import app.podcast.ui.components.segmentShape

/** Every subscribed show in one grouped list. */
@Composable
fun SubscriptionsTab(
    viewModel: PodcastViewModel,
    contentPadding: PaddingValues,
    onOpenPodcast: (Podcast) -> Unit,
    onFindPodcasts: () -> Unit,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshingSubscriptions.collectAsStateWithLifecycle()
    val podcasts = remember(stored.subscriptions) {
        stored.subscriptions.sortedBy { it.title.lowercase() }
    }

    Column(
        Modifier.fillMaxSize().padding(contentPadding).verticalScroll(rememberScrollState()),
    ) {
        SectionHeader(stringResource(R.string.tab_subscriptions))
        when {
            refreshing && podcasts.isEmpty() -> LoadingState(stringResource(R.string.loading_your_episodes))

            podcasts.isEmpty() -> EmptyState(
                icon = Icons.Outlined.Subscriptions,
                title = stringResource(R.string.no_subscriptions),
                body = stringResource(R.string.no_subscriptions_body),
                action = {
                    Button(onClick = onFindPodcasts) { Text(stringResource(R.string.find_podcasts)) }
                },
            )

            else -> {
                Text(
                    if (refreshing) {
                        stringResource(R.string.refreshing)
                    } else {
                        pluralStringResource(R.plurals.shows_count, podcasts.size, podcasts.size)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 32.dp, bottom = 12.dp),
                )
                Column(Modifier.padding(horizontal = 16.dp)) {
                    podcasts.forEachIndexed { index, podcast ->
                        if (index > 0) Spacer(Modifier.height(SEGMENT_GAP))
                        PodcastRow(
                            podcast = podcast,
                            subscribed = true,
                            shape = segmentShape(index, podcasts.size),
                            onClick = { onOpenPodcast(podcast) },
                            onToggleSubscribe = {},
                            showSubscribeAction = false,
                            subtitleOverride = podcast.author.ifBlank { podcast.category },
                        )
                    }
                    Spacer(Modifier.height(96.dp))
                }
            }
        }
    }
}
