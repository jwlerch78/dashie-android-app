package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 76 — close a turn early when the wake was FALSE and nobody ever spoke.
 *
 * A false wake used to hold `LISTENING` for the full wall-clock ceiling (`MAX_UTTERANCE_MS`,
 * 10 s), because nothing in the path noticed that zero speech had arrived — T measured a mean
 * linger of ~10.1 s. The VAD already knew (`hasSpeech`); this is the decision that uses it.
 *
 * 🔴 The three tests that matter are the three ways this can be WRONG in the user's favour or
 * against it — and the asymmetry is the whole design: cutting a real speaker off is a defect they
 * feel and report, while lingering on a false wake is a papercut and is also the status quo. Every
 * doubtful case must therefore resolve to "keep listening".
 */
class SilentTurnEarlyCloseTest {

    @Test
    fun `a silent turn closes early — the false wake this exists for`() {
        assertTrue(SilentTurnEarlyClose.shouldCloseEarly(
            stillListening = true, hasSpeech = false, vadPresent = true))
    }

    @Test
    fun `a speaker who has begun is NEVER cut off`() {
        // The expensive error. Once hasSpeech is set, the full ceiling and the VAD's own
        // end-of-speech own the turn — this decision must stay out of endpointing entirely.
        assertFalse("cutting a live speaker is the defect the grace period exists to avoid",
            SilentTurnEarlyClose.shouldCloseEarly(
                stillListening = true, hasSpeech = true, vadPresent = true))
    }

    @Test
    fun `a mic-owning provider is never closed early`() {
        // SpeechRecognizer owns its mic and endpoints itself, so there is no VAD to ask and no
        // basis for this decision. Closing here would cut a live recognizer mid-command on
        // exactly the devices that have no other STT.
        assertFalse("no VAD means no evidence, and no evidence must never mean 'close'",
            SilentTurnEarlyClose.shouldCloseEarly(
                stillListening = true, hasSpeech = false, vadPresent = false))
    }

    @Test
    fun `a turn that already ended is not closed twice`() {
        assertFalse(SilentTurnEarlyClose.shouldCloseEarly(
            stillListening = false, hasSpeech = false, vadPresent = true))
    }

    @Test
    fun `the grace period is well clear of a normal speech onset and still well under the ceiling`() {
        // Pinned as a RANGE, not a value: the exact number is tunable, but it must stay above a
        // hesitant speaker's onset (~1.5 s) and below the 10 s ceiling it exists to shorten —
        // a grace period at either edge silently becomes a different feature.
        assertTrue("must not cut a slow starter", SilentTurnEarlyClose.GRACE_MS >= 3_000L)
        assertTrue("must actually shorten the 10s dead-air window", SilentTurnEarlyClose.GRACE_MS <= 6_000L)
        assertEquals(4_000L, SilentTurnEarlyClose.GRACE_MS)
    }
}
