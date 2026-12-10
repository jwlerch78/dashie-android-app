package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wake-detector restart, as one owner — T's #43 and my #56, which turned out to be **one
 * defect**: an uncancelled, unguarded `postDelayed(..., 500)`.
 *
 * 🔴 The fact both halves rest on: `DualEngineDetector.start()` calls `clearDetectionState()`,
 * wiping `eiConfidence`/`eiDetectionTime`/`mww*` — the slots a detection sits in while awaiting
 * corroboration from the other engine. So `start()` on a LIVE detector is destructive, not
 * idempotent (a KDoc of mine claimed otherwise; corrected in HaVoiceService).
 *
 *  - **#43**: the completion restart fired 500 ms after every turn onto a detector
 *    `rearmWakeIfListeningIsOver` had already re-armed, so its only effect was the wipe. Measured
 *    by T: 2/2 wakes dropped at EI 67 % and 80 % landing at +0.46/+0.47 s, 15/15 honoured from
 *    +0.60 s including EI 44 %. **Position, not signal strength** — which is exactly what a
 *    threshold theory cannot explain and a "wipe at +500 ms" explains completely.
 *  - **#56**: the same posted restart was never cancellable, so a turn starting inside those
 *    500 ms took it 33 ms into its own `CONNECTING` — inside the recording window that is meant
 *    to be detector-free, where it re-arms on the user's own command audio.
 */
class WakeRestartSchedulerTest {

    private class Rig(var detecting: Boolean = false) {
        var starts = 0
        val queued = mutableListOf<Pair<Long, Runnable>>()
        val scheduler = WakeRestartScheduler(
            isDetecting = { detecting },
            startDetector = { starts++ },
            post = { d, r -> queued.add(d to r) },
            cancel = { r -> queued.removeAll { it.second === r } },
        )
        /** Fire everything still queued, as the Handler would. */
        fun fireDue() { val due = queued.toList(); queued.clear(); due.forEach { it.second.run() } }
    }

    // ── #43: never call start() on a live detector ────────────────────────────

    @Test
    fun `an immediate restart is skipped while the detector is live`() {
        val rig = Rig(detecting = true)
        rig.scheduler.restartNow("test")
        assertEquals("start() on a live detector WIPES a detection awaiting corroboration", 0, rig.starts)
    }

    @Test
    fun `an immediate restart runs when the detector is actually down`() {
        val rig = Rig(detecting = false)
        rig.scheduler.restartNow("test")
        assertEquals(1, rig.starts)
    }

    @Test
    fun `a SCHEDULED restart that comes due on a live detector does not fire it`() {
        // The #43 sequence exactly: completion schedules +500 ms, the detector is re-armed on
        // leaving LISTENING in the meantime, and the restart must then be a no-op rather than a wipe.
        val rig = Rig(detecting = false)
        rig.scheduler.schedule(500, "turn complete")
        rig.detecting = true          // rearmWakeIfListeningIsOver got there first
        rig.fireDue()
        assertEquals("this is the wipe that dropped an 80 % wake 0.13 s before a 44 % one was kept",
            0, rig.starts)
    }

    @Test
    fun `a scheduled restart still runs when nothing re-armed in the meantime`() {
        val rig = Rig(detecting = false)
        rig.scheduler.schedule(500, "turn complete")
        rig.fireDue()
        assertEquals("the restart is still a real backstop — the guard must not disable it", 1, rig.starts)
    }

    // ── #56: a stale restart must never fire into the next turn ───────────────

    @Test
    fun `cancelPending drops a restart the previous turn posted`() {
        val rig = Rig(detecting = false)
        rig.scheduler.schedule(500, "turn complete")
        assertTrue(rig.scheduler.hasPending())
        rig.scheduler.cancelPending()   // a new turn began and stopped the detector
        assertFalse(rig.scheduler.hasPending())
        rig.fireDue()
        assertEquals("firing here re-arms the detector on the user's own command audio", 0, rig.starts)
    }

    @Test
    fun `scheduling replaces a pending restart rather than stacking`() {
        // Two overlapping restarts mean two wipes at two unpredictable moments — a WIDER dead
        // window than either alone, which is the opposite of the fix.
        val rig = Rig(detecting = false)
        rig.scheduler.schedule(500, "first")
        rig.scheduler.schedule(500, "second")
        assertEquals("the first must have been cancelled, not queued alongside", 1, rig.queued.size)
        rig.fireDue()
        assertEquals(1, rig.starts)
    }

    @Test
    fun `a fired restart leaves nothing pending`() {
        val rig = Rig(detecting = false)
        rig.scheduler.schedule(500, "turn complete")
        rig.fireDue()
        assertFalse("a stale handle would cancel a LATER restart that has not run yet",
            rig.scheduler.hasPending())
    }
}
