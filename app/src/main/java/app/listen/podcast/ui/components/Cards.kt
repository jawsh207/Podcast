package app.listen.podcast.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.listen.podcast.R
import app.listen.podcast.data.Podcast
import coil3.compose.AsyncImage

/** A show or episode image with a soft placeholder. A missing image keeps the podcast glyph. */
@Composable
fun PodcastArtwork(
    url: String,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    iconSize: Dp = 24.dp,
) {
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Podcasts,
            null,
            Modifier.size(iconSize),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        )
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/** Width of the artwork on a shelf card. */
private val CARD_ARTWORK = 136.dp

/** One card on a sideways shelf: artwork, a title and a line under it, and optional progress. */
@Composable
fun ShelfCard(
    artworkUrl: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    progress: Float? = null,
) {
    Column(
        Modifier.width(CARD_ARTWORK + 16.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        PodcastArtwork(artworkUrl, Modifier.size(CARD_ARTWORK), corner = 16.dp, iconSize = 48.dp)
        if (progress != null) {
            Spacer(Modifier.height(6.dp))
            ProgressLine(progress)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = if (subtitle.isBlank()) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A sideways row of shows. */
@Composable
fun ShowShelf(shows: List<Podcast>, onOpen: (Podcast) -> Unit) {
    val list = rememberLazyListState()
    StayAtStart(list, shows.firstOrNull()?.id)
    LazyRow(state = list, contentPadding = PaddingValues(horizontal = 16.dp)) {
        items(shows, key = { it.id }) { show ->
            ShelfCard(show.artworkUrl, show.title, show.author, onClick = { onOpen(show) })
        }
    }
}

/** A section heading with a "Show all" button at its end. */
@Composable
fun ShelfHeader(title: String, onShowAll: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionHeader(title, Modifier.weight(1f))
        if (onShowAll != null) {
            TextButton(onClick = onShowAll, modifier = Modifier.padding(top = 12.dp)) {
                Text(stringResource(R.string.show_all))
            }
        }
    }
}

/** A thin rounded progress line used on episode rows and cards. */
@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        progress = { fraction },
        modifier = modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
    )
}
