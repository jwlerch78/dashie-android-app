package com.dashieapp.Dashie.halite.theming.overlay

import android.os.Handler
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The sequencer's timing against the REAL Halloween sequence, on a paused Robolectric main looper.
 * Halloween: spider 10 s (static) · blank 12 · ghost-floating slot 8 / movement 8 · blank 12 ·
 * witch slot 9 / movement 9 · blank 12 · ghosts-circle 7 · blank 12 · hat 6/6 · blank 12 · bat slot 6 / movement 3 · blank 12.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeOverlaySequencerTest {

    private val payload = ThemeOverlayPayload.parse(
        javaClass.classLoader!!.getResource("theme-overlay/halloween.json")!!.readText()
    )!!
    private val looper = shadowOf(Looper.getMainLooper())
    private val events = mutableListOf<String>()

    private fun sequencer(loaded: (String) -> Boolean = { true }, canShow: () -> Boolean = { true }) =
        ThemeOverlaySequencer(
            payload, Handler(Looper.getMainLooper()), loaded, canShow,
            show = { el -> events += "show ${el.id}"; ThemeOverlaySequencer.Shown { events += "hide ${el.id}" } },
            onPauseChanged = { events += if (it) "paused" else "resumed" }
        )

    private fun advance(seconds: Double) = looper.idleFor(Duration.ofMillis((seconds * 1000).toLong()))

    @Test fun walksInOrderWithSlotAndBlankTiming() {
        sequencer().start()
        assertEquals(listOf("show spider-walk-1"), events)
        advance(9.9); assertEquals(1, events.size)                 // spider's 10 s slot not over
        advance(0.2); assertEquals("hide spider-walk-1", events.last())
        advance(11.8); assertEquals(2, events.size)                // t=21.9: still inside the blank (10 → 22)
        advance(0.2); assertEquals("show ghost-floating", events.last())
    }

    /** max(slot, movement): a mover always finishes its travel before its turn ends. */
    @Test fun aShowLastsTheLongerOfSlotAndMovement() {
        sequencer().start()
        advance(10.0 + 12 + 8 + 12 + 9 + 12 + 7 + 12 + 6 + 12 + 0.01)
        assertEquals("show bat-drop-1", events.last())
        advance(5.9); assertEquals("show bat-drop-1", events.last())   // slot 6 > movement 3 → 6 s
        advance(0.2); assertEquals("hide bat-drop-1", events.last())
    }

    /** JS rule: an element not loaded yet is skipped after 100 ms, not waited for. */
    @Test fun anUnloadedElementIsSkippedAfterAHundredMs() {
        sequencer(loaded = { it != "spider-walk-1" }).start()
        assertEquals(emptyList<String>(), events)
        advance(0.11 + 12 + 0.01)                                   // skip, then the 12 s blank
        assertEquals(listOf("show ghost-floating"), events)
    }

    /** Dark / modal / not-full: nothing shown, a single paused marker, and it resumes on its own. */
    @Test fun pausesWhileItCannotShowAndResumes() {
        var allowed = false
        sequencer(canShow = { allowed }).start()
        advance(60.0)
        assertEquals(listOf("paused"), events)
        allowed = true
        advance(60.0)
        assertEquals("resumed", events[1])
        assertEquals(true, events.drop(2).first().startsWith("show "))
    }

    /** CONTROL for every timing leg above: stop() removes what is up and nothing fires afterwards. */
    @Test fun stopHidesAndSilencesEverything() {
        val s = sequencer()
        s.start()
        s.stop()
        assertEquals(listOf("show spider-walk-1", "hide spider-walk-1"), events)
        advance(600.0)
        assertEquals(2, events.size)
    }
}
