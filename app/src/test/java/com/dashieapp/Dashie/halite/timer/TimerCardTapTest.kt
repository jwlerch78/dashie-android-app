package com.dashieapp.Dashie.halite.timer

import android.app.Activity
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The running timer card's two shapes and the gestures that move between them (board row 63,
 * rulings 1 and 2).
 *
 * 🔴 **Why the tap leg is not optional.** Option C's floating pill carries **no expand icon** — the
 * design's words are *"a tap anywhere on the pill opens it, so it carries no icon"*. So the
 * tap-without-drag branch in `TimerCard.dispatchTouchEvent` is not a convenience, it is the pill's
 * only route back to the full card. And the app minimizes timers **on its own at three**
 * (`TimerOverlayManager` line ~91), so losing that branch strands a timer a user never chose to
 * minimize. Nothing in the layout can fail loudly if it goes; only this can.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TimerCardTapTest {

    private lateinit var activity: Activity
    private lateinit var container: ViewGroup

    private var expandedId: String? = null
    private var pausedId: String? = null
    private var cancelledId: String? = null
    private var movedId: String? = null

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).create().get()
        container = FrameLayout(activity)
        expandedId = null
        pausedId = null
        cancelledId = null
        movedId = null
    }

    private fun timer(minimized: Boolean, state: TimerState = TimerState.RUNNING) = TimerData(
        id = "t-1",
        slot = 2,
        label = "Timer 2 (5 min)",
        description = "Pasta",
        durationSeconds = 300,
        remainingSeconds = 120,
        state = state,
        isMinimized = minimized,
        createdAt = 0L,
        deviceId = "dev"
    )

    private fun card(data: TimerData) = TimerCard(
        activity,
        container,
        data,
        onPositionChanged = { id, _, _ -> movedId = id },
        onPauseResume = { pausedId = it },
        onCancel = { cancelledId = it },
        onMinimizeExpand = { expandedId = it }
    ).also { container.addView(it) }

    /** DOWN then UP at the same point — under the 10 px threshold, so never a drag. */
    private fun tap(card: TimerCard, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        card.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        card.dispatchTouchEvent(MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x, y, 0))
    }

    @Test
    fun `tapping the floating pill expands it`() {
        val c = card(timer(minimized = true))
        tap(c, 60f, 20f)
        assertEquals("a tap on the pill must be the way back to the full card", "t-1", expandedId)
    }

    /**
     * The discriminator for the leg above: the pill must have nothing to tap ON, or the expand
     * could be coming from a child click listener rather than the gesture branch.
     */
    @Test
    fun `the floating pill carries no controls`() {
        val c = card(timer(minimized = true))
        assertTrue("option C is icon-free by design", c.controls.isEmpty())
    }

    /**
     * ⚠️ A DRAG must not expand. Moving a pill across the dashboard is the other thing a finger
     * does to it, and the two gestures start identically — a tap branch that fires on every
     * ACTION_UP would reopen the card every time someone repositions it.
     */
    @Test
    fun `dragging the floating pill repositions it without expanding`() {
        val c = card(timer(minimized = true))
        val t = SystemClock.uptimeMillis()
        c.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 60f, 20f, 0))
        c.dispatchTouchEvent(MotionEvent.obtain(t, t + 20, MotionEvent.ACTION_MOVE, 160f, 90f, 0))
        c.dispatchTouchEvent(MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, 160f, 90f, 0))

        assertEquals("a drag must save the new position", "t-1", movedId)
        assertNull("a drag is not a tap", expandedId)
    }

    /**
     * The expanded card's body is NOT a toggle. Its minimize lives in the row of three; a tap on
     * the time or the name is an accident and must do nothing.
     */
    @Test
    fun `tapping the expanded card body does nothing`() {
        val c = card(timer(minimized = false))
        tap(c, 40f, 30f)
        assertNull(expandedId)
        assertNull(pausedId)
        assertNull(cancelledId)
    }

    /** Ruling 1: three controls, side by side, on the card itself. */
    @Test
    fun `the expanded card offers exactly three controls`() {
        val c = card(timer(minimized = false))
        assertEquals(3, c.controls.size)
    }

    /**
     * Pause ⇄ Resume is a LABEL change, not only an icon swap. A labeled control that keeps saying
     * "Pause" while the timer is paused is worse than an unlabeled one.
     */
    @Test
    fun `the pause control says Resume while paused`() {
        val c = card(timer(minimized = false, state = TimerState.PAUSED))
        val pause = c.findViewById<TextView>(R.id.timer_pause_resume)
        assertEquals("Resume", pause.text.toString())

        c.updateTimer(timer(minimized = false, state = TimerState.RUNNING))
        assertEquals("Pause", pause.text.toString())
    }

    /**
     * The bar DRAINS: full at the start, empty at zero. 120 s left of 300 s is 40% remaining.
     *
     * 🔴 THIS LEG WAS INVERTED ON 2026-09-23, and by whom matters. It asserted 60 — elapsed over
     * duration — because that is the direction the design artifact's specimen animated, and I
     * built to the specimen. John looked at it on the device: *"the timer bar should be a
     * countdown, not a count up. The orange bar starts full and goes down."* A timer drains.
     *
     * ⚠️ The source method was RENAMED (`getProgress()` → `remainingPercent()`) rather than
     * quietly inverted. "Progress" reads equally well as "how far along" and "how much is left",
     * so neither the call site nor this test was wrong on its face — which is exactly how it
     * shipped backwards. A name that can only mean one thing cannot be inverted by accident.
     */
    @Test
    fun `the progress bar counts DOWN — it shows what is left`() {
        val c = card(timer(minimized = false))
        val bar = c.findViewById<android.widget.ProgressBar>(R.id.timer_progress)
        assertEquals("120s left of 300s is 40% remaining, not 60% done", 40, bar.progress)
    }

    /** Both shapes name the timer. The pill existed for years showing only a number and a time. */
    @Test
    fun `both shapes show the timer's name`() {
        val expanded = card(timer(minimized = false))
        assertTrue(
            expanded.findViewById<TextView>(R.id.timer_label).text.toString().startsWith("PASTA")
        )

        container.removeAllViews()
        val pill = card(timer(minimized = true))
        assertEquals("PASTA", pill.findViewById<TextView>(R.id.timer_label_float).text.toString())
    }
}
