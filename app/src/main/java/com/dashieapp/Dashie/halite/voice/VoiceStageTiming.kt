package com.dashieapp.Dashie.halite.voice

import android.util.Log

/**
 * Wave-2 voice stage timing — reports REAL native STT/TTS measurements to the
 * webapp's `window.dashieVoiceTiming` bridge (js/core/voice/native-stage-timing.js),
 * which folds them into the per-turn `voice_turn_timing` row:
 *
 *   reportStt(ms, engine) — audio-end → final transcript, called at transcript delivery
 *   reportTts(ms, engine) — synth-request → first audio actually playing
 *
 * Why: the JS row historically carried stt_ms=null (STT is Kotlin-owned) and a ~3ms
 * tts_ms (VOICE_SPEECH_START fires when DashieNative.speak is CALLED, not at first
 * audio). The JS side is grace-window based — an old webapp that never installed
 * dashieVoiceTiming just ignores these evals (typeof guard), so this is compat-safe
 * in both directions.
 *
 * The eval targets BOTH JS contexts (the overlay iframe hosts the voice-command-router
 * on the dashboard; standalone mode runs it on the top window) — same dual-path shape
 * as VoiceOverlayBridge.processVoiceCommand.
 *
 * evalSink is installed by VoiceOverlayBridge (webView-provider based, so WebView
 * recreation after memory pressure is safe). Reports fired before the sink exists
 * (or on kiosk surfaces with no webapp) are dropped — timing is best-effort analytics
 * and must never affect the turn.
 */
object VoiceStageTiming {
    private const val TAG = "VoiceStageTiming"
    private const val MAX_SANE_MS = 60_000L

    @Volatile
    var evalSink: ((String) -> Unit)? = null

    // ── per-turn accumulator (NATIVE-owned turns) ────────────────────────────
    // The cascade brain loop (VoicePipelineCoordinator.runBrainTurn) never passes
    // through the JS voice-command-router, so the router's _writeTurnTiming never
    // fires and the reportStt/reportTts relays land in the JS bridge's slots with
    // nothing to consume them → no voice_turn_timing row. We stash each stage's
    // ms+engine here (alongside the relay, which stays for the JS-router path) and
    // submitNativeTurn() emits the whole row via dashieVoiceTiming.logNativeTurn.
    // Dialog is serial (one turn at a time), so a single mutable slot is safe;
    // timestamps gate out a prior turn's stale measurement.
    private var accSttMs: Long? = null
    private var accSttEngine: String? = null
    private var accSttAt: Long = 0L
    private var accTtsMs: Long? = null
    private var accTtsEngine: String? = null
    private var accTtsAt: Long = 0L
    // Phase 2 (John, 2026-09-29): the endpoint WAIT — user stopped making speech-level audio →
    // the endpoint detector fired. Every other stage is anchored at/after the detector, so this
    // is the one span nothing could previously see, and it sits in FRONT of all of them.
    private var accEndpointMs: Long? = null
    private var accEndpointDetector: String? = null
    private var accEndpointAt: Long = 0L
    // The both-arms span (silence-start → transcript in hand). Reported from BEFORE
    // reportSttStage's early return, so unlike the endpoint pair it exists on provider-won turns.
    private var accSilenceToTranscriptMs: Long? = null
    private var accSilenceToTranscriptAt: Long = 0L

    /**
     * @param endpoint the Phase 2 endpoint wait measured for the SAME turn, when there was one.
     *   Passed in here rather than reported from its own call site purely because
     *   VoicePipelineCoordinator.kt is at its file-size ceiling and the gate (correctly) refuses
     *   to let another branch's growth be laundered into a re-baseline. Both are front-of-turn
     *   measurements taken at the same instant, so travelling together is honest, not a bodge.
     */
    fun reportStt(ms: Long, engine: String?, endpoint: EndpointWaitReporter.Wait? = null) {
        if (ms in 0..MAX_SANE_MS) { accSttMs = ms; accSttEngine = engine; accSttAt = System.currentTimeMillis() }
        report("reportStt", ms, engine)
        if (endpoint != null) reportEndpoint(endpoint.ms, endpoint.detector)
    }
    fun reportTts(ms: Long, engine: String?) {
        VoiceTurnMarks.mark("first_audio")   // the timeline's last moment: reply audio actually playing
        if (ms in 0..MAX_SANE_MS) { accTtsMs = ms; accTtsEngine = engine; accTtsAt = System.currentTimeMillis() }
        report("reportTts", ms, engine)
    }

