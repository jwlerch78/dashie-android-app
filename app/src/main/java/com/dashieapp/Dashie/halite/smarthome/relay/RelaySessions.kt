package com.dashieapp.Dashie.halite.smarthome.relay

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList

/**
 * The live remote sessions on this tablet and every rule that ENDS one (relay structure §2, §5; John 10-15: three viewers).
 * Admission ([RelayAdmission]) decides who may start; this decides who may continue. Driven by [tick] with the caller's
 * clock rather than its own threads, so every timing rule is a plain unit test.
 *
 * Ends, each logged `SMARTHOME_RELAY_ENDED reason=<wire>` and handed to [onEnd] exactly once:
 * - `busy`: the viewer cap counts DTLS-COMPLETE sessions only (gap 3), so a replayed or abandoned offer never holds a
 *   slot; a session that completes DTLS when [maxViewers] already have is ended.
 * - `no_bytes_sent`: admitted but go2rtc reported zero bytes sent to the viewer within [SEND_DEADLINE_MS]. That is ALL it
 *   measures: ICE failing, DTLS failing, a failed camera pull and a never-attached consumer look identical here. Renamed
 *   from `dtls_timeout` (D-295, 10-18), which asserted one of those four causes (trap 302) [proposed deadline; a slow
 *   cellular TURN tail may move it].
 * - `signalling_lost`: the WebView transport said so, or missed [MAX_HEARTBEAT_MISSES] heartbeats. Heartbeats are only
 *   expected while a session is up (O: no standing timer on a kid tablet's boot path).
 * - re-check (gap 1): one fetch per [RelayAdmission.RECHECK_INTERVAL_MS] for ALL sessions; `recheck_unreachable` on the
 *   second unanswered fetch in a row, `revoked` / `kid_off` / `not_household` at once.
 */
