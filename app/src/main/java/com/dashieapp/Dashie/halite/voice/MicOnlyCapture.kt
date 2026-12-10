package com.dashieapp.Dashie.halite.voice

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.audio.AudioCaptureService
import com.dashieapp.Dashie.audio.SharedAudioBuffer
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * The microphone WITHOUT the assistant — for Voice (sound level) screen wake when voice is off.
 *
 * John, 2026-10-03: *"Why wouldn't we start the mic the same way we do with voice?"* — so this is
 * the same [AudioCaptureService] → [SharedAudioBuffer] pair voice builds, and it is held by
 * [HaliteVoiceController], the one owner of the mic. It runs ONLY while voice is not running:
 * voice stops it before building its own capture (Android allows one recorder at a time), and
 * the controller's [HaliteVoiceController.micBuffer] serves whichever buffer is live, so a reader
 * never needs to know which one it got.
 *
 * No wake word, no pipeline, no upload: audio goes into the 5 s ring buffer and nowhere else.
 */
class MicOnlyCapture(private val context: Context) {

    companion object {
        private const val TAG = "MicOnly"
    }

    @Volatile
    var buffer: SharedAudioBuffer? = null
        private set
    private var capture: AudioCaptureService? = null

    val isRunning: Boolean get() = capture != null

    fun start(reason: String) {
        if (capture != null) return
        val b = SharedAudioBuffer(sampleRate = 16000, durationSeconds = 5.0f)
        val c = AudioCaptureService(context, b).apply {
            onError = { error ->
                // Loud, standing rule 2: a mic that silently failed is a wake source that silently
                // never fires (permission revoked, audio HAL held by RTSP, …).
                PersistentLog.warn("MIC", "DROP: mic-only capture failed ($reason): $error")
            }
        }
        if (!c.start()) {
            PersistentLog.warn("MIC", "DROP: mic-only capture NOT started ($reason)")
            c.shutdown()
            return
        }
        capture = c
        buffer = b
        Log.i(TAG, "MIC_ONLY_START ($reason)")
    }

    fun stop(reason: String) {
        val c = capture ?: return
        c.stop()
        c.shutdown()
        capture = null
        buffer = null
        Log.i(TAG, "MIC_ONLY_STOP ($reason)")
    }
}
