package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The vc193 regression, as a test — T's measured case, 5/5 deterministic against a 6/6 control.
 *
 * 🔴 **What happened:** row 76's early close ended a turn while the STT provider's session was
 * still live. The provider's teardown callback is asynchronous and landed AFTER the next turn's
 * `onSessionStarted` had set `listening = true` and reset `delivered`. That stale callback called
 * `stopCapture()` on a turn that was genuinely listening — killing the pump, neutering the
 * early-close check, and leaving nothing to deliver a transcript **the decoder had already
 * produced correctly**. 20 s of silence, then the watchdog.
 *
 * The discriminator T found is the log ordering: every failure had `STT session ended` BEFORE its
 * `STT session started`; all six controls had no such line. That is precisely "a callback from
 * turn N arriving inside turn N+1", and it is what [TurnGuard] makes unrepresentable.
 *
 * ⚠️ Severity is why this is pinned rather than trusted to a code comment: the trigger is a FALSE
 * WAKE, the exact event row 76 exists to make less annoying — so the regression cost a user 4 s of
 * dead air *and then ate their next real command*. A fix worse than the problem must not return.
 */
class TurnGuardTest {

    @Test
    fun `a callback from the current turn acts`() {
        val g = TurnGuard()
        val gen = g.beginTurn()
        assertFalse(g.isStale(gen))
    }

    @Test
    fun `a callback from the PREVIOUS turn is stale once a new turn began`() {
        // T's exact failure: turn 1 early-closes, turn 2 starts, turn 1's teardown lands late.
        val g = TurnGuard()
        val turn1 = g.beginTurn()
        val turn2 = g.beginTurn()          // the user's next real command
        assertTrue("acting on turn 1's teardown tears down turn 2 — the swallowed command",
            g.isStale(turn1))
        assertFalse("turn 2 must still be able to act — it is the live turn", g.isStale(turn2))
    }

    @Test
    fun `staleness survives many turns, not just the adjacent one`() {
        // A slow provider can be several turns behind on a device under load.
        val g = TurnGuard()
        val old = g.beginTurn()
        repeat(5) { g.beginTurn() }
        assertTrue(g.isStale(old))
    }

    @Test
    fun `a callback that arrives before any new turn still acts`() {
        // The ordinary case must keep working: the early close itself delivers on its own turn,
        // and a guard that rejected that would break every turn instead of fixing one.
        val g = TurnGuard()
        val gen = g.beginTurn()
        assertFalse(g.isStale(gen))
        assertFalse("repeated checks within one turn must stay valid", g.isStale(gen))
    }
}
