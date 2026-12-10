package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The per-state hang-breaker, as ONE parameterised owner instead of three hand-written copies.
 *
 * 🔴 The copies were not a style problem. `CONNECTING` and `PROCESSING` each had a watchdog and
 * **`LISTENING` had none until vc190** — a turn that never received a transcript hung until a
 * force-stop (John's stuck orange bar). It stayed missing because adding one meant writing a
 * fourth ~30-line copy rather than naming a state, so the absence looked like nothing rather
 * than like a gap.
 *
 * The property most worth pinning is the **re-check at fire time**: a watchdog that fired blind
 * would tear down whatever turn happened to be live when it came due — the same class as the
 * stale wake restart in [WakeRestartScheduler], a timer posted by one turn landing inside the
 * next. Cancelling is the primary defence; this is the backstop for paths that forget.
 */
class StateWatchdogTest {

    private enum class S { IDLE, LISTENING, SPEAKING }

    private class Rig(var state: S = S.LISTENING) {
        var fired = 0
        val queued = mutableListOf<Pair<Long, Runnable>>()
        val dog = StateWatchdog(
            name = "listening", timeoutMs = 20_000, armedFor = S.LISTENING,
            stateNow = { state }, onFire = { fired++ },
            post = { d, r -> queued.add(d to r) },
            cancel = { r -> queued.removeAll { it.second === r } },
        )
        fun fireDue() { val due = queued.toList(); queued.clear(); due.forEach { it.second.run() } }
    }

    @Test
    fun `fires when the turn is still stuck in the guarded state`() {
        val rig = Rig(state = S.LISTENING)
        rig.dog.arm(); rig.fireDue()
        assertEquals(1, rig.fired)
    }

    @Test
    fun `does NOT fire when the turn has moved on`() {
        // The load-bearing re-check: firing blind would end a DIFFERENT turn than the one this
        // watchdog was armed for.
        val rig = Rig(state = S.LISTENING)
        rig.dog.arm()
        rig.state = S.SPEAKING       // transcript arrived, turn progressed
        rig.fireDue()
        assertEquals("a blind fire tears down whichever turn is live when it comes due", 0, rig.fired)
    }

    @Test
    fun `cancel disarms it`() {
        val rig = Rig(state = S.LISTENING)
        rig.dog.arm()
        assertTrue(rig.dog.isArmed())
        rig.dog.cancel()
        assertFalse(rig.dog.isArmed())
        rig.fireDue()
        assertEquals(0, rig.fired)
    }

    @Test
    fun `re-arming replaces rather than stacks`() {
        // Two live runnables would fire twice, and the second lands after the first has already
        // torn the turn down.
        val rig = Rig(state = S.LISTENING)
        rig.dog.arm(); rig.dog.arm()
        assertEquals("the first must have been cancelled", 1, rig.queued.size)
        rig.fireDue()
        assertEquals(1, rig.fired)
    }

    @Test
    fun `a fired watchdog leaves nothing armed`() {
        val rig = Rig(state = S.LISTENING)
        rig.dog.arm(); rig.fireDue()
        assertFalse("a stale handle would let cancel() drop a LATER arm that has not run",
            rig.dog.isArmed())
    }

    @Test
    fun `cancel is safe when nothing is pending`() {
        Rig().dog.cancel()   // must not throw — every terminal path calls this defensively
    }
}
