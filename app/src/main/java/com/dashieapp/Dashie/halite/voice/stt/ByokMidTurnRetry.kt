package com.dashieapp.Dashie.halite.voice.stt

import android.os.Handler
import android.os.SystemClock

/**
 * ONE retry on the household's own key when a BYOK voice-input socket dies AFTER `ready` (John 2026-10-12, via O:
 * "Yes - agree with that rec. Retry the key first.").
 *
 * Why: ruling A ("Yes - A") stopped a dead BYOK socket from being rescued on Dashie credits (it is not the key's
 * fault), so the turn simply died (S2 §10: `WebSocket error: null` 0.6 s after `ready`). FB20 already reconnects once,
 * but only BEFORE `ready`. This is FB20 extended past `ready`: no credits spent, and the turn survives.
 *
 * Owned here, so [DeepgramSttProvider] (already ~600 lines) only calls in:
 *  - [shouldRetry]: transport death only (`onFailure`), on the BYOK rung, after `ready`, before a final, once.
 *    NOT a server `error` frame (the server already classified it) and NOT a mint failure (KeyFaultPolicy answers it).
 *  - the replay buffer: audio sent on the live socket since the last `is_final`. That audio went to Google on the dead
 *    socket and is lost with it; finalized text survives (accumulatedTranscript is not cleared on connect).
 *  - the deadline: armed only once the user has STOPPED speaking (Finalize sent) while the retry is still not ready.
 *    Before that the mic is buffering and a slow reconnect costs the user nothing (O's suggestion, adopted).
 *
 * 📏 [DEADLINE_MS] = 2 500 ms, DERIVED, not guessed (O's condition 1): staging `voice_turn_timing.marks.stt_open`
 * (anchor → `ready`, which CONTAINS the whole reconnect path: token + WS open + ready, plus session start) over all
 * 33 rows on record, 2026-10-07..12, two staging tablets: p50 817, p90 1 191, p95 1 551, max 2 055 ms. The retry's own
 * path is shorter (a held token, no session start: two logcat samples show WS open → ready ≈ 285 ms). 2 500 = the
 * observed max + ~20 %. ⚠️ n = 33 on two devices: re-derive from `BYOK_RETRY: ready after` lines once on hardware.
 */
internal class ByokMidTurnRetry(
    private val handler: Handler,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    companion object {
        const val DEADLINE_MS = 2_500L
        /** Same bound as FB20's gap buffer: ~40 s of 100 ms chunks. The turn's recording ceiling is far below it. */
        const val MAX_REPLAY_CHUNKS = 400

        fun shouldRetry(isByok: Boolean, ready: Boolean, hadFinal: Boolean, alreadyUsed: Boolean): Boolean =
            isByok && ready && !hadFinal && !alreadyUsed

        /**
         * DEBUG-ONLY fault seam. Written ONLY by `ByokSocketKillReceiver` (src/debug): never set in a release build, so
         * R8 drops the call. Invoked at every BYOK `ready` (the retry's too) with a function that kills THAT socket if
         * it is still the session's live one, and says whether it did.
         */
        @Volatile internal var debugOnByokReady: ((killSocket: () -> Boolean) -> Unit)? = null
    }

    /** The one retry has been spent this session (it also disables FB20, so a turn never opens more than 3 sockets). */
    var used = false; private set
    /** Between the death and the retry socket's `ready`. */
    var active = false; private set
    private var startedAt = 0L
    private var deadline: Runnable? = null
    private val replay = ArrayList<ByteArray>()

    fun reset() { used = false; active = false; cancelDeadline(); synchronized(replay) { replay.clear() } }

    /** Audio that went out on the live socket. Kept until the next final. */
    fun record(chunk: ByteArray) {
        if (active) return
        synchronized(replay) { if (replay.size < MAX_REPLAY_CHUNKS) replay.add(chunk) }
    }

    fun clearOnFinal() = synchronized(replay) { replay.clear() }

    /** Starts the retry; returns the audio to resend first, in order. */
    fun begin(): List<ByteArray> {
        used = true; active = true; startedAt = now()
        return synchronized(replay) { replay.toList().also { replay.clear() } }
    }

    /** Arm once the user has stopped speaking while the retry is still not ready. Idempotent. */
    fun armDeadline(onExpire: () -> Unit) {
        if (!active || deadline != null) return
        deadline = Runnable { deadline = null; if (active) onExpire() }.also { handler.postDelayed(it, DEADLINE_MS) }
    }

    /** The retry socket said `ready`. Returns how long the retry took (for the BYOK_RETRY line). */
    fun onReady(): Long { active = false; cancelDeadline(); return now() - startedAt }

    fun cancelDeadline() { deadline?.let { handler.removeCallbacks(it) }; deadline = null }
}
