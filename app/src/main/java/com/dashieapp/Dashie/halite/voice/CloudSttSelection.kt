package com.dashieapp.Dashie.halite.voice

import android.util.Log

/**
 * DIAGNOSTIC ONLY: records which engine the server reported for Dashie-cloud STT
 * (`runtime_config.cloud_stt_provider`). **The server, not the device, acts on it.** `deepgram-stt-stream`
 * serves the session from Gemini when the knob says 'gemini' (7045b5fac), so every device, mode and APK
 * follows it from turn 1, with nothing for the device to choose.
 *
 * BACKLOG 222 (2026-10-09). This object used to steer the device's STT chain (`usesGemini` →
 * GEMINI_STREAM-led). That read happened once, at coordinator init, before any report could land, so the
 * branch never ran in the cascade. It was removed instead of fixed: one vendor seam, on the server. ⚠️ Nothing
 * may read [current] to pick an engine. If the device ever needs a Gemini-specific chain, that is a new
 * feature, and it must re-resolve per session (see 222).
 *
 * Writers: the `X-Dashie-Cloud-Stt` header on `voice-conversation` turns ([BrainConverseClient]), and
 * `cloud_stt` on the `issue-stt-token` response ([com.dashieapp.Dashie.halite.voice.stt.SttSessionTokenClient]).
 * It's in-memory, with no prefs key. Its value is the log line, which tells you what the server was serving.
 */
object CloudSttSelection {
    private const val TAG = "CloudSttSelection"
    const val DEEPGRAM = "deepgram"
    const val GEMINI = "gemini"

    @Volatile var current: String = DEEPGRAM
        private set

    /** Apply a reported value. Absent (old server) → no-op; unknown → keep the current one, loudly. */
    fun apply(reported: String?) {
        val v = reported?.trim()?.lowercase() ?: return
        if (v.isEmpty()) return
        if (v != DEEPGRAM && v != GEMINI) {
            Log.w(TAG, "DROP: cloud-stt-unknown-value '$v' — keeping '$current'")
            return
        }
        if (v != current) Log.i(TAG, "Dashie-cloud STT engine: $current → $v (reported by the server; the server serves it)")
        current = v
    }

    /** Test seams (plain-JUnit callers: no android.util.Log). */
    internal fun resetForTest() { current = DEEPGRAM }
    internal fun setForTest(value: String) { current = value }
}
