package com.dashieapp.Dashie.audio

import android.os.SystemClock
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * Notices when Android SILENCES our recording — observability only, changes nothing.
 *
 * Found on the Samsung (Android 14), 2026-10-03: with a second app also recording, Android hands
 * Dashie exact zeros once the tablet dozes (`dumpsys audio` → `silenced:true`, back to false on
 * wake). The capture keeps "running", the wake-word detector keeps scoring zeros, and "Hey Dashie"
 * is deaf with nothing in any log. A real mic never produces a run of exact zeros, so two seconds
 * of them is a reliable tell.
 *
 * Standing rule 2: a mic that went deaf is a silent drop of every voice command until now.
 */
class SilencedCaptureWatch(private val chunksToFlag: Int = 20) {   // 20 × 100 ms = 2 s

    private var zeroChunks = 0
    private var silencedSinceMs = 0L

    fun onChunk(samples: ShortArray, count: Int) {
        var allZero = true
        for (i in 0 until count) if (samples[i].toInt() != 0) { allZero = false; break }

        if (allZero) {
            if (++zeroChunks == chunksToFlag) {
                silencedSinceMs = SystemClock.elapsedRealtime()
                PersistentLog.warn("MIC", "DROP: MIC_SILENCED — capture is delivering digital silence " +
                    "(Android silenced the recording: another app recording, or background mic restriction). " +
                    "Wake word and Voice wake cannot hear until it resumes")
            }
            return
        }
        if (silencedSinceMs != 0L) {
            val secs = (SystemClock.elapsedRealtime() - silencedSinceMs) / 1000
            PersistentLog.warn("MIC", "MIC_UNSILENCED — real audio again after ~${secs}s of digital silence")
            silencedSinceMs = 0L
        }
        zeroChunks = 0
    }
}
