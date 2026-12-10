package com.dashieapp.Dashie.halite.overlay

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

/**
 * The centre-stage arbitration, board row 63.
 *
 * 🔴 **These legs are a REGRESSION FENCE around behaviour that already shipped.** The queue, the
 * alarm preemption, the front-re-queue and the demote timeout were all working inside
 * `ScheduledActionExecutor`; this suite exists because that policy was lifted into
 * [CenterStageHost] so the timer alarm could use it instead of growing a second copy. A refactor
 * of working code is exactly where a silent behaviour change hides — an extra chime, a card that
 * never comes back, a queue that stalls — so each rule gets a leg of its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CenterStageHostTest {

    private lateinit var container: ViewGroup
    private lateinit var host: CenterStageHost

    @Before
    fun setUp() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        container = FrameLayout(activity)
        host = CenterStageHost { container }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** A recording card. `presentedCount`/`replayedCount` are what prove sound would not double. */
    private class FakeCard(
        override val isAlarm: Boolean = false,
        override val demoteAfterMs: Long? = null,
        val name: String = "card",
        private val buildsView: Boolean = true,
    ) : StageCard {
        var presentedCount = 0
        var replayedCount = 0
        var dismissedCount = 0
        var demotedCount = 0
        var lastQueueDepth = -1
        var view: View? = null

        override fun createView(container: ViewGroup, onDismiss: () -> Unit): View? {
            if (!buildsView) return null
            return View(container.context).also { view = it }
        }
        override fun onPresented(replayed: Boolean) {
            presentedCount++
            if (replayed) replayedCount++
        }
        override fun onQueueDepthChanged(waiting: Int) { lastQueueDepth = waiting }
        override fun onDemoted() { demotedCount++ }
        override fun onDismissed() { dismissedCount++ }
        override fun toString() = name
    }

    @Test
    fun `the first card takes the stage`() {
        val a = FakeCard(name = "a")
        host.offer(a); idle()
        assertEquals(1, a.presentedCount)
        assertEquals(0, a.replayedCount)
        assertTrue(host.isBusy())
        assertSame(container, a.view?.parent)
    }

    @Test
    fun `a second card WAITS and the visible one is told how many`() {
        val a = FakeCard(name = "a")
        val b = FakeCard(name = "b")
        host.offer(a); idle()
        host.offer(b); idle()

        assertEquals("b must not draw while a holds the stage", 0, b.presentedCount)
        assertEquals("a needs the depth to render its +N more badge", 1, a.lastQueueDepth)
    }

    @Test
    fun `dismissing reveals the next card`() {
        val a = FakeCard(name = "a")
        val b = FakeCard(name = "b")
        host.offer(a); idle()
        host.offer(b); idle()

        host.advance(); idle()

        assertEquals(1, a.dismissedCount)
        assertEquals(1, b.presentedCount)
    }

    @Test
    fun `🔒 AN ALARM PREEMPTS A QUIET CARD, AND THE BUMPED CARD COMES BACK`() {
        // The rule with the most ways to go quietly wrong: bump to the BACK and a user with three
        // reminders never sees the first again; forget to re-queue and it is lost outright.
        val reminder = FakeCard(name = "reminder")
        val queued = FakeCard(name = "queued-behind")
        val alarm = FakeCard(isAlarm = true, name = "alarm")

        host.offer(reminder); idle()
        host.offer(queued); idle()
        host.offer(alarm); idle()

        assertEquals("the alarm must take the stage immediately", 1, alarm.presentedCount)
        assertEquals("the reminder must come off the stage", 1, reminder.dismissedCount)

        host.advance(); idle()
        assertEquals(
            "the preempted card must return BEFORE the one that was already waiting — it was " +
                "re-queued at the front, not the back",
            2, reminder.presentedCount
        )
        assertEquals(0, queued.presentedCount)
    }

    @Test
    fun `🔒 a card coming back after a preempt is marked replayed, so it cannot sound twice`() {
        val reminder = FakeCard(name = "reminder")
        val alarm = FakeCard(isAlarm = true, name = "alarm")
        host.offer(reminder); idle()
        host.offer(alarm); idle()
        host.advance(); idle()

        assertEquals(2, reminder.presentedCount)
        assertEquals(
            "its second showing must be flagged replayed — a chime on the way back makes one " +
                "interruption sound like two separate events",
            1, reminder.replayedCount
        )
    }

    @Test
    fun `🔒 CONTROL — an alarm does NOT preempt another alarm`() {
        // Without this leg, "alarms always preempt" passes every test above while letting a second
        // timer rip the Dismiss button away from an alarm that is still making noise.
        val first = FakeCard(isAlarm = true, name = "alarm-1")
        val second = FakeCard(isAlarm = true, name = "alarm-2")
        host.offer(first); idle()
        host.offer(second); idle()

        assertEquals("the ringing alarm keeps the stage", 0, second.presentedCount)
        assertEquals(0, first.dismissedCount)
    }

    @Test
    fun `a non-alarm demotes after its timeout and the next card appears`() {
        val a = FakeCard(demoteAfterMs = 45_000L, name = "a")
        val b = FakeCard(name = "b")
        host.offer(a); idle()
        host.offer(b); idle()

        shadowOf(Looper.getMainLooper()).idleFor(45_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
        idle()

        assertEquals(1, a.demotedCount)
        assertEquals(1, b.presentedCount)
    }

    @Test
    fun `🔒 CONTROL — an alarm is never demoted out from under the user`() {
        // demoteAfterMs is null for alarms. If that ever became a number, the looping sound would
        // outlive the only button that stops it.
        val alarm = FakeCard(isAlarm = true, demoteAfterMs = null, name = "alarm")
        host.offer(alarm); idle()

        shadowOf(Looper.getMainLooper()).idleFor(10, java.util.concurrent.TimeUnit.MINUTES)
        idle()

        assertEquals(0, alarm.demotedCount)
        assertTrue("the alarm must still hold the stage", host.isBusy())
    }

    @Test
    fun `🔒 a card that cannot build a view does not stall the queue`() {
        // Early boot has no overlay container, and the old code carried a specific guard: a card
        // that is not showing must not hold the stage, or everything behind it is stuck forever
        // with no error anywhere.
        //
        // ⚠️ THE BROKEN CARD MUST BE IN THE MIDDLE. An earlier version of this leg offered it
        // FIRST, and it could not fail: with an empty stage the decline leaves `currentView` null,
        // so the next offer is presented by the ordinary "stage is free" path and the queue is
        // never consulted. Proven by injection — deleting the drain left that version green.
        // The stall only exists for a card reached THROUGH the queue.
        val holding = FakeCard(name = "holding")
        val broken = FakeCard(name = "broken", buildsView = false)
        val good = FakeCard(name = "good")
        host.offer(holding); idle()
        host.offer(broken); idle()
        host.offer(good); idle()

        host.advance(); idle()   // holding leaves → broken is reached via the queue and declines

        assertEquals("broken must not hold the stage", 0, broken.dismissedCount)
        assertEquals(
            "the queue must drain PAST a card that declined the stage — otherwise everything " +
                "behind it waits forever and nothing is logged as wrong",
            1, good.presentedCount
        )
    }

    @Test
    fun `clearAll empties the stage and the queue`() {
        val a = FakeCard(name = "a")
        val b = FakeCard(name = "b")
        host.offer(a); idle()
        host.offer(b); idle()

        host.clearAll(); idle()

        assertEquals(1, a.dismissedCount)
        assertEquals(1, b.dismissedCount)
        assertTrue(!host.isBusy())
    }
}
