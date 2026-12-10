package com.dashieapp.Dashie.halite.smarthome.relay

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import com.dashieapp.Dashie.halite.smarthome.share.RequestSignature
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Outcome
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Reason

/**
 * Whether this tablet lets a phone watch one of its cameras from outside the home (relay structure §2; O cleared
 * admission ONLY, 10-15). A wrongly admitted phone gets live video of a house and no credential ever moves, so no
 * credential-side check would catch it: this is the gate, with its own refusal legs.
 *
 * No subnet check (the phone is remote by definition), so signature + membership + freshness carry ALL of it. Checks
 * are AND'd, in this order, every refusal logged `SMARTHOME_RELAY_REFUSED reason=<wire>`:
 *  1. malformed (fields, SDP size)  2. stale (|ts| > 60 s)  3. the server list, fetched per check, never cached
 *  4. a key for that device that VERIFIES over the /relay bytes rebuilt from the SDP received  5. nonce first use (the
 *  SAME ledger as /logins and /feeds, recorded only after a valid signature)  6. access: the SAME decision as /logins
 *  ([ShareRequestVerifier.access])  7. the camera is one this tablet holds (after 4-6, so an unsigned stranger learns
 *  nothing about which cameras exist).
 * The WebView carries offers to this code unopened and makes no decision of its own (O's condition 1).
 */
class RelayAdmission(
    private val keys: () -> List<HouseholdKeyList.Key>?,
    private val firstUse: (String) -> Boolean,
    private val cameras: () -> Set<String>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Offer(val deviceId: String, val nonce: String, val ts: Long, val sig: String, val offerSdp: String, val cameraRef: String)

    fun admit(o: Offer): Outcome {
        if (!ShareRequestVerifier.DEVICE_ID.matches(o.deviceId) || !ShareRequestVerifier.NONCE.matches(o.nonce) ||
            o.sig.isBlank() || o.offerSdp.length > MAX_SDP_CHARS || !isCameraRef(o.cameraRef)) return refuse(Reason.MALFORMED, o)
        val msg = RelaySignature.offer(o.deviceId, o.nonce, o.ts, o.offerSdp, o.cameraRef) ?: return refuse(Reason.MALFORMED, o)
        if (Math.abs(now() - o.ts) > ShareRequestVerifier.MAX_SKEW_MS) return refuse(Reason.STALE, o)
        val list = keys() ?: return refuse(Reason.LIST_UNAVAILABLE, o)
        val candidates = list.filter { it.deviceId == o.deviceId }
        if (candidates.isEmpty()) return refuse(Reason.UNKNOWN_DEVICE, o)
        val signer = candidates.filter { RequestSignature.verify(it.alg, it.publicKey, msg, o.sig) }
        if (signer.isEmpty()) return refuse(Reason.BAD_SIGNATURE, o)
        if (!firstUse(o.nonce)) return refuse(Reason.REPLAY, o)
        val decided = ShareRequestVerifier.access(signer)
        if (decided is Outcome.Refuse) return refuse(decided.reason, o)
        if (o.cameraRef !in cameras()) return refuse(Reason.UNKNOWN_CAMERA, o)
        PersistentLog.info(TAG, "SMARTHOME_RELAY_ADMITTED ref=${o.cameraRef} to=${o.deviceId} access=auto")
        return decided
    }

    private fun refuse(r: Reason, o: Offer): Outcome {
        PersistentLog.warn(TAG, "SMARTHOME_RELAY_REFUSED reason=${r.wire} device=${o.deviceId.take(64)}")
        return Outcome.Refuse(r)
    }

    /**
     * The re-check while a session streams (gap 1, O 10-15). Call [check] once per [RECHECK_INTERVAL_MS] with that
     * moment's fetch. A list that is null OR EMPTY counts as UNANSWERED: the tablet's own key is always in a real
     * answer, so an empty one is a broken answer, never "nobody is revoked". One unanswered check is tolerated; the
     * second in a row ends the stream as `recheck_unreachable`, kept distinct from `revoked` so an outage is never
     * read as enforcement. An answered check whose access is no longer `auto` ends it at once with that reason.
     */
    class Recheck(private val deviceId: String) {
        sealed class Verdict {
            object Keep : Verdict()
            object KeepGrace : Verdict()
            data class End(val reason: String) : Verdict()
        }
        private var misses = 0

        fun check(list: List<HouseholdKeyList.Key>?): Verdict {
            if (list.isNullOrEmpty()) {
                misses++
                PersistentLog.warn(TAG, "SMARTHOME_RELAY_RECHECK unanswered misses=$misses device=${deviceId.take(64)}")
                return if (misses >= MAX_MISSES) Verdict.End(RECHECK_UNREACHABLE) else Verdict.KeepGrace
            }
            misses = 0
            val mine = list.filter { it.deviceId == deviceId }
            if (mine.isEmpty()) return Verdict.End(Reason.NOT_HOUSEHOLD.wire)
            return when (val d = ShareRequestVerifier.access(mine)) {
                is Outcome.Send -> Verdict.Keep
                is Outcome.Refuse -> Verdict.End(d.reason.wire)
            }
        }
    }

    companion object {
        private const val TAG = "SmartHomeRelay"
        /** Decision 2 (John, via O): how fast a revoke ends a stream. One constant, so the decision is a one-line change. */
        const val RECHECK_INTERVAL_MS = 60_000L
        const val MAX_MISSES = 2
        const val RECHECK_UNREACHABLE = "recheck_unreachable"
        /** A WebRTC offer is a few KB; anything this size is not one, and is refused before any hashing or crypto. */
        const val MAX_SDP_CHARS = 64 * 1024
        /** The /feeds ref (`cam:<rule id>`), by the SAME rules /feeds and the store use, so the three cannot drift. */
        private fun isCameraRef(ref: String) =
            ref.startsWith(FeedCredentialSeeder.PREFIX) && ref.length > FeedCredentialSeeder.PREFIX.length && CredentialStore.REF.matches(ref)
    }
}
