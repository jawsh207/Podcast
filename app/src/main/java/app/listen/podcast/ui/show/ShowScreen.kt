package app.listen.podcast.ui.show

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.data.Episode
import app.listen.podcast.data.FeedParser
import app.listen.podcast.data.Podcast
import app.listen.podcast.data.ShowSettings
import app.listen.podcast.data.subscribed
import app.listen.podcast.ui.OlderEpisodes
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.Screen
import app.listen.podcast.ui.components.EmptyState
import app.listen.podcast.ui.components.EpisodeRow
import app.listen.podcast.ui.components.ErrorBanner
import app.listen.podcast.ui.components.LoadingState
import app.listen.podcast.ui.components.Page
import app.listen.podcast.ui.components.PodcastArtwork
import app.listen.podcast.ui.components.SectionHeader

/**
 * A show's page: its title in the collapsing bar, then artwork, a follow button, its description
 * and its episodes. Saved episodes show at once while the feed is checked for new ones.
 */
@Composable
fun ShowScreen(
    viewModel: PodcastViewModel,
    id: String,
    onBack: () -> Unit,
    onOpen: (Screen) -> Unit,
    miniPlayer: @Composable () -> Unit,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val ready by viewModel.ready.collectAsStateWithLifecycle()
    val opened by viewModel.opened.collectAsStateWithLifecycle()
    val loads by viewModel.shows.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val subscription = stored.subscriptions.firstOrNull { it.id == id }
    val podcast = subscription ?: stored.podcastCache[id] ?: opened[id]
    val kept = stored.episodesByPodcast[id].orEmpty()
    val allOlder by viewModel.older.collectAsStateWithLifecycle()
    val older = allOlder?.takeIf { it.showId == id }
    val episodes = remember(kept, older) { withOlder(kept, older?.episodes.orEmpty()) }
    val load = loads[id]
    var tuning by rememberSaveable { mutableStateOf(false) }
    // Opened from a card, the show is loading already; opened any other way, start now.
    LaunchedEffect(id, ready) { if (ready && viewModel.shows.value[id] == null) viewModel.refreshShow(id) }

    Page(
        title = podcast?.title.orEmpty(),
        onBack = onBack,
        miniPlayer = miniPlayer,
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = load?.loading == true && episodes.isNotEmpty(),
            onRefresh = { viewModel.refreshShow(id) },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                if (podcast != null) {
                    item(key = "header") {
                        ShowHeader(
                            podcast,
                            followed = subscription != null,
                            downloads = stored.settings.autoDownloadAll || id in stored.autoDownload,
                            onToggleFollow = { viewModel.toggleSubscription(podcast) },
                            onToggleDownloads = { viewModel.toggleAutoDownload(podcast.copy(id = id)) },
                            tuned = id in stored.showSettings,
                            onTune = { tuning = true },
                        )
                    }
                }
                load?.error?.let { error ->
                    item(key = "error") {
                        ErrorBanner(
                            error,
                            onRetry = { viewModel.refreshShow(id) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                when {
                    episodes.isNotEmpty() -> {
                        item(key = "count") {
                            SectionHeader(pluralStringResource(R.plurals.episodes_count, episodes.size, episodes.size))
                        }
                        items(episodes, key = { "episode:${it.id}" }) { episode ->
                            EpisodeRow(
                                viewModel,
                                episode,
                                stored,
                                downloads[episode.id],
                                player,
                                onOpen,
                                showName = false,
                            )
                        }
                        if (podcast != null && kept.size >= FeedParser.USUAL_EPISODES) {
                            item(key = "older") { OlderButton(older) { viewModel.loadOlder(podcast.copy(id = id)) } }
                        }
                    }
                    load == null || load.loading -> item(key = "loading") {
                        LoadingState(stringResource(R.string.loading_episodes))
                    }
                    load.error == null -> item(key = "none") {
                        EmptyState(
                            Icons.Outlined.CloudOff,
                            stringResource(R.string.no_episodes),
                            stringResource(R.string.no_episodes_body),
                        )
                    }
                }
            }
        }
    }
    if (tuning) {
        ShowSettingsSheet(
            show = stored.showSettings[id] ?: ShowSettings(),
            usualSpeed = stored.settings.speed,
            onChange = { viewModel.setShowSettings(id, it) },
            onDismiss = { tuning = false },
        )
    }
}

/** The kept episodes with the older ones after them, each once. */
private fun withOlder(kept: List<Episode>, older: List<Episode>): List<Episode> {
    if (older.isEmpty()) return kept
    val known = kept.map { it.id }.toSet()
    return (kept + older.filter { it.id !in known }).sortedByDescending { it.publishedAt }
}

/** Fetches the episodes before the ones that are kept, and goes away once they're here. */
@Composable
private fun OlderButton(older: OlderEpisodes?, onLoad: () -> Unit) {
    when {
        older == null -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            FilledTonalButton(onClick = onLoad) { Text(stringResource(R.string.older_episodes)) }
        }
        older.loading -> LoadingState(stringResource(R.string.loading_episodes))
        older.error != null -> ErrorBanner(older.error, onRetry = onLoad, modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun ShowHeader(
    podcast: Podcast,
    followed: Boolean,
    downloads: Boolean,
    onToggleFollow: () -> Unit,
    onToggleDownloads: () -> Unit,
    tuned: Boolean,
    onTune: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PodcastArtwork(podcast.artworkUrl, Modifier.size(220.dp), corner = 24.dp, iconSize = 72.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            listOf(podcast.author, podcast.category).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        if (followed) {
            FilledTonalButton(onClick = onToggleFollow) { FollowLabel(Icons.Rounded.Check, R.string.subscribed) }
        } else {
            Button(onClick = onToggleFollow) { FollowLabel(Icons.Rounded.Add, R.string.subscribe) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            if (followed) {
                FilterChip(
                    selected = downloads,
                    onClick = onToggleDownloads,
                    label = { Text(stringResource(R.string.auto_download)) },
                    leadingIcon = {
                        Icon(if (downloads) Icons.Rounded.DownloadDone else Icons.Rounded.Download, null, Modifier.size(18.dp))
                    },
                )
            }
            FilterChip(
                selected = tuned,
                onClick = onTune,
                label = { Text(stringResource(R.string.show_playback)) },
                leadingIcon = { Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp)) },
            )
        }
        if (podcast.description.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            ExpandableText(podcast.description)
        }
    }
}

@Composable
private fun FollowLabel(icon: ImageVector, @StringRes label: Int) {
    Icon(icon, null, Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
    Text(stringResource(label))
}

/** A few lines of a long text; tapping it shows the rest. */
@Composable
private fun ExpandableText(text: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (expanded) Int.MAX_VALUE else 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { expanded = !expanded }
            .padding(8.dp),
    )
}
