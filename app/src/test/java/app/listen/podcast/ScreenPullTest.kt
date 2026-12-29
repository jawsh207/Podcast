package app.listen.podcast

import androidx.compose.runtime.MonotonicFrameClock
import app.listen.podcast.ui.ScreenPull
import app.listen.podcast.ui.opensWhenLetGo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPullTest {
    /** Frames 16 ms apart, as fast as they're asked for. */
    private class Frames : MonotonicFrameClock {
        private var now = 0L
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            yield()
            now += 16_000_000
            return onFrame(now)
        }
    }

    /** Runs [test] with a pull 1000 pixels tall. */
    private fun pulling(test: suspend CoroutineScope.(ScreenPull) -> Unit) = runBlocking {
        val scope = this + Frames()
        test(ScreenPull(scope).apply { height = 1000f })
    }

    /** Lets a movement get going without finishing. */
    private suspend fun aFewFrames() = repeat(6) { yield() }

    @Test fun pulledFarEnoughCloses() = pulling { pull ->
        var closed = 0
        pull.drag(300f)
        pull.release(0f) { closed++ }
        delay(600)
        assertEquals(1, closed)
        assertEquals(0f, pull.offset)
        assertFalse(pull.closing)
    }

    @Test fun caughtWhileShrinkingStillFinishes() = pulling { pull ->
        var closed = 0
        pull.collapse { closed++ }
        aFewFrames()
        assertTrue(pull.closing && pull.offset > 0f)
        // A finger catches it, and lets go again further down.
        pull.drag(5f)
        assertFalse(pull.closing)
        pull.drag(400f)
        pull.release(0f) { closed++ }
        delay(600)
        assertEquals(1, closed)
        assertFalse(pull.closing)
        assertEquals(0f, pull.offset)
    }

    @Test fun tappedWhileShrinkingComesBack() = pulling { pull ->
        var closed = 0
        pull.collapse { closed++ }
        aFewFrames()
        pull.expand()
        delay(600)
        assertEquals(0, closed)
        assertEquals(0f, pull.offset)
        assertFalse(pull.closing)
    }

    @Test fun openedAgainStraightAfterClosing() = pulling { pull ->
        pull.collapse {}
        while (pull.offset < 999f) yield()
        pull.startOpening {}
        assertTrue(pull.opening)
        assertFalse(pull.closing)
        // The last closing's tidying up doesn't move the new page.
        pull.drag(-200f)
        delay(400)
        assertEquals(800f, pull.offset)
        pull.releaseOpening(100f, 0f) { error("closed") }
        delay(400)
        assertEquals(0f, pull.offset)
        assertFalse(pull.opening)
    }

    @Test fun pulledUpTooLittleGoesBack() = pulling { pull ->
        var opened = 0
        var closed = 0
        pull.startOpening { opened++ }
        assertEquals(1000f, pull.offset)
        pull.drag(-50f)
        pull.releaseOpening(100f, 0f) { closed++ }
        delay(600)
        assertEquals(1, opened)
        assertEquals(1, closed)
        assertFalse(pull.opening || pull.closing)
        assertEquals(0f, pull.offset)
    }

    @Test fun whichWayItGoes() {
        assertTrue(opensWhenLetGo(offset = 850f, height = 1000f, far = 100f, velocity = 0f))
        assertFalse(opensWhenLetGo(offset = 950f, height = 1000f, far = 100f, velocity = 0f))
        assertTrue(opensWhenLetGo(offset = 990f, height = 1000f, far = 100f, velocity = -2000f))
        assertFalse(opensWhenLetGo(offset = 300f, height = 1000f, far = 100f, velocity = 2000f))
        assertTrue(opensWhenLetGo(offset = 60f, height = 150f, far = 100f, velocity = 0f))
    }
}
