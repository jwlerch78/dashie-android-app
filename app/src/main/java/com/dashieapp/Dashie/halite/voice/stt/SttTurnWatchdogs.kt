package com.dashieapp.Dashie.halite.voice.stt

import android.os.Handler

/**
 * The two device-side turn timers of a streaming STT session, extracted from [DeepgramSttProvider]
 * (HV, 2026-10-09) so that provider stays under its 600-line ceiling. A pure move: same timeouts,
 * same handler, same cancel semantics. What a timer DOES when it fires stays in the provider (it
 * reads and ends the provider's session), passed in as [Runnable] bodies.
 *
 *  - silence: [SILENCE_TIMEOUT_MS] after the last interim, finalize what was heard (timer #4 in
 *    HV-status's timer map). Re-armed on every interim.
 *  - final-result: [FINAL_RESULT_TIMEOUT_MS] after Finalize, synthesize the final if none came
 *    (timer #3).
 */
internal class SttTurnWatchdogs(private val handler: Handler) {

    companion object {
        /** End the session after 2 s of silence after speech. */
        const val SILENCE_TIMEOUT_MS = 2000L
        const val FINAL_RESULT_TIMEOUT_MS = 1200L
    }

    private var silence: Runnable? = null
    private var finalResult: Runnable? = null

    fun resetSilence(onFire: () -> Unit) {
        cancelSilence()
        silence = Runnable(onFire).also { handler.postDelayed(it, SILENCE_TIMEOUT_MS) }
    }

    fun cancelSilence() {
        silence?.let { handler.removeCallbacks(it); silence = null }
    }

    fun startFinalResult(onFire: () -> Unit) {
        cancelFinalResult()
        finalResult = Runnable(onFire).also { handler.postDelayed(it, FINAL_RESULT_TIMEOUT_MS) }
    }

    fun cancelFinalResult() {
        finalResult?.let { handler.removeCallbacks(it); finalResult = null }
    }
}
