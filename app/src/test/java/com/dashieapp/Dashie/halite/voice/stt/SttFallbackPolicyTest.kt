package com.dashieapp.Dashie.halite.voice.stt

import com.dashieapp.Dashie.halite.voice.stt.SttFallbackPolicy.Outcome
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When may a turn fall through to the next STT rung?
 *
 * 🔴 **The hole (S):** the fallback only ever considered `onError(isRecoverable = true)`.
 * `onNoSpeechDetected` passed straight through consulting nothing — and Android's `NO_MATCH` /
 * `SPEECH_TIMEOUT` route there **by design**. So a recogniser that binds and then returns NO_MATCH
 * forever dead-ended the lane as completely as `ERROR_CLIENT`, and silently.
 *
 * ⚠️ **But the obvious fix is the row-81 trap in a new place.** The commonest cause of a turn with
 * no result is that *nobody spoke* — row 76 exists because false wakes are frequent. "No result →
 * try harder" would fire on ordinary silence and burn a second engine on most false wakes.
 * ⇒ The discriminator is **history, not outcome**: a broken provider fails from its first session
 * and never stops; silence is intermittent. Hence a one-shot probe.
 *
 * 🔻 **Not device-proven and must not be reported as such:** neither bench device exhibits the
 * dead-end (the stick's recogniser returns real finals; the Fire registers no `RecognitionService`
 * at all). Structural + fault-injected only.
 */
class SttFallbackPolicyTest {

    @Test
    fun `a silent dead-end on the FIRST session falls through — the hole S found`() {
        assertTrue(SttFallbackPolicy.shouldFallBack(
            hadFinalResult = false, alreadyTried = false,
            outcome = Outcome.NO_RESULT, isFirstSessionEver = true))
    }

    @Test
    fun `ordinary silence on a LATER turn does NOT thrash the ladder`() {
        // The trap. A false wake produces exactly this, and it is common by design (row 76).
        assertFalse("falling back here burns a second engine on every false wake",
            SttFallbackPolicy.shouldFallBack(
                hadFinalResult = false, alreadyTried = false,
                outcome = Outcome.NO_RESULT, isFirstSessionEver = false))
    }

    @Test
    fun `a recoverable error still falls back on ANY turn — pre-existing behaviour preserved`() {
        // The one path that already worked must not be narrowed by the fix to the other one.
        assertTrue(SttFallbackPolicy.shouldFallBack(
            hadFinalResult = false, alreadyTried = false,
            outcome = Outcome.RECOVERABLE_ERROR, isFirstSessionEver = false))
    }

    @Test
    fun `a fatal error on the first session still probes the next rung`() {
        // ERROR_CLIENT is the narrow half of the same dead-end; it is not "recoverable", so the
        // old predicate skipped it too.
        assertTrue(SttFallbackPolicy.shouldFallBack(
            hadFinalResult = false, alreadyTried = false,
            outcome = Outcome.FATAL_ERROR, isFirstSessionEver = true))
    }

    @Test
    fun `a real transcript never falls back`() {
        for (o in Outcome.entries) {
            assertFalse("a late error after a delivered transcript must not re-run the turn",
                SttFallbackPolicy.shouldFallBack(
                    hadFinalResult = true, alreadyTried = false,
                    outcome = o, isFirstSessionEver = true))
        }
    }

    @Test
    fun `one fallback per turn, always`() {
        for (o in Outcome.entries) {
            assertFalse(SttFallbackPolicy.shouldFallBack(
                hadFinalResult = false, alreadyTried = true,
                outcome = o, isFirstSessionEver = true))
        }
    }
}
