package app.listen.podcast.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.listen.podcast.R
import app.listen.podcast.data.Chapter
import app.listen.podcast.data.formatClock
import app.listen.podcast.data.indexAt
import app.listen.podcast.ui.PodcastViewModel

/** The number of the chapter that's playing, or -1. It only changes when another one starts. */
@Composable
private fun rememberCurrentChapter(viewModel: PodcastViewModel, chapters: List<Chapter>): Int {
    val position = viewModel.position.collectAsStateWithLifecycle()
    val index by remember(chapters, position) { derivedStateOf { chapters.indexAt(position.value.positionMs) } }
    return index
}

/** The name of the chapter that's playing; tapping it shows them all. */
@Composable
internal fun ChapterButton(viewModel: PodcastViewModel, chapters: List<Chapter>, onOpen: () -> Unit) {
    val current = chapters.getOrNull(rememberCurrentChapter(viewModel, chapters))
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpen).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.AutoMirrored.Rounded.FormatListBulleted,
            stringResource(R.string.chapters),
            Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            current?.title ?: stringResource(R.string.chapters),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Every chapter with its time. Tapping one jumps there. */
@Composable
internal fun ChapterList(viewModel: PodcastViewModel, chapters: List<Chapter>) {
    val current = rememberCurrentChapter(viewModel, chapters)
    val list = rememberLazyListState()
    LaunchedEffect(chapters) { if (current > 2) list.scrollToItem(current - 2) }
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text(
            stringResource(R.string.chapters),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        LazyColumn(state = list) {
            itemsIndexed(chapters) { index, chapter ->
                val color = if (index == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                Row(
                    Modifier.fillMaxWidth().clickable { viewModel.seekTo(chapter.startMs) }
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        chapter.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = color,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(
                        formatClock(chapter.startMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
