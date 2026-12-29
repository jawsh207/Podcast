package app.listen.podcast.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Let go moving at least this fast (pixels a second), a page being pulled up goes the way it was thrown. */
private const val FLING = 1000f

/** Let go moving down faster than this, a full-size page closes however far it got. */
private const val THROWN_DOWN = 2000f

/**
 * Whether a page being pulled up out of the mini player opens when let go: thrown upwards, or
 * more than [far] pixels up (half way, if the whole way is shorter than twice that) and not
 * thrown back down. [offset] is how far it still is from open, of [height]; [velocity] is
 * negative upwards.
 */
fun opensWhenLetGo(offset: Float, height: Float, far: Float, velocity: Float): Boolean = when {
    velocity <= -FLING -> true
    velocity >= FLING -> false
    else -> height - offset > minOf(far, height / 2)
}

/**
 * Now playing on its way between full size and the mini player: dragged down
 * ([drag], [release], [collapse]), or pulled up out of the mini player ([startOpening], [drag],
 * [releaseOpening]). It moves and shrinks itself by [offset], over the screen it was
 * opened from, which the app frame keeps drawn.
 *
 * The page never stays part way: whatever interrupts a movement (a finger catching it, a tap, a
 * new page) either takes it over or puts it right, so the mini player can always be opened
 * again. Used from the main thread only.
 */
@Stable
class ScreenPull(private val scope: CoroutineScope) {
    /** How far down the page is, in pixels: 0 is full size, [height] is the mini player. */
    var offset by mutableFloatStateOf(0f)
        private set

    /**
     * How far the page travels to close, set by the frame: down to the mini player's artwork, or
     * off the screen when there's no mini player.
     */
    var height = 0f

    /** True while a let-go page finishes leaving, so the frame closes it without another animation. */
    var closing by mutableStateOf(false)
        private set

    /** True while a page is pulled up out of the mini player, so the frame opens it without another animation. */
    var opening by mutableStateOf(false)
        private set

    /** The movement under way after letting go, if any. */
    private var settling: Job? = null

    /** Stops any movement where it is, for something else to take over. */
    private fun hold() {
        settling?.cancel()
        settling = null
        closing = false
    }

    /** Puts everything back for a page that opens at full size. */
    fun reset() {
        hold()
        opening = false
        offset = 0f
    }

    /** Moves the page by [amount] pixels, catching it if it was moving by itself. */
    fun drag(amount: Float) {
        hold()
        offset = (offset + amount).coerceIn(0f, height.coerceAtLeast(0f))
    }

    /** Starts pulling a page up: puts it in the mini player's place, where [open] opens it. */
    fun startOpening(open: () -> Unit) {
        hold()
        opening = true
        offset = height
        open()
    }

    /**
     * Lets go of a page dragged down at [velocity]: thrown down, or a quarter of the way there, it
     * closes; otherwise it springs back up.
     */
    fun release(velocity: Float, onClose: () -> Unit) {
        if (offset > height / 4 || velocity > THROWN_DOWN) collapse(onClose) else expand()
    }

    /** Lets go of a page pulled up at [velocity] ([opensWhenLetGo]): it opens, or goes back and closes. */
    fun releaseOpening(far: Float, velocity: Float, onClose: () -> Unit) {
        if (opensWhenLetGo(offset, height, far, velocity)) expand() else collapse(onClose)
    }

    /** Brings the page to full size from wherever it is, even if it was closing. */
    fun expand() {
        hold()
        settling = scope.launch {
            moveTo(0f, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium))
            opening = false
        }
    }

    /** Shrinks the page the rest of the way into the mini player, then [onClose] closes it. */
    fun collapse(onClose: () -> Unit) {
        if (closing) return
        hold()
        closing = true
        settling = scope.launch {
            moveTo(height, spring(stiffness = Spring.StiffnessMediumLow))
            onClose()
            // Wait for the closed page to leave before the next one starts at the top. A page
            // opened sooner puts this right itself (reset, startOpening).
            delay(250)
            offset = 0f
            opening = false
            closing = false
        }
    }

    private suspend fun moveTo(target: Float, spec: SpringSpec<Float>) =
        // A bouncy spring overshoots; the page doesn't go above the top.
        animate(offset, target, animationSpec = spec) { value, _ -> offset = value.coerceAtLeast(0f) }
}
