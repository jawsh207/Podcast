package app.listen.podcast.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.first

/** How often the open tab has been tapped again; each tap sends its list back to the top. */
val LocalTabTaps = compositionLocalOf { 0 }

/** A list position that returns to the top when the list's tab is tapped again. */
@Composable
fun rememberTabListState(): LazyListState {
    val state = rememberLazyListState()
    val taps = LocalTabTaps.current
    val first = remember { taps }
    LaunchedEffect(taps) {
        if (taps == first) return@LaunchedEffect
        // Jump most of the way from far down, so the glide stays short.
        if (state.firstVisibleItemIndex > 12) state.scrollToItem(6)
        state.animateScrollToItem(0)
    }
    return state
}

/**
 * Keeps a list at its start when a new first item arrives. Lists hold on to the item that was first,
 * so the new one would otherwise sit just out of sight. Anyone who has scrolled stays where they are.
 *
 * @param first the key of the list's first item.
 */
@Composable
fun StayAtStart(state: LazyListState, first: Any?) {
    val known = remember { arrayOf(first) }
    SideEffect {
        if (known[0] == first) return@SideEffect
        known[0] = first
        if (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) {
            state.requestScrollToItem(0)
        }
    }
}
