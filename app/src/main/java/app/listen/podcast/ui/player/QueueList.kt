package app.listen.podcast.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.listen.podcast.R
import app.listen.podcast.playback.QueueItem
import app.listen.podcast.ui.PodcastViewModel
import app.listen.podcast.ui.components.MediaRow
import app.listen.podcast.ui.components.PodcastArtwork

/** The queue while a row is being dragged: the order on screen runs ahead of the player's. */
private class QueueDrag(val list: LazyListState, start: List<QueueItem>) {
    var order by mutableStateOf(start)
    var draggedId by mutableStateOf<String?>(null)

    /** How far the dragged row is from the place it currently has in the list. */
    var offset by mutableFloatStateOf(0f)

    fun start(item: QueueItem) {
        draggedId = item.episodeId
        offset = 0f
    }

    fun move(by: Float) {
        offset += by
        val rows = list.layoutInfo.visibleItemsInfo
        val row = rows.firstOrNull { it.key == draggedId } ?: return
        val middle = (row.offset + offset + row.size / 2f).toInt()
        val over = rows.firstOrNull { it.key != draggedId && middle in it.offset until it.offset + it.size } ?: return
        val from = order.indexOfFirst { it.episodeId == draggedId }
        val to = order.indexOfFirst { it.episodeId == over.key }
        if (from < 0 || to < 0) return
        // The list would otherwise scroll along with its first row.
        if (from == list.firstVisibleItemIndex || to == list.firstVisibleItemIndex) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        offset += row.offset - over.offset
    }
}

/** The episodes up next. Tapping one plays it now, the cross takes it out and the handle moves it. */
@Composable
internal fun QueueList(viewModel: PodcastViewModel, upNext: List<QueueItem>) {
    val list = rememberLazyListState()
    val drag = remember { QueueDrag(list, upNext) }
    LaunchedEffect(upNext) { if (drag.draggedId == null) drag.order = upNext }
    val drop: () -> Unit = {
        val place = drag.order.indexOfFirst { it.episodeId == drag.draggedId }
        drag.draggedId = null
        drag.offset = 0f
        if (place >= 0) viewModel.moveInQueue(drag.order[place], place)
    }

    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text(
            stringResource(R.string.up_next),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        if (drag.order.isEmpty()) {
            Text(
                stringResource(R.string.queue_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
        LazyColumn(state = list) {
            items(drag.order, key = { it.episodeId }) { item ->
                val lifted = item.episodeId == drag.draggedId
                MediaRow(
                    title = item.title,
                    subtitle = item.show,
                    onClick = { viewModel.playFromQueue(item) },
                    artwork = { PodcastArtwork(item.artworkUrl, Modifier.size(56.dp)) },
                    modifier = if (lifted) {
                        Modifier.zIndex(1f).graphicsLayer { translationY = drag.offset }
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    } else {
                        Modifier.animateItem()
                    },
                ) {
                    IconButton(onClick = { viewModel.removeFromQueue(item) }) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.remove_from_queue))
                    }
                    DragHandle(
                        place = drag.order.indexOf(item),
                        last = drag.order.lastIndex,
                        onMove = { viewModel.moveInQueue(item, it) },
                        modifier = Modifier.pointerInput(item.episodeId) {
                            detectDragGestures(
                                onDragStart = { drag.start(item) },
                                onDragEnd = drop,
                                onDragCancel = drop,
                            ) { change, amount ->
                                change.consume()
                                drag.move(amount.y)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** The handle that drags a row. Screen readers get "Move up" and "Move down" instead. */
@Composable
private fun DragHandle(place: Int, last: Int, onMove: (Int) -> Unit, modifier: Modifier) {
    val label = stringResource(R.string.drag_to_reorder)
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    Box(
        modifier.size(48.dp).semantics {
            contentDescription = label
            customActions = listOfNotNull(
                if (place > 0) CustomAccessibilityAction(up) { onMove(place - 1); true } else null,
                if (place < last) CustomAccessibilityAction(down) { onMove(place + 1); true } else null,
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.DragHandle, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