    /**
     * Report the endpoint wait: speech-stop → detector-fired, with WHICH detector won
     * ('vad' | 'deepgram' | 'max_duration' | …). Reuses the {ms, engine} payload shape rather
     * than inventing a second one, so the JS bridge keeps a single parser.
     *
     * ⚠️ This span does NOT overlap stt_ms. stt_ms starts where this one ends, so the full
     * front-of-turn cost is endpoint_ms + e2e_ms (e2e already being stt + ttfa).
     */
    /**
     * Silence-start → final transcript in hand. Reuses the {ms, engine} payload shape (engine
     * unused) so the JS bridge keeps ONE parser rather than three.
     * ⚠️ Never add this to endpoint_ms: they differ by the Finalize flush on one arm only.
     */
    fun reportSilenceToTranscript(ms: Long) {
        if (ms in 0..MAX_SANE_MS) { accSilenceToTranscriptMs = ms; accSilenceToTranscriptAt = System.currentTimeMillis() }
        report("reportSilenceToTranscript", ms, null)
    }

    fun reportEndpoint(ms: Long, detector: String?) {
        if (ms in 0..MAX_SANE_MS) { accEndpointMs = ms; accEndpointDetector = detector; accEndpointAt = System.currentTimeMillis() }
        report("reportEndpoint", ms, detector)
    }

    /**
     * Emit a whole `voice_turn_timing` row for a NATIVE-owned turn (the VPC brain
     * loop). Attaches the STT and TTS(ttfa) stages only when they were reported
     * at/after [turnStartMs] — so a prior turn's stale measurement (e.g. a "miss"
     * turn that never spoke) can't bleed into this one — then clears them. tts_ms
     * and ttfa_ms both carry the synth-request→first-audio measurement (the JS
     * bridge computes e2e = stt + ttfa). Best-effort analytics: a missing sink or
     * a blank session_id drops silently and never affects the turn.
     */
    /**
     * Emit the row for a turn leaving through [exit], computing brain_ms from [brainStartMs].
     *
     * Lives here rather than at its four call sites for the same reason reportStt carries the
     * endpoint wait: VoicePipelineCoordinator.kt is over its file-size ceiling and the gate
     * (correctly) refuses to let a branch's growth be laundered into a re-baseline. The four exits
     * it serves — ha_command, miss, assist_fallback, no_credits — previously wrote NO row at all.
     */
    fun submitNativeExit(
        bd: BrainTurnBreakdown, exit: String, brainStartMs: Long,
        sessionId: String?, turnStartMs: Long, path: String, route: String?,
    ) {
        val ms = System.currentTimeMillis() - brainStartMs
        submitNativeTurn(sessionId, turnStartMs, ms, path, null, route, true, bd.fields(ms, exit))
    }

