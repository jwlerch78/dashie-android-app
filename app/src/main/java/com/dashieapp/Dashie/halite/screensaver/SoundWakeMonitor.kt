package com.dashieapp.Dashie.halite.screensaver

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.dashieapp.Dashie.audio.SharedAudioBuffer
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.wakeword.NoiseFloorTracker
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Voice (sound level) screen wake — WAKE PATH 6 (see `.reference/CAMERA_WAKE_PATHS.md`).
 *
 * Reads the mic buffer the voice controller owns ([bufferProvider]; voice's capture, or the
 * mic-only one when voice is off) every 100 ms, measures each chunk's level in dB ABOVE the room's
 * own floor ([NoiseFloorTracker], 10th percentile over ~30 s), and asks for a wake when the level
 * stays at or above the calibrated `soundWakeDb` for [SUSTAIN_MS].
 *
 * ## Why these gates
 * - **Display off, or a screensaver showing — never a visible dashboard.** Sound is AMBIENT, like the
 *   light sensor: it must never POSTPONE sleep, or a tablet in an occupied room would never sleep (R1).
 *   It may DISMISS a screensaver that is already running (John, 2026-10-03: "photo screensaver should
 *   be dismissible by sound") — that is presence → show the dashboard, what camera wake does. Both go
 *   through `onExternalMotionWake(presence = false)`, which resets the timer only when dimmed.
 * - **Silent while the tablet plays audio** (`AudioManager.isMusicActive`: Dashie's music, its TTS,
 *   any app). Otherwise the tablet's own speaker wakes it, and that audio would also pollute the floor.
 * - **Relative to the floor, not absolute dBFS:** mic gain differs wildly across the Samsung, the
 *   Mios and an Echo Show; the floor cancels most of that.
 *
 * ⚠️ The sleep-schedule gate and power-button grace are applied by the shared wake routine, as for
 * the camera. Path 5 (wake word) deliberately omits them because a wake word is an explicit
 * request; this path is ambient, so it keeps them. Do not "align" the two.
 */
class SoundWakeMonitor(
    context: Context,
    private val prefs: ScreensaverPreferences,
    private val bufferProvider: () -> SharedAudioBuffer?,
    /** (wanted, reason) → the voice controller's mic-only capture. */
    private val micDemand: (Boolean, String) -> Unit,
    /** True when sound may act: display off, or a screensaver showing. False while the dashboard is up. */
    private val canWake: () -> Boolean,
    private val onWake: () -> Unit,
) {
    companion object {
        private const val TAG = "SoundWake"
        private const val CHUNK = 1600            // 100 ms at 16 kHz
        private const val TICK_MS = 100L
        const val SUSTAIN_MS = 300L
        private const val COOLDOWN_MS = 3_000L
        /**
         * Below this a chunk is DIGITAL silence, not a quiet room (a real mic never reads ~-100 dBFS).
         * Android delivers exact zeros when it SILENCES a recorder — e.g. a second app recording at the
         * same time (seen 2026-10-03: the `.local` flavor's capture silenced `.staging` once the Samsung
         * dozed). Zeros recorded into the floor drag it to -120 dB, and the next real sound then reads
         * +45 dB and wakes the screen on nothing. So silence is neither floor nor trigger — and is loud.
         */
        private const val SILENCE_RMS = 1e-5f

        /** The live monitor, for the calibration screen (a separate activity). Set by the wiring. */
        @Volatile var instance: SoundWakeMonitor? = null
    }

    /** One reading for the calibration graph: dB above the floor, or null while the floor settles. */
    fun interface LevelListener { fun onLevel(dbAboveFloor: Double?, wouldWake: Boolean) }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val floor = NoiseFloorTracker()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    // Loop state — touched only on the monitor thread.
    private var buffer: SharedAudioBuffer? = null
    private var position = 0L
    private var aboveSinceMs = 0L
    private var lastWakeMs = 0L
    private var noBufferLogged = false
    private var silenceLogged = false
    private var lastFloorLogMs = 0L

    @Volatile private var calibration: LevelListener? = null
    @Volatile private var calibrationThresholdDb: Int? = null

    private val enabled get() = prefs.motionWakeMode == WakeModes.VOICE

    /** Re-read the mode and start or stop. Call on mode change, voice off, and resume. */
    fun refresh(reason: String) {
        val wanted = enabled || calibration != null
        micDemand(wanted, "sound wake: $reason")
        if (wanted && thread == null) start(reason) else if (!wanted && thread != null) stop(reason)
    }

    /** Calibration: run (even if Voice is not the chosen mode) and stream levels to [listener]. */
    fun beginCalibration(listener: LevelListener) {
        calibration = listener
        refresh("calibration opened")
    }

    /** The threshold the user is dragging right now, so "would wake" follows the slider. */
    fun setCalibrationThreshold(db: Int?) { calibrationThresholdDb = db }

    fun endCalibration() {
        calibration = null
        calibrationThresholdDb = null
        refresh("calibration closed")
    }

    /** Wiring is being rebuilt (activity recreate): stop this instance's loop and calibration. */
    fun shutdown(reason: String) {
        calibration = null
        calibrationThresholdDb = null
        if (thread != null) stop(reason)
    }

    private fun start(reason: String) {
        val t = HandlerThread("SoundWake").also { it.start() }
        thread = t
        handler = Handler(t.looper).also { it.post(tick) }
        Log.i(TAG, "SOUND_WAKE_MONITOR start ($reason) threshold=${prefs.soundWakeDb}dB")
    }

    private fun stop(reason: String) {
        handler?.removeCallbacksAndMessages(null)
        thread?.quitSafely()
        thread = null
        handler = null
        Log.i(TAG, "SOUND_WAKE_MONITOR stop ($reason)")
    }

    private val tick = object : Runnable {
        override fun run() {
            try { step() } catch (e: Exception) { Log.w(TAG, "DROP: sound wake tick failed: ${e.message}") }
            handler?.postDelayed(this, TICK_MS)
        }
    }

    private fun step() {
        val buf = bufferProvider()
        if (buf == null) {
            if (!noBufferLogged) PersistentLog.warn("SOUND_WAKE", "DROP: no mic buffer — Voice wake cannot hear anything")
            noBufferLogged = true
            return
        }
        noBufferLogged = false
        if (buf !== buffer) { buffer = buf; position = buf.getCurrentPosition() }  // voice ↔ mic-only swap

        val now = SystemClock.elapsedRealtime()
        val ownAudio = audioManager.isMusicActive
        while (buf.getCurrentPosition() - position >= CHUNK) {
            val chunk = buf.readFrom(position, CHUNK)
            position += CHUNK
            evaluate(rms(chunk), now, ownAudio)
        }
    }

    private fun evaluate(rms: Float, now: Long, ownAudio: Boolean) {
        if (rms < SILENCE_RMS) {
            if (!silenceLogged) PersistentLog.warn("SOUND_WAKE",
                "DROP: mic is delivering digital silence — Android silenced the recording (another app recording?)")
            silenceLogged = true
            aboveSinceMs = 0L
            calibration?.onLevel(null, false)
            return
        }
        if (silenceLogged) Log.i(TAG, "SOUND_WAKE mic audio resumed after digital silence")
        silenceLogged = false
        if (!ownAudio) floor.record(rms, now)
        val floorRms = floor.floor(now)
        // The ABSOLUTE floor, once a minute: the only number a daytime re-check can compare against
        // (a dB-above-floor reading means nothing without the floor it is above). Mic-gain dependent,
        // so compare it on the same device only.
        if (floorRms != null && now - lastFloorLogMs >= 60_000L) {
            lastFloorLogMs = now
            Log.i(TAG, "SOUND_WAKE_FLOOR floor=${"%.1f".format(toDb(floorRms))}dBFS threshold=${prefs.soundWakeDb}dB")
        }
        val level = floorRms?.let { toDb(rms) - toDb(it) }
        val threshold = calibrationThresholdDb ?: prefs.soundWakeDb
        val above = level != null && level >= threshold && !ownAudio
        aboveSinceMs = if (above) (if (aboveSinceMs == 0L) now else aboveSinceMs) else 0L
        val sustained = above && now - aboveSinceMs >= SUSTAIN_MS
        calibration?.onLevel(level, sustained)

        if (!sustained || !enabled || now - lastWakeMs < COOLDOWN_MS || !canWake()) return
        lastWakeMs = now
        aboveSinceMs = 0L
        Log.i(TAG, "SOUND_WAKE level=${"%.1f".format(level)}dB threshold=${threshold}dB " +
            "floor=${"%.1f".format(floorRms?.let { toDb(it) } ?: Double.NaN)}dBFS")
        onWake()
    }

    private fun rms(samples: FloatArray): Float {
        var sum = 0.0
        for (s in samples) sum += s * s
        return sqrt(sum / samples.size.coerceAtLeast(1)).toFloat()
    }

    private fun toDb(rms: Float): Double = 20 * log10(rms.coerceAtLeast(1e-6f).toDouble())
}
