package com.dashieapp.Dashie.halite.voice.stt

import android.os.SystemClock
import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import java.util.concurrent.atomic.AtomicLong

/**
 * One streaming STT turn's timing + end-cause diagnostics, extracted from [DeepgramSttProvider]
 * (HV, 2026-10-09) so that provider stays under its 600-line ceiling. A pure move: the markers and
 * their formats are byte-identical to what the provider logged before.
 *
 * DG_TIMING (HV, 2026-10-07): Deepgram's own latency method — audio cursor (seconds SENT) minus
 * transcript cursor (start+duration of the latest result) — plus wall time since the session
 * began, so one turn shows whether the connect delay is hidden by the user's post-wake pause or
 * carried to the final. https://developers.deepgram.com/docs/measuring-streaming-latency
 *
 * STT_END (HV, 2026-10-09): WHICH timer ended the turn, PERSISTED. Every other line here is
 * d/i/w, which never reaches PersistentLog — so a soak turn older than the logcat buffer (~10 min
 * on the Samsung) could not be classified at all: 2 of 4 no-final Gemini sessions on 10-09 were
 * lost that way. [endReason] is set immediately before each end path; [logEnd] runs once, in the
 * provider's endSession().
 *
 * @param endpointLabel the device-side endpoint only. Under the server-side swap,
 *   deepgram-stt-stream can be SERVED by Gemini (cloud_stt_provider) — the engine is
 *   token_usage.model, not this.
 */
internal class SttTurnTelemetry(private val tag: String, private val endpointLabel: String) {

    @Volatile private var sessionStartedAtMs = 0L
    private val audioBytesSent = AtomicLong(0)

    var endReason = "unset"
    var endWords = 0

    private val sinceStartMs: Long get() = SystemClock.elapsedRealtime() - sessionStartedAtMs

    /** linear16 @ 16 kHz mono = 32 bytes per ms. */
    val sentMs: Long get() = audioBytesSent.get() / 32

    fun begin() {
        sessionStartedAtMs = SystemClock.elapsedRealtime()
        audioBytesSent.set(0)
        endReason = "unset"
        endWords = 0
    }

    fun addSent(bytes: Int) { audioBytesSent.addAndGet(bytes.toLong()) }

    fun logReady() { Log.i(tag, "DG_TIMING: ready sinceStart=${sinceStartMs}ms") }

    /**
     * sent > sinceStart ⇒ the post-wake backlog went out in a burst. lag = sent − transcribed
     * (Deepgram's metric). sinceStart − transcribed ≈ how far the transcript trails real time,
     * since audio offset 0 is the wake-word position the pump started reading from.
     */
    fun logResult(startSec: Double, durationSec: Double, isFinal: Boolean, speechFinal: Boolean, transcript: String) {
        val sentMs = this.sentMs
        val transcribedMs = ((startSec + durationSec) * 1000).toLong()
        val sinceStartMs = this.sinceStartMs
        Log.i(tag, "DG_TIMING: sinceStart=${sinceStartMs}ms sent=${sentMs}ms transcribed=${transcribedMs}ms " +
            "lag=${sentMs - transcribedMs}ms behindRealtime=${sinceStartMs - transcribedMs}ms " +
            "final=$isFinal speechFinal=$speechFinal words=${transcript.split(' ').size}")
    }

    fun logEnd(finalizeSent: Boolean, endpointingMs: Int) {
        PersistentLog.info(tag, "STT_END: by=$endReason endpoint=$endpointLabel " +
            "sinceStart=${sinceStartMs}ms " +
            "sent=${sentMs}ms words=$endWords finalizeSent=$finalizeSent " +
            "endpointing=${endpointingMs}ms")
    }
}
