package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Log
import java.net.InetAddress

/**
 * Decides whether this holder tablet sends its Smart Home logins to a requesting device (plan P3; structure
 * HC-STRUCTURE-20261013_P3 with O's 10-13 changes). Every input is something the holder OBSERVES or FETCHES itself;
 * nothing the requester asserts is trusted except as a lookup key that its signature must then prove.
 *
 * ONE send branch: the server's `access == "auto"`. Everything else is a refusal with a typed [Reason], logged
 * `SMARTHOME_CRED_REFUSED reason=<wire>`. Checks are AND'd, in this order:
 *  1. malformed  2. off_subnet (containment, user-visible)  3. stale (|ts| > 60 s)  4. the server list (fetched per
 *  request, never cached)  5. a key for that device that VERIFIES the signature  6. nonce first use (persisted; only
 *  recorded after a valid signature, so unsigned noise cannot fill the ledger)  7. access.
 */
class ShareRequestVerifier(
    private val keys: () -> List<HouseholdKeyList.Key>?,
    private val firstUse: (String) -> Boolean,
    private val subnets: () -> List<SubnetCheck.Subnet> = SubnetCheck::localSubnets,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Request(val deviceId: String, val nonce: String, val ts: Long, val sig: String)

    enum class Reason(val wire: String, val userMessage: String? = null) {
        MALFORMED("malformed"),
        OFF_SUBNET("off_subnet", "This device and the tablet are on different networks. Connect both to the same Wi-Fi."),
        STALE("stale"),
        LIST_UNAVAILABLE("list_unavailable"),
        UNKNOWN_DEVICE("unknown_device"),
        BAD_SIGNATURE("bad_signature"),
        REPLAY("replay"),
        REVOKED("revoked"),
        KID_OFF("kid_off"),
        UNAPPROVED_GUEST("unapproved_guest"),
        NOT_HOUSEHOLD("not_household"),
        /** `/relay` only: a validly signed offer for a camera this tablet does not hold. */
        UNKNOWN_CAMERA("unknown_camera"),
    }

    sealed class Outcome {
        data class Send(val key: HouseholdKeyList.Key) : Outcome()
        data class Refuse(val reason: Reason) : Outcome()
    }

    /** [route] is the route being SERVED ([RequestSignature.LOGINS] / [RequestSignature.FEEDS]); it is part of the signed bytes. */
    fun verify(peer: InetAddress, req: Request, route: String): Outcome {
        if (!DEVICE_ID.matches(req.deviceId) || !NONCE.matches(req.nonce) || req.sig.isBlank()) return refuse(Reason.MALFORMED, req)
        if (!SubnetCheck.sameSubnet(peer, subnets())) return refuse(Reason.OFF_SUBNET, req)
        if (Math.abs(now() - req.ts) > MAX_SKEW_MS) return refuse(Reason.STALE, req)
        val list = keys() ?: return refuse(Reason.LIST_UNAVAILABLE, req)
        val candidates = list.filter { it.deviceId == req.deviceId }
        if (candidates.isEmpty()) return refuse(Reason.UNKNOWN_DEVICE, req)
        val msg = RequestSignature.message(route, req.deviceId, req.nonce, req.ts)
        val signer = candidates.filter { RequestSignature.verify(it.alg, it.publicKey, msg, req.sig) }
        if (signer.isEmpty()) return refuse(Reason.BAD_SIGNATURE, req)
        if (!firstUse(req.nonce)) return refuse(Reason.REPLAY, req)
        return when (val o = access(signer)) {
            is Outcome.Send -> o.also { Log.i(TAG, "SMARTHOME_SHARE_VERIFIED device=${req.deviceId} access=auto") }
            is Outcome.Refuse -> refuse(o.reason, req)
        }
    }

    private fun refuse(r: Reason, req: Request): Outcome {
        Log.w(TAG, "SMARTHOME_CRED_REFUSED reason=${r.wire} device=${req.deviceId.take(64)}")
        return Outcome.Refuse(r)
    }

    companion object {
        private const val TAG = "SmartHomeShare"
        const val MAX_SKEW_MS = 60_000L
        internal val DEVICE_ID = Regex("^[A-Za-z0-9_.:-]{1,128}$")
        internal val NONCE = Regex("^[A-Za-z0-9_-]{16,128}$")

        /**
         * The server's answer for the keys that SIGNED, shared by `/logins`, `/feeds` and `/relay` (RelayAdmission), so the
         * three routes cannot drift on who counts as allowed. A revoked row only decides when no live row signed. Live
         * rows that DISAGREE fail closed: the holder never picks the more generous of two server answers.
         */
        internal fun access(signer: List<HouseholdKeyList.Key>): Outcome {
            val live = signer.filter { it.reason != "revoked" }.ifEmpty { signer }
            val denied = live.firstOrNull { it.access != "auto" } ?: return Outcome.Send(live.first())
            return Outcome.Refuse(reasonOf(denied))
        }

        internal fun reasonOf(k: HouseholdKeyList.Key): Reason = when {
            k.reason == "revoked" -> Reason.REVOKED
            k.reason == "kid_off" -> Reason.KID_OFF
            k.access == "ask" || k.reason == "unapproved_guest" -> Reason.UNAPPROVED_GUEST
            else -> Reason.NOT_HOUSEHOLD
        }
    }
}
