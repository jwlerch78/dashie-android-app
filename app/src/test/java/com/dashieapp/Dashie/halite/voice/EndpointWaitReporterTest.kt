package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Phase 2 endpoint-wait measurement (John, 2026-09-29: "assessing how far after speech stop
 * until it executes").
 *
 * Every other stage in a voice_turn_timing row is anchored at or after the endpoint DETECTOR
 * firing, so the silence threshold in front of them (400ms Deepgram / 1200ms VAD) was invisible.
 * [EndpointWaitReporter.compute] is the rule that recovers it, and it has TWO genuinely different
 * branches — the failure mode of getting them confused is a plausible wrong number, not a crash,
 * so each branch is pinned separately here.
 *
 * Pure function, no Android: plain JUnit, no Robolectric needed.
 */
class EndpointWaitReporterTest {

    /** VAD / max-duration / timeout: handleEndOfSpeech ran, so the anchor IS the fire instant. */
    @Test
    fun `vad branch measures silence-start to the anchor`() {
        val w = EndpointWaitReporter.compute(
            silenceStartedAtMs = 10_000L, anchorMs = 11_200L, sttMs = 92L,
            provider = "deepgram", nowMs = 11_500L,
        )
        assertEquals(1200L, w?.ms)
        assertEquals("vad", w?.detector)
    }

    /**
     * Deepgram endpoints on its own and never calls handleEndOfSpeech, so anchor is 0 and the
     * fire instant must be reconstructed as now - sttMs. Using `now` directly here would report
     * the wait PLUS the transcription time and look like a much worse endpointer than it is.
     */
    @Test
    fun `provider branch reconstructs the fire instant from the stt duration`() {
        val w = EndpointWaitReporter.compute(
            silenceStartedAtMs = 10_000L, anchorMs = 0L, sttMs = 92L,
            provider = "deepgram", nowMs = 10_492L,
        )
        assertEquals(400L, w?.ms, )
        assertEquals("deepgram", w?.detector)
    }

    /** The label is the whole reason the number is comparable across rows. */
    @Test
    fun `an unnamed provider still gets a label rather than a null`() {
        val w = EndpointWaitReporter.compute(10_000L, 0L, 92L, null, 10_492L)
        assertEquals(EndpointWaitReporter.UNKNOWN_PROVIDER, w?.detector)
        val blank = EndpointWaitReporter.compute(10_000L, 0L, 92L, "  ", 10_492L)
        assertEquals(EndpointWaitReporter.UNKNOWN_PROVIDER, blank?.detector)
    }

    /**
     * CONTROL. A turn that never fell silent (the max-duration cap, the no-transcript timeout)
     * has no "speech stop" to measure from. Reporting 0 would read downstream as "endpointing
     * was instantaneous" — the most flattering possible wrong answer, and indistinguishable from
     * a real measurement.
     */
    @Test
    fun `no silence observed reports nothing, not zero`() {
        assertNull(EndpointWaitReporter.compute(null, 11_200L, 92L, "deepgram", 11_500L))
        assertNull(EndpointWaitReporter.compute(0L, 11_200L, 92L, "deepgram", 11_500L))
    }

    /**
     * CONTROL. The VAD and the cloud provider endpoint independently, so the provider can fire
     * before the VAD ever marks silence. That is a real race rather than a bug — and a negative
     * wait is not a measurement worth keeping.
     */
    @Test
    fun `a detector that fired before silence was seen is discarded`() {
        assertNull(EndpointWaitReporter.compute(11_000L, 10_500L, 92L, "deepgram", 11_500L))
    }

    /**
     * CONTROL that can fail: the two branches must not agree by accident. If a refactor made
     * `anchorMs` unused, this would keep passing only if both paths coincidentally matched —
     * so feed them inputs that force different answers and assert they differ.
     */
    @Test
    fun `the two branches produce different answers for the same turn`() {
        val vad = EndpointWaitReporter.compute(10_000L, 11_200L, 92L, "deepgram", 11_500L)
        val provider = EndpointWaitReporter.compute(10_000L, 0L, 92L, "deepgram", 11_500L)
        assertEquals(1200L, vad?.ms)
        assertEquals(1408L, provider?.ms)
        assertEquals(false, vad?.ms == provider?.ms)
    }

    // ── silenceToTranscript: the BOTH-ARMS span (Step 2) ─────────────────────────
    // compute() only works where the VAD fired; on a provider-won turn reportSttStage returns
    // early and nothing is recorded, so the addressable share was uncomputable. This span needs
    // no reconstruction and is defined identically on both arms.

    @Test
    fun `span measures silence-start to transcript, whichever endpointer won`() {
        // VAD arm: silence 10_000, transcript in hand at 11_367 (1200 wait + 167 flush).
        assertEquals(1367L, EndpointWaitReporter.silenceToTranscript(10_000L, 11_367L))
        // Provider arm: same definition, no flush, and compute() would have recorded NOTHING here.
        assertEquals(640L, EndpointWaitReporter.silenceToTranscript(10_000L, 10_640L))
    }

    /**
     * CONTROL. A turn that never fell silent has no span. Returning 0 would read downstream as
     * "the user waited no time at all" — the most flattering possible wrong answer, and
     * indistinguishable from a real fast turn.
     */
    @Test
    fun `no silence observed yields null, not zero`() {
        assertNull(EndpointWaitReporter.silenceToTranscript(null, 11_367L))
        assertNull(EndpointWaitReporter.silenceToTranscript(0L, 11_367L))
    }

    /** CONTROL. A clock that moved backwards is not a measurement. */
    @Test
    fun `a negative span is discarded`() {
        assertNull(EndpointWaitReporter.silenceToTranscript(11_000L, 10_500L))
    }

    /**
     * The span and the endpoint wait are DIFFERENT by construction, and the difference is the
     * Finalize flush. If a refactor ever makes them equal on the VAD arm, one has silently
     * changed meaning — which is the exact trap ttfa_ms already fell into on another path.
     */
    @Test
    fun `span exceeds the endpoint wait by the flush on the VAD arm`() {
        val wait = EndpointWaitReporter.compute(10_000L, 11_200L, 167L, "deepgram", 11_367L)
        val span = EndpointWaitReporter.silenceToTranscript(10_000L, 11_367L)
        assertEquals(1200L, wait?.ms)
        assertEquals(1367L, span)
        assertEquals(167L, span!! - wait!!.ms)
    }
}
