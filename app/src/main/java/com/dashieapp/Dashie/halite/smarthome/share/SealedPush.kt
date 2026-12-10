package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import org.json.JSONObject
import java.net.InetAddress
import java.security.PrivateKey

/**
 * The ONE check sequence for a phone pushing a sealed secret to this tablet over the LAN (HC 10-26; extracted from
 * CameraLoginHandler so `/camera-login` and `/tplink-keys` cannot drift apart — seam rule 1).
 *   request `{"v":1,"device_id","nonce","ts","sig","sealed":<string>}`; [sign] rebuilds the signed bytes for THIS route
 *   (its own route line, so another route's signature never verifies here); the blob opens only with AAD `<aadPrefix>|<nonce>`.
 * Checks, AND'd in this order: malformed → off_subnet → stale → the server list → a signature over the bytes REBUILT from
 * the sealed string received → nonce first use → access → `household_role` owner|parent → unseal.
 * 🔴 KNOWN HOLE, inherited: 'owner' means `family_member_id` NULL (smart-home-household-keys.ts), so a member's key
 * registered WITHOUT a family_member_id is admitted as the owner. The role check is only as tight as that column.
 * The caller owns what the plaintext means, and MUST zero [Result.Opened.plain] when done.
 */
class SealedPush(
    private val aadPrefix: String,
    private val logTag: String,
    private val notManagerMessage: String,
    private val sign: (deviceId: String, nonce: String, ts: Long, sealed: String) -> ByteArray?,
    private val keys: () -> List<HouseholdKeyList.Key>?,
    private val firstUse: (String) -> Boolean,
    private val myKey: () -> PrivateKey?,
    private val subnets: () -> List<SubnetCheck.Subnet> = SubnetCheck::localSubnets,
    private val now: () -> Long = System::currentTimeMillis,
) {
    sealed class Result {
        class Refused(val response: LoginShareHandler.Response) : Result()
        class Opened(val deviceId: String, val nonce: String, val plain: ByteArray) : Result()
    }

    fun open(peer: InetAddress, body: String): Result {
        val o = runCatching { JSONObject(body).takeIf { body.length <= LoginShareHandler.MAX_BODY && it.optInt("v") == 1 } }.getOrNull()
        val deviceId = o?.optString("device_id").orEmpty(); val nonce = o?.optString("nonce").orEmpty()
        val sig = o?.optString("sig").orEmpty(); val sealed = o?.optString("sealed").orEmpty(); val ts = o?.optLong("ts", -1L) ?: -1L
        val msg = if (ShareRequestVerifier.DEVICE_ID.matches(deviceId) && ShareRequestVerifier.NONCE.matches(nonce) && sig.isNotBlank() && ts >= 0)
            sign(deviceId, nonce, ts, sealed) else null
        if (msg == null) return Result.Refused(LoginShareHandler.refused(400, ShareRequestVerifier.Reason.MALFORMED))
        if (!SubnetCheck.sameSubnet(peer, subnets())) return refused(ShareRequestVerifier.Reason.OFF_SUBNET, deviceId)
        if (Math.abs(now() - ts) > ShareRequestVerifier.MAX_SKEW_MS) return refused(ShareRequestVerifier.Reason.STALE, deviceId)
        val list = keys() ?: return refused(ShareRequestVerifier.Reason.LIST_UNAVAILABLE, deviceId)
        val candidates = list.filter { it.deviceId == deviceId }
        if (candidates.isEmpty()) return refused(ShareRequestVerifier.Reason.UNKNOWN_DEVICE, deviceId)
        val signer = candidates.filter { RequestSignature.verify(it.alg, it.publicKey, msg, sig) }
        if (signer.isEmpty()) return refused(ShareRequestVerifier.Reason.BAD_SIGNATURE, deviceId)
        if (!firstUse(nonce)) return refused(ShareRequestVerifier.Reason.REPLAY, deviceId)
        val decided = ShareRequestVerifier.access(signer)
        if (decided is ShareRequestVerifier.Outcome.Refuse) return refused(decided.reason, deviceId)
        // Every live row that signed must be a manager: two server answers that disagree fail closed, as in access().
        if (!signer.filter { it.reason != "revoked" }.ifEmpty { signer }.all { it.householdRole in MANAGERS }) {
            return Result.Refused(respond(NOT_MANAGER, notManagerMessage, deviceId, null))
        }
        val key = myKey() ?: return Result.Refused(respond(UNSEAL_FAILED, null, deviceId, "no device key"))
        val plain = runCatching { CredentialSealer.unseal(sealed, key, "$aadPrefix|$nonce".toByteArray()) }.getOrNull()
            ?: return Result.Refused(respond(UNSEAL_FAILED, null, deviceId, null))
        return Result.Opened(deviceId, nonce, plain)
    }

    private fun refused(r: ShareRequestVerifier.Reason, deviceId: String) = Result.Refused(respond(r.wire, r.userMessage, deviceId, null))

    /** A 403 with its own reason, and ONE log line named by [logTag]. The device id is not a secret (DEVICE_ID_EXPOSURE.md). */
    fun respond(wire: String, message: String?, deviceId: String, why: String?): LoginShareHandler.Response {
        Log.w(TAG, "$logTag reason=$wire device=${deviceId.take(64)}${why?.let { " $it" } ?: ""}")
        return LoginShareHandler.Response(403, JSONObject().put("v", 1).put("refused", wire).put("message", message ?: JSONObject.NULL))
    }

    companion object {
        private const val TAG = "SmartHomeShare"
        /** John 10-24 (U's structure, decision 3): "Parents and owner". */
        val MANAGERS = setOf("owner", "parent")
        const val NOT_MANAGER = "not_manager"
        const val UNSEAL_FAILED = "unseal_failed"
    }
}
