package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The THIRD unduck path — the one that survived s180's rows-4/6 fix.
 *
 * A barge stops the reply engine; `CloudTtsClient`/`LocalTtsClient`/`HaTtsEngineDirectClient`
 * all call `done()` on a generation mismatch (correctly — a caller awaiting `onDone` must not
 * hang), and that `done()` is `main.post`ed, so it can land after the new turn has already
 * ducked inline. Releasing there restores the music the new turn just quieted.
 *
 * 🔻 **Verification bound:** the defect is engine-dependent — `PcmTtsPlayer` suppresses its
 * callback on stop, the three HTTP clients do not — and it is silent unless music is actually
 * playing. Structural + fault-injection only; the on-device oracle is the
 * `DROP: stale TTS speech-end` marker, which is T's leg, not mine.
 *
 * ⚠️ Every assertion fault-injected; the injection is named on the test.
 */
class DuckReleasePolicyTest {

    private fun release(ducked: Boolean = true, dialog: Boolean = false, stale: Boolean = false) =
        DuckReleasePolicy.shouldRelease(ducked, dialog, stale)

    /**
     * 🔴 THE regression test. A speech-end from a superseded turn must not release the duck the
     * live turn is holding.
     *
     * Fault-injected: dropping `&& !staleTurn` (the pre-fix expression) fails this and leaves
     * every other test here green — which is why the others are not sufficient on their own.
     */
    @Test
    fun `a stale speech-end never releases the duck`() {
        assertFalse("this duck belongs to the turn that is listening now", release(stale = true))
    }

    /**
     * The behaviour that must NOT narrow: an ordinary reply ending on its own turn still
     * resumes the music immediately, which is the whole point of the immediate release.
     *
     * Fault-injected: returning false unconditionally — the lazy way to "fix" the race — fails
     * this while passing the stale test, and would leave music ducked after every turn.
     */
    @Test
    fun `an ordinary speech-end still releases immediately`() {
        assertTrue(release())
    }

    /**
     * Mid-dialog each turn's TTS end is not the end of the conversation; releasing made every
     * follow-up window listen over the music. Predates this fix and must survive it.
     *
     * Fault-injected: dropping `&& !dialogActive` fails this.
     */
    @Test
    fun `a dialog turn does not release between follow-ups`() {
        assertFalse(release(dialog = true))
    }

    /** Nothing ducked, nothing to release — and it must not be reported as a release. */
    @Test
    fun `no duck means no release`() {
        assertFalse(release(ducked = false))
        assertFalse(release(ducked = false, stale = true))
    }

    /**
     * 📌 The three reasons are independent, and any ONE of them vetoes. Pinned as a matrix so a
     * future refactor to `||`/precedence cannot quietly change which combinations release.
     *
     * Fault-injected: swapping any `&&` for `||` fails at least one row.
     */
    @Test
    fun `every veto is independent`() {
        for (ducked in listOf(true, false)) {
            for (dialog in listOf(true, false)) {
                for (stale in listOf(true, false)) {
                    val expected = ducked && !dialog && !stale
                    assertTrue(
                        "ducked=$ducked dialog=$dialog stale=$stale should be $expected",
                        release(ducked, dialog, stale) == expected
                    )
                }
            }
        }
    }
}
