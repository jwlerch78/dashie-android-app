package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The defect these pin, derived at source in the 2026-08-28 rows-4/6 audit: a barge reuses the
 * ordinary teardown, which ANNOUNCES `IDLE`, and the music unduck reads that announcement as
 * "the interaction finished" — while the new turn's duck has already run inline on the wake
 * detector's audio thread. So the barge restored the music the turn it just started had quieted,
 * for the whole of that turn's STT, and nulled `preDuckMaVolume` so nothing restored it after.
 *
 * 🔻 **Verification bound, stated rather than buried:** this is STRUCTURAL + fault-injection only.
 * The defect is silent unless music is actually playing above 5 % on a resolvable MA player, so
 * no bench device exhibits it and it is NOT device-proven. It must not be reported as if it were.
 *
 * ⚠️ Every assertion here was fault-injected before being trusted — a test that can only pass is
 * not evidence. The injection that breaks each one is named on the test.
 */
class TurnEndTest {

    // ── The defect ────────────────────────────────────────────────────────────

    /**
     * 🔴 THE REGRESSION TEST. A barge must not announce an end, because a new turn is already
     * starting and every end-of-turn listener would act inside it.
     *
     * Fault-injected: `publishesIdle = true` for BARGE (the pre-fix behaviour, where the flag
     * only governed the wake re-arm) fails this.
     */
    @Test
    fun `a barge does not announce an end`() {
        assertFalse("a barge is not an end — the IDLE announcement is what the unduck acts on",
            TurnEnd.BARGE.publishesIdle)
    }

    /**
     * The other half of the same fact, carried over from the boolean this enum replaced: the
     * 500 ms detector restart would fire mid-LISTENING on the new turn and self-trigger on the
     * user's own command audio (vc189).
     *
     * Fault-injected: `resumesWakeWord = true` for BARGE fails this.
     */
    @Test
    fun `a barge does not re-arm the detector`() {
        assertFalse("the restart would land inside the new turn's recording window",
            TurnEnd.BARGE.resumesWakeWord)
    }

    // ── The behaviour that must NOT narrow ────────────────────────────────────

    /**
     * 🔴 The control that keeps the fix from eating the path that already worked — the same
     * discipline the no-mic audio-input unit needed: a fix to one path must not quietly narrow
     * the other. An ordinary end (completion, cancel-X, watchdog, voice disabled) must still
     * announce IDLE and still bring the detector back, or a cancelled turn leaves the wake word
     * dead until app restart (observed on-device 2026-07-06) and music never unducks at all.
     *
     * Fault-injected: making either property `false` unconditionally — the naive "just stop
     * announcing IDLE" fix — fails this while leaving both BARGE tests green, which is exactly
     * the discrimination that matters.
     */
    @Test
    fun `an ordinary end still announces and still re-arms`() {
        assertTrue("without this the music never unducks after a normal turn",
            TurnEnd.COMPLETED.publishesIdle)
        assertTrue("without this a cancel leaves the wake word dead until app restart",
            TurnEnd.COMPLETED.resumesWakeWord)
    }

    /**
     * The default is the safe one. `stopVoiceInteraction()` has four callers that pass nothing;
     * every one of them is a real end, and a default of BARGE would silence all four.
     *
     * Fault-injected: flipping the enum declaration order (so a future `values().first()`-style
     * default lands on BARGE) is caught by this pairing with the service's `= TurnEnd.COMPLETED`.
     */
    @Test
    fun `COMPLETED is the conservative default`() {
        assertEquals(TurnEnd.COMPLETED, TurnEnd.values().first())
    }

    /**
     * 📌 The point of the enum over two booleans: both consequences hang off ONE fact, so a
     * future caller cannot set them inconsistently — "don't re-arm but do announce" is the exact
     * combination that reintroduces the defect, and it is now unrepresentable.
     *
     * Fault-injected: re-splitting the enum into two independent flags makes this untypeable,
     * which is the test failing in the only way a structural claim can fail.
     */
    @Test
    fun `the two consequences cannot disagree`() {
        TurnEnd.values().forEach {
            assertEquals("$it must not re-arm without announcing, or vice versa",
                it.resumesWakeWord, it.publishesIdle)
        }
    }
}
