package com.dashieapp.Dashie.halite.voice

/**
 * Phase 2 of the voice latency instrumentation (John, 2026-09-29: "assessing how far after
 * speech stop until it executes").
 *
 * 🔴 THE GAP THIS CLOSES. Every stage the pipeline measures is anchored at or AFTER the moment
 * an endpoint DETECTOR FIRED — `sttAudioEndAtMs` is set inside `handleEndOfSpeech()`. But a
 * detector only fires once its silence threshold has elapsed (Deepgram `endpointing` 400ms for
 * commands / 1000ms in dialog; the local VAD backup 1200ms). That threshold therefore sits in
 * FRONT of every number in a voice_turn_timing row, and none of them can see it: a turn reading
 * `stt_ms = 92` had really held the user for roughly half a second before the 92 began.
 *
 * [VoiceActivityDetector.silenceStartedAtMs] is the closest thing the pipeline has to "the user
 * stopped talking", so the wait is `detectorFiredAt - silenceStartedAt`.
 *
 * Extracted from VoicePipelineCoordinator rather than added to it: that file was at its
 * file-size budget (the gate refused the build), and the rule below has two genuinely different
 * branches, which is worth testing without the coordinator's audio I/O in the way.
 */
object EndpointWaitReporter {

    /** Which detector we name when the provider endpointed and gave us no id. */
    internal const val UNKNOWN_PROVIDER = "provider"

    /** A measured wait and the detector that produced it. */
    data class Wait(val ms: Long, val detector: String)

    /**
     * Measure the endpoint wait, or return null when there is nothing honest to report.
     *
     * ⚠️ WHICH detector fired changes where the "fired" instant is, and the two cases are NOT
     * interchangeable:
     *  • VAD / max-duration / no-transcript-timeout → `handleEndOfSpeech()` ran, so [anchorMs]
     *    IS the instant it fired.
     *  • Deepgram's own `endpointing` → it delivers a final transcript WITHOUT going through
     *    `handleEndOfSpeech()`, so [anchorMs] is 0 and the instant has to be reconstructed as
     *    `now - sttMs` (the provider's own measured transcribe latency).
     *
     * Getting that wrong would not fail loudly — it would report a plausible wrong number — which
     * is why the detector is returned ALONGSIDE the value instead of being inferred downstream.
     *
     * @param silenceStartedAtMs VAD's start-of-silence, or null when the turn never fell silent
     *   (the max-duration cap and the no-transcript timeout both end a turn mid-speech).
     * @param anchorMs `sttAudioEndAtMs`, or 0 when handleEndOfSpeech never ran.
     * @param sttMs the STT duration already reported for this turn.
     * @param provider the active STT provider id, used as the detector label in the reconstructed
     *   case (e.g. "deepgram").
     */
    fun compute(
        silenceStartedAtMs: Long?,
        anchorMs: Long,
        sttMs: Long,
        provider: String?,
        nowMs: Long,
    ): Wait? {
        // No silence observed → there is no "speech stop" to measure from. Reporting 0 here would
        // read downstream as "endpointing was instant", the most flattering possible wrong answer.
        val silenceAt = silenceStartedAtMs ?: return null
        if (silenceAt <= 0L) return null
        val detectorFiredAt = if (anchorMs > 0L) anchorMs else nowMs - sttMs
        val waitMs = detectorFiredAt - silenceAt
        // Negative means the detector fired BEFORE the VAD saw silence. The VAD and the cloud
        // provider endpoint independently, so this is a real race, not a bug — and it is not a
        // measurement worth keeping either.
        if (waitMs < 0L) return null
        val detector = if (anchorMs > 0L) "vad" else (provider?.takeIf { it.isNotBlank() } ?: UNKNOWN_PROVIDER)
        return Wait(waitMs, detector)
    }

    /**
     * The BOTH-ARMS span: silence-start → the final transcript being in hand.
     *
     * 🔴 WHY THIS EXISTS ALONGSIDE [compute] rather than instead of it (plan v3, 2026-09-29).
     * [compute] measures silence-start → *detector fired*, which is only reconstructable on the
     * arm where `handleEndOfSpeech` ran. On the provider arm (Deepgram endpoints on its own),
     * `reportSttStage` returns early and NOTHING is recorded — so "provider won" and "never fell
     * silent" become indistinguishable, and the addressable-share question cannot be answered.
     *
     * ⚠️ The tempting fix — remove the early return and let [compute] fall back to `nowMs - sttMs`
     * — is wrong in a way that flatters: `sttMs` is exactly the value that was unavailable, so the
     * span inflates to *silence-start → whenever the reporter ran* and reads LARGE on precisely
     * the turns where the provider was FAST. Both convenient defaults are wrong in opposite
     * directions (see [compute]'s own note about reporting 0).
     *
     * So this measures a span that is **defined identically on both arms** and needs no
     * reconstruction: it is simply how long the user waited between stopping speaking and the
     * transcript existing. ⚠️ It is NOT comparable to `endpoint_ms` and must never be folded into
     * it — on the VAD arm `endpoint_ms` EXCLUDES the Finalize flush, and on the provider arm no
     * flush happens at all. One column, two definitions, is the trap this avoids.
     *
     * Note it cannot be inflated by mid-utterance pauses: [VoiceActivityDetector.silenceStartedAtMs]
     * is cleared whenever speech resumes, so it always holds the LATEST silence onset.
     */
    fun silenceToTranscript(silenceStartedAtMs: Long?, nowMs: Long): Long? {
        val silenceAt = silenceStartedAtMs ?: return null   // never fell silent — not a zero
        if (silenceAt <= 0L) return null
        val ms = nowMs - silenceAt
        return if (ms >= 0L) ms else null                   // clock moved / race — not a measurement
    }

    /**
     * Measure [silenceToTranscript] and relay it. Called at the final-transcript instant and —
     * critically — BEFORE `reportSttStage`'s early return, so the provider arm is recorded too.
     * Best-effort analytics; never throws.
     */
    fun reportSilenceToTranscript(silenceStartedAtMs: Long?, nowMs: Long = System.currentTimeMillis()) {
        val ms = silenceToTranscript(silenceStartedAtMs, nowMs) ?: return
        VoiceStageTiming.reportSilenceToTranscript(ms)
    }

    /** Measure and relay to the webapp's timing row. Best-effort analytics — never throws. */
    fun report(
        silenceStartedAtMs: Long?,
        anchorMs: Long,
        sttMs: Long,
        provider: String?,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val w = compute(silenceStartedAtMs, anchorMs, sttMs, provider, nowMs) ?: return
        VoiceStageTiming.reportEndpoint(w.ms, w.detector)
    }
}