    fun submitNativeTurn(
        sessionId: String?, turnStartMs: Long, brainMs: Long?,
        path: String, model: String?, route: String?, success: Boolean,
        // Per-turn span breakdown from BrainTurnBreakdown.fields() — brain_client_ms,
        // brain_server_ms, network_ms, exec_ms, command_count, resolve_ms, turn_unattributed_ms
        // and the `exit` label. Optional so every existing caller is unchanged; absent → the row
        // looks exactly as it did before. ⚠️ Keys travel as-is and must ALSO be named in
        // native-stage-timing.js's logNativeTurn, which rebuilds the payload key by key and drops
        // silently whatever it does not name.
        extra: Map<String, Any>? = null,
    ) {
        val sink = evalSink
        // Taken BEFORE the early return so a dropped row also clears its timeline (VoiceTurnMarks).
        val marks = VoiceTurnMarks.take(turnStartMs)
        if (sessionId.isNullOrBlank() || sink == null) { clearTurn(); return }
        val sttMs = accSttMs?.takeIf { accSttAt >= turnStartMs }
        val sttEng = accSttEngine?.takeIf { accSttAt >= turnStartMs }
        val ttfaMs = accTtsMs?.takeIf { accTtsAt >= turnStartMs }
        val ttsEng = accTtsEngine?.takeIf { accTtsAt >= turnStartMs }
        // 🔴 FIXED 2026-09-29, same day it shipped, caught in John's first Samsung test run.
        // This was ungated, on the reasoning that the endpoint is reported before the transcript
        // and so might land before turnStartMs. That reasoning was wrong in the direction that
        // matters: reportEndpoint fires from reportStt at TRANSCRIPT DELIVERY, so it is always
        // within the turn — and leaving it ungated instead let a PREVIOUS turn's wait attach to
        // a later row. Observed: a turn with no stt_ms carrying endpoint_ms 1201, byte-identical
        // to the preceding turn's value, because the JS fast-path row consumes its own slot and
        // never calls clearTurn() on this accumulator. A stale-but-plausible latency number is
        // worse than a null: null reads as "not measured", 1201 reads as a measurement.
        val endpointMs = accEndpointMs?.takeIf { accEndpointAt >= turnStartMs }
        val endpointDet = accEndpointDetector?.takeIf { accEndpointAt >= turnStartMs }
        val silenceToTranscriptMs = accSilenceToTranscriptMs?.takeIf { accSilenceToTranscriptAt >= turnStartMs }
        clearTurn()
        val obj = org.json.JSONObject().apply {
            put("session_id", sessionId)
            put("path", path)
            if (model != null) put("model", model)
            if (route != null) put("route", route)
            if (sttMs != null) put("stt_ms", sttMs)
            if (sttEng != null) put("stt_engine", sttEng)
            if (brainMs != null && brainMs in 0..MAX_SANE_MS) put("brain_ms", brainMs)
            if (ttfaMs != null) { put("tts_ms", ttfaMs); put("ttfa_ms", ttfaMs) }
            if (ttsEng != null) put("tts_engine", ttsEng)
            if (endpointMs != null) put("endpoint_ms", endpointMs)
            if (endpointDet != null) put("endpoint_detector", endpointDet)
            if (silenceToTranscriptMs != null) put("silence_to_transcript_ms", silenceToTranscriptMs)
            extra?.forEach { (k, v) -> put(k, v) }
            if (marks != null) put("marks", marks)
            put("success", success)
        }
        // BUNDLE-EXEMPT: dashieVoiceTiming — timing telemetry only; guarded, nothing functional depends on it
        val js = """
            (function(){
              var p = ${obj};
              try {
                var o = document.getElementById('dashie-overlay');
                if (o && o.contentWindow && o.contentWindow.dashieVoiceTiming) { o.contentWindow.dashieVoiceTiming.logNativeTurn(p); return true; }
              } catch(e) {}
              try { if (window.dashieVoiceTiming) { window.dashieVoiceTiming.logNativeTurn(p); return true; } } catch(e) {}
              return false;
            })();
        """.trimIndent()
        try {
            sink(js)
            Log.d(TAG, "logNativeTurn session=$sessionId stt=$sttMs/$sttEng brain=$brainMs tts=$ttfaMs/$ttsEng")
        } catch (e: Exception) {
            Log.w(TAG, "native-turn timing eval failed: ${e.message}")
        }
    }

    private fun clearTurn() { accSttMs = null; accTtsMs = null; accEndpointMs = null; accEndpointDetector = null; accSilenceToTranscriptMs = null }

    private fun report(method: String, ms: Long, engine: String?) {
        if (ms < 0 || ms > MAX_SANE_MS) return
        val sink = evalSink ?: return
        // engine ids are our own constants/pref ids — strip anything that could break the literal
        val eng = (engine ?: "").replace(Regex("[^A-Za-z0-9_.:-]"), "")
        val payload = """{"ms":$ms,"engine":"$eng"}"""
        val js = """
            (function(){
              var p = $payload;
              try {
                var o = document.getElementById('dashie-overlay');
                if (o && o.contentWindow && o.contentWindow.dashieVoiceTiming) { o.contentWindow.dashieVoiceTiming.$method(p); return true; }
              } catch(e) {}
              try { if (window.dashieVoiceTiming) { window.dashieVoiceTiming.$method(p); return true; } } catch(e) {}
              return false;
            })();
        """.trimIndent()
        try {
            sink(js)
            Log.d(TAG, "$method ms=$ms engine=$eng")
        } catch (e: Exception) {
            Log.w(TAG, "stage-timing eval failed: ${e.message}")
        }
    }
}
