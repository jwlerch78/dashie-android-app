package com.dashieapp.Dashie.halite.kidfriends

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.voice.stt.DeepgramSttProvider
import com.dashieapp.Dashie.halite.voice.stt.SttConfig
import com.dashieapp.Dashie.halite.voice.stt.SttListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One kid utterance → text, for "Talk to a friend", WITHOUT the voice pipeline.
 *
 * Why it exists (Fire, 2026-10-04): the talk screen used `DashieNative.startManualRecording`, which is
 * `voiceAssistant()?.…recordingManager?.startRecording` — and that recordingManager is created only when the
 * WAKE-WORD pipeline initializes (VoiceAssistantCoordinator.initializeWakeWord). On a tablet whose household never
 * set up voice it was a silent no-op and the screen sat on "Listening…". John: "no voice code. It's a plus feature."
 *
 * So this owns its own [AudioRecord] (16 kHz mono PCM16, 100 ms chunks) and its own [DeepgramSttProvider] — the same
 * edge-function proxy the pipeline uses (no key on device), authenticated with the account JWT. It ends on the
 * provider's final result / no-speech / error, or at [maxSeconds]. Exactly one of onFinal / onError is called, once.
 */
class KidFriendCapture(
    private val context: Context,
    private val bearer: () -> String?,
) {
    companion object {
        private const val TAG = "KidFriendCapture"
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_BYTES = SAMPLE_RATE * 2 / 10   // 100 ms of 16-bit mono
        /**
         * No word heard this long after the mic opens ⇒ end as silence (the talk screen PAUSES; one tap resumes).
         * ⚠️ A MASK, not a repair: on the Fire (2026-10-04) a silent STT socket held open dropped at ~10.5 s with
         * OkHttp "Connection error: null" — not a proxy close (deepgram-stt-stream has no idle logic and never logged
         * "Deepgram WebSocket closed"); a worker "shutdown" at 19:00:10.146Z is an unattributed lead. Ending first
         * at 8 s makes that drop unobservable from here. Repro + timings: dashieapp_staging traps file entry 145 (NOT 135 - the vc324 pin comment says 135 in error).
         */
        const val NO_SPEECH_MS = 8_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var active: Session? = null

    private inner class Session(val onFinal: (String) -> Unit, val onError: (String) -> Unit) {
        val done = AtomicBoolean(false)
        var recorder: AudioRecord? = null
        var provider: DeepgramSttProvider? = null
        @Volatile var lastInterim = ""

        fun finish(text: String?, error: String?) {
            if (!done.compareAndSet(false, true)) return
            try { recorder?.stop() } catch (_: Exception) {}
            try { recorder?.release() } catch (_: Exception) {}
            try { provider?.release() } catch (_: Exception) {}
            if (active === this) active = null
            if (error != null) {
                PersistentLog.warn("KIDFRIEND", "DROP: KIDFRIEND capture failed: $error")
                onError(error)
            } else {
                PersistentLog.info("KIDFRIEND", "KIDFRIEND capture done (${text?.length ?: 0} chars)")
                onFinal(text ?: "")
            }
        }
    }

    @SuppressLint("MissingPermission") // checked explicitly below; a denial is reported, not thrown
    fun start(maxSeconds: Int, onFinal: (String) -> Unit, onError: (String) -> Unit) {
        cancel()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            PersistentLog.warn("KIDFRIEND", "DROP: KIDFRIEND capture refused - RECORD_AUDIO not granted")
            onError("mic-permission")
            return
        }
        val session = Session(onFinal, onError)
        active = session
        job = scope.launch {
            val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, CHUNK_BYTES * 4))
            } catch (e: Exception) {
                session.finish(null, "mic-unavailable: ${e.message}"); return@launch
            }
            session.recorder = rec
            if (rec.state != AudioRecord.STATE_INITIALIZED) { session.finish(null, "mic-busy"); return@launch }

            val stt = DeepgramSttProvider()
            session.provider = stt
            stt.initialize(SttConfig(endOfSpeechTimeoutMs = 1000))
            stt.credentialProvider = bearer
            stt.startSession(object : SttListener {
                override fun onSessionStarted() {}
                override fun onInterimResult(text: String) { session.lastInterim = text }
                override fun onFinalResult(text: String) { session.finish(text.ifBlank { session.lastInterim }, null) }
                override fun onNoSpeechDetected() { session.finish("", null) }
                override fun onError(error: String, isRecoverable: Boolean) {
                    // The server-side drop on a silent socket (see NO_SPEECH_MS) reads to the kid as silence, not a
                    // failure. Loud on purpose: this DROP: is the only sign the server drop is still happening.
                    if (error.startsWith("Connection error") && session.lastInterim.isBlank()) {
                        PersistentLog.warn("KIDFRIEND", "DROP: KIDFRIEND STT socket dropped before any speech ($error) - resolving as silence")
                        session.finish("", null)
                    } else session.finish(null, "stt: $error")
                }
                override fun onSessionEnded() { session.finish(session.lastInterim, null) }
            })

            rec.startRecording()
            PersistentLog.info("KIDFRIEND", "KIDFRIEND capture started (max ${maxSeconds}s)")
            val startedAt = System.currentTimeMillis()
            val deadline = startedAt + maxSeconds * 1000L
            val chunk = ByteArray(CHUNK_BYTES)
            while (isActive && !session.done.get() && System.currentTimeMillis() < deadline) {
                if (session.lastInterim.isBlank() && System.currentTimeMillis() - startedAt > NO_SPEECH_MS) {
                    PersistentLog.info("KIDFRIEND", "KIDFRIEND no speech in ${NO_SPEECH_MS / 1000}s - ending as silence")
                    session.finish("", null); return@launch
                }
                val n = rec.read(chunk, 0, chunk.size)
                if (n > 0) stt.streamAudio(chunk.copyOf(n))
                else if (n < 0) { session.finish(null, "mic-read-$n"); return@launch }
            }
            if (!session.done.get()) {
                // Hit the cap without a final: ask for one; the listener (or this fallback) finishes it.
                stt.endAudioStream()
                kotlinx.coroutines.delay(2500)
                session.finish(session.lastInterim, null)
            }
        }
    }

    /** Leaving the talk screen: stop the mic now; neither callback fires. */
    fun cancel() {
        val s = active ?: return
        s.done.set(true)
        try { s.provider?.cancelSession() } catch (_: Exception) {}
        try { s.recorder?.stop() } catch (_: Exception) {}
        try { s.recorder?.release() } catch (_: Exception) {}
        try { s.provider?.release() } catch (_: Exception) {}
        active = null
        job?.cancel()
        PersistentLog.info("KIDFRIEND", "KIDFRIEND capture cancelled")
    }
}