class RelaySessions(
    private val keys: () -> List<HouseholdKeyList.Key>?,
    private val onEnd: (Session, String) -> Unit,
    private val maxViewers: Int = MAX_VIEWERS,
) {
    class Session internal constructor(val id: String, val deviceId: String, val cameraRef: String, val startedAt: Long) {
        /**
         * When go2rtc first reported bytes SENT to this viewer (the PLAYING latch). NOT a DTLS handshake, despite the name:
         * the name predates D-295 and is kept because it is internal and off the wire. Never read it as "DTLS completed".
         */
        var dtlsAt: Long? = null; internal set
        /** D-301: media readable but not moving. A stalled session is not counted in [viewers]. */
        var stalled = false; internal set
        internal val recheck = RelayAdmission.Recheck(deviceId)
    }

    private val live = LinkedHashMap<String, Session>()
    private var lastHeartbeat = 0L
    private var lastRecheck = 0L

    val sessions: List<Session> get() = live.values.toList()
    /** Sessions go2rtc has sent bytes to ([Session.dtlsAt] set) that are not STALLED (D-301): three frozen cameras must not refuse everyone `busy`. */
    val viewers: Int get() = live.values.count { it.dtlsAt != null && !it.stalled }
    /** Admitted, nothing sent yet. */
    private val pending: Int get() = live.values.count { it.dtlsAt == null }
    private val stalledCount: Int get() = live.values.count { it.stalled }

    /**
     * After admission. Null (and nothing held) when the viewer cap is full, the PENDING slots are full (so offers can't
     * queue unbounded), or [LIVE_CEILING] is reached. D-303: the pending bound counts pending sessions only. It used to be
     * `live.size`, so stalled sessions (never ended, John 10-18) filled it, and six of them refused everyone.
     */
    fun start(id: String, deviceId: String, cameraRef: String, now: Long): Session? {
        if (pending >= maxViewers * 2 || viewers >= maxViewers || live.size >= LIVE_CEILING) {
            PersistentLog.warn(TAG, "SMARTHOME_RELAY_REFUSED reason=busy device=${deviceId.take(64)} viewers=$viewers pending=$pending stalled=$stalledCount")
            return null
        }
        if (live.isEmpty()) { lastHeartbeat = now; lastRecheck = now }
        return Session(id, deviceId, cameraRef, now).also { live[id] = it }
    }

    /** The media path reports a completed DTLS handshake: only now does the session take a viewer slot. */
    fun dtlsComplete(id: String, now: Long) {
        val s = live[id]
        if (s == null) { PersistentLog.warn(TAG, "DROP: SMARTHOME_RELAY dtls for unknown session=$id"); return }
        if (s.dtlsAt != null) return
        if (viewers >= maxViewers) return end(s, BUSY)
        s.dtlsAt = now
        PersistentLog.info(TAG, "SMARTHOME_RELAY_PLAYING session=$id ref=${s.cameraRef} viewers=$viewers")
    }

    /** Media says the session's sender stopped (true) or moved again (false). Only transitions are logged, with the count. */
    fun stalled(id: String, on: Boolean) {
        val s = live[id] ?: return
        if (s.dtlsAt == null || s.stalled == on) return
        s.stalled = on
        // Whole literals, not "SMARTHOME_RELAY_${...}": an interpolated marker cannot be grepped in a built dex (O 10-18).
        if (on) PersistentLog.info(TAG, "SMARTHOME_RELAY_STALLED session=$id ref=${s.cameraRef} viewers=$viewers")
        else PersistentLog.info(TAG, "SMARTHOME_RELAY_RESUMED session=$id ref=${s.cameraRef} viewers=$viewers")
        // A recovered stall can take the count past the cap. Allowed (ending a recovered stream to fix a count is the
        // overshoot), but never invisible: a breach nobody can see reads the same as a cap that does not work.
        if (!on && viewers > maxViewers) PersistentLog.info(TAG, "SMARTHOME_RELAY_OVER_CAP viewers=$viewers max=$maxViewers (a stalled session resumed; nothing ended)")
    }

    fun heartbeat(now: Long) { lastHeartbeat = now }

    fun signallingLost(reason: String) {
        PersistentLog.warn(TAG, "SMARTHOME_RELAY signalling lost: $reason")
        live.values.toList().forEach { end(it, SIGNALLING_LOST) }
    }

    fun stop(id: String, reason: String) { live[id]?.let { end(it, reason) } }

    /** Call often (every second is plenty). Applies every timing rule against [now]. */
    fun tick(now: Long) {
        if (live.isEmpty()) return
        live.values.filter { it.dtlsAt == null && now - it.startedAt > SEND_DEADLINE_MS }.forEach { end(it, NO_BYTES_SENT) }
        if (live.isNotEmpty() && now - lastHeartbeat > HEARTBEAT_MS * MAX_HEARTBEAT_MISSES) return signallingLost("heartbeat")
        if (live.isNotEmpty() && now - lastRecheck >= RelayAdmission.RECHECK_INTERVAL_MS) {
            lastRecheck = now
            val list = keys()
            for (s in live.values.toList()) {
                val v = s.recheck.check(list)
                if (v is RelayAdmission.Recheck.Verdict.End) end(s, v.reason)
            }
        }
    }

    private fun end(s: Session, reason: String) {
        if (live.remove(s.id) == null) return
        PersistentLog.info(TAG, "SMARTHOME_RELAY_ENDED reason=$reason session=${s.id} device=${s.deviceId.take(64)} ref=${s.cameraRef} viewers=$viewers")
        onEnd(s, reason)
    }

    companion object {
        private const val TAG = "SmartHomeRelay"
        /** Decision 3 (John 10-15, "I think 3 to start"): concurrent DTLS-complete viewers per tablet. */
        const val MAX_VIEWERS = 3
        /**
         * D-303: a resource guard on ALL live sessions, stalled included. A stalled session is never ended (John 10-18,
         * "a light 'camera not responding'") and still holds a go2rtc consumer and a peer connection, so something must
         * bound them; 4x the cap is a stated ceiling, not derived from a measurement.
         */
        const val LIVE_CEILING = 12
        const val SEND_DEADLINE_MS = 15_000L
        const val HEARTBEAT_MS = 10_000L
        const val MAX_HEARTBEAT_MISSES = 2
        const val BUSY = "busy"
        /** Wire value, JS_KOTLIN_CONTRACTS row 233. Was "dtls_timeout" until D-295 (10-18). */
        const val NO_BYTES_SENT = "no_bytes_sent"
        const val SIGNALLING_LOST = "signalling_lost"
    }
}
