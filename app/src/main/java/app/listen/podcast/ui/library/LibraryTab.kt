package app.listen.podcast.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.data.DownloadState
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.Screen
import app.listen.podcast.ui.components.MediaRow
import app.listen.podcast.ui.components.SectionHeader
import app.listen.podcast.ui.components.ShowRow
import app.listen.podcast.ui.components.rememberTabListState

/** The Library tab: downloads and history at the top, then every followed show. */
@Composable
fun LibraryTab(
    viewModel: PodcastViewModel,
    onOpen: (Screen) -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stored by viewModel.stored.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val shows = remember(stored.subscriptions) { stored.subscriptions.sortedBy { it.title.lowercase() } }
    val done = downloads.values.count { it.state == DownloadState.Completed }
    val pending = downloads.values.count {
        it.state == DownloadState.Queued || it.state == DownloadState.Downloading
    }

    LazyColumn(
        modifier.fillMaxSize(),
        state = rememberTabListState(),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        item(key = "downloads") {
            Shortcut(
                Icons.Rounded.DownloadForOffline,
                stringResource(R.string.downloads),
                listOfNotNull(
                    pluralStringResource(R.plurals.episodes_count, done, done),
                    if (pending > 0) stringResource(R.string.downloads_in_progress, pending) else null,
                ).joinToString(" · "),
                onClick = { onOpen(Screen.Downloads) },
            )
        }
        item(key = "history") {
            Shortcut(
                Icons.Rounded.History,
                stringResource(R.string.history),
                stringResource(R.string.history_body),
                onClick = { onOpen(Screen.History) },
            )
        }
        item(key = "shows") { SectionHeader(stringResource(R.string.your_shows)) }
        if (shows.isEmpty()) {
            item(key = "none") {
                Text(
                    stringResource(R.string.no_subscriptions_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp),
                )
                TextButton(onClick = onImport, modifier = Modifier.padding(horizontal = 20.dp)) {
                    Text(stringResource(R.string.settings_import))
                }
            }
        }
        items(shows, key = { it.id }) { show ->
            ShowRow(show, followed = true, onClick = { onOpen(Screen.Show(show.id)) }, onToggleFollow = null)
        }
    }
}

/** A library entry with an icon in a coloured square. */
@Composable
private fun Shortcut(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    MediaRow(
        title = title,
        subtitle = subtitle,
        onClick = onClick,
        artwork = {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        },
    )
}
