package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The brain-turn span split, and the four properties that make it HONEST rather than merely present.
 *
 * 🔑 Why this test exists at all: the marks it covers are NOT yet device-observed, so the arithmetic
 * is the only thing currently provable about them. A span can be present at every hop and still be
 * wrong, and these legs pin the parts that would be wrong SILENTLY — a remainder that vanishes, a
 * null that becomes a zero, a failure path that goes unrecorded.
 *
 * Rule 9 — every leg shown RED by mutation before being trusted (run 2026-10-02, recorded as
 * measured, not predicted):
 *  1. drop the `out["turn_unattributed_ms"] = …` line entirely ⇒ **three** legs fail:
 *     `remainderIsPresentEvenWhenZero`, `remainderIsTheUnnamedTime` AND
 *     `remainderNeverGoesNegative`. ⚠️ I predicted two; the run says three, and the third is the
 *     interesting one — the floor leg reads an ABSENT key as a failure too, which is correct and
 *     is not what I expected it to be testing. The mutation that matters most: it is the shape of
 *     "label a few spans and call the gap explained", and an ABSENT remainder reads as
 *     "fully attributed", which is the most flattering possible wrong answer.
 *  2. `coerceAtLeast(0L)` removed from the remainder ⇒ `remainderNeverGoesNegative` fails.
 *  3. `network_ms` computed as `c - s` without the floor ⇒ `networkNeverGoesNegative` fails.
 *     ⚠️ It does NOT fail `networkIsClientMinusServer` — that leg uses a server value below the
 *     client, so it passes either way. Recorded because my first draft claimed it caught both.
 *  4. `serverMs = serverTotalMs ?: 0L` (coerce the null) ⇒ `anOldBrainReportsNoServerTime` fails.
 *     This is the one that would quietly turn "the brain did not tell us" into "the brain took no
 *     time", and no downstream reader could tell the difference.
 *  5. `timeExec`'s `finally` changed to record only on success ⇒ `aThrowingDispatchIsStillTimed`
 *     fails. A dispatch that throws after HaAssistConverse's 6 s timeout is the most interesting
 *     measurement there is, and recording only successes makes the system look better the worse it
 *     behaves.
 *  6. `commandCount` not accumulated (`= commands` instead of `+=`) ⇒ `execAccumulatesAcrossLegs`
 *     fails.
 */
class BrainTurnBreakdownTest {

    private fun bd(startedMsAgo: Long = 0L) =
        BrainTurnBreakdown(System.currentTimeMillis() - startedMsAgo)

    @Test
    fun remainderIsPresentEvenWhenZero() {
        // Nothing marked at all: every named span is absent, so the remainder IS the whole total.
        val f = bd().fields(brainMs = 0L, exit = "answer")
        assertTrue("the remainder must be emitted even when it is zero — an absent field reads as 'fine'",
            f.containsKey("turn_unattributed_ms"))
        assertEquals(0L, f["turn_unattributed_ms"])
    }

    @Test
    fun remainderIsTheUnnamedTime() {
        val b = bd(startedMsAgo = 300L)
        b.markHttpDone(100L)                 // clientMs ≈ 300
        b.timeExec(2) { }                    // ≈ 0
        val f = b.fields(brainMs = 1000L, exit = "ha_command")
        val client = f["brain_client_ms"] as Long
        val rest = f["turn_unattributed_ms"] as Long
        // 1000 total, ~300 of it named by the HTTP span ⇒ ~700 genuinely unaccounted for.
        assertEquals(1000L - client, rest + (f["exec_ms"] as Long))
        assertTrue("the remainder should be the large unnamed majority here, not a rounding crumb",
            rest > 500L)
    }

    @Test
    fun remainderNeverGoesNegative() {
        val b = bd(startedMsAgo = 900L)
        b.markHttpDone(50L)                  // clientMs ≈ 900, larger than the total below
        // A superseded/late callback can stamp a span longer than the total it is measured against.
        // Floor it: a negative remainder is not a finding, it is a broken instrument reading.
        val f = b.fields(brainMs = 100L, exit = "answer")
        assertTrue(f["turn_unattributed_ms"] as Long >= 0L)
    }

    @Test
    fun networkIsClientMinusServer() {
        val b = bd(startedMsAgo = 500L)
        b.markHttpDone(200L)
        val f = b.fields(brainMs = 600L, exit = "answer")
        val client = f["brain_client_ms"] as Long
        // The SAME derivation the JS path uses (voice-command-router.js:891), so the two paths
        // finally mean the same thing. That comparability is the whole point of the column.
        assertEquals(client - 200L, f["network_ms"])
        assertEquals(200L, f["brain_server_ms"])
    }

    @Test
    fun networkNeverGoesNegative() {
        val b = bd(startedMsAgo = 10L)
        // A server total LARGER than the client span: clock skew between two machines, which is
        // ordinary and must not surface as a negative network time.
        b.markHttpDone(5000L)
        assertTrue(b.fields(brainMs = 20L, exit = "answer")["network_ms"] as Long >= 0L)
    }

    @Test
    fun anOldBrainReportsNoServerTime() {
        val b = bd(startedMsAgo = 200L)
        b.markHttpDone(null)                 // old brain / error turn: no latency field in the reply
        val f = b.fields(brainMs = 400L, exit = "answer")
        assertNull("null must stay null — coercing it to 0 would read as 'the brain took no time'",
            f["brain_server_ms"])
        assertNull("network is underivable without the server's number; it must be ABSENT, not 0",
            f["network_ms"])
        assertTrue("the client span is still measurable without the server's number",
            f.containsKey("brain_client_ms"))
    }

    @Test
    fun aThrowingDispatchIsStillTimed() {
        val b = bd()
        var threw = false
        try {
            b.timeExec(3) { throw IllegalStateException("HA dispatch blew up after its timeout") }
        } catch (e: IllegalStateException) {
            threw = true
        }
        assertTrue("the exception must propagate untouched — this is an instrument, not a handler", threw)
        val f = b.fields(brainMs = 10L, exit = "ha_command")
        assertTrue("a FAILED dispatch must still be recorded", f.containsKey("exec_ms"))
        assertEquals(3L, (f["command_count"] as Int).toLong())
    }

    @Test
    fun execAccumulatesAcrossLegs() {
        val b = bd()
        b.timeExec(2) { }
        b.timeExec(3) { }
        val f = b.fields(brainMs = 10L, exit = "ha_command")
        assertEquals(5, f["command_count"])
    }

    @Test
    fun everyTurnCarriesItsExitClass() {
        // The label is what distinguishes a newly-visible slow class from a regression in the old
        // one — four of the five exits wrote no row at all before this existed.
        for (exit in listOf("answer", "ha_command", "miss", "assist_fallback", "no_credits")) {
            assertEquals(exit, bd().fields(brainMs = 1L, exit = exit)["exit"])
        }
    }

    @Test
    fun theHttpBoundaryIsStampedOnce() {
        val b = bd(startedMsAgo = 400L)
        b.markHttpDone(10L)
        val first = b.fields(brainMs = 500L, exit = "answer")["brain_client_ms"] as Long
        Thread.sleep(30)
        b.markHttpDone(10L)                  // a second callback must not move the boundary
        assertEquals(first, b.fields(brainMs = 500L, exit = "answer")["brain_client_ms"])
    }
}
