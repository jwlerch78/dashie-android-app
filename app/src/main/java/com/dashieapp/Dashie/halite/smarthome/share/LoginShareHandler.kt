package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress

/**
 * The holder's `POST /logins` (plan P3), free of HTTP so it can be tested: verify, then send each stored login SEALED
 * to the requester's registered public key, AAD = its ref. Wire shape is contract row 210:
 *   request  `{"v":1,"device_id","nonce","ts","sig"}`
 *   200      `{"v":1,"logins":[{"ref","brand","kind","blob":<sealed blob object>}]}`
 *   403      `{"v":1,"refused":"<reason>","message":<user text or null>}`   ·   400 malformed body
 * Plaintext exists only between [CredentialStore.get] and the seal, in memory; it is never logged or written.
 */
class LoginShareHandler(
    private val verifier: ShareRequestVerifier,
    private val store: CredentialStore,
) {
    data class Response(val status: Int, val body: JSONObject)

    fun handle(peer: InetAddress, body: String): Response {
        val req = parse(body) ?: return refused(400, ShareRequestVerifier.Reason.MALFORMED)
        return when (val o = verifier.verify(peer, req, RequestSignature.LOGINS)) {
            is ShareRequestVerifier.Outcome.Refuse -> refused(403, o.reason)
            is ShareRequestVerifier.Outcome.Send -> Response(200, JSONObject().put("v", 1).put("logins", seal(o.key)))
        }
    }

    private fun seal(to: HouseholdKeyList.Key): JSONArray {
        val out = JSONArray()
        val recipient = runCatching { SealTo.publicKey(to) }.getOrElse {
            Log.w(TAG, "DROP: SMARTHOME_CRED_SEND unusable key device=${to.deviceId} alg=${to.alg}"); return out
        }
        for (m in store.list()) {
            // ONE rule for every login type (LoginPolicy; John 11-11). TP-Link goes only to an owner's or parent's display.
            // The refusal log names the role the server gave, so a mislabelled key is visible in the field (O 11-11).
            LoginPolicy.refusal(m.ref, to)?.let { why ->
                if (LoginPolicy.isTplinkRef(m.ref) || why == "unknown_login_type") Log.w(TAG, "DROP: SMARTHOME_CRED_WITHHELD ref=${m.ref} to=${to.deviceId} " +
                    "alg=${to.alg} role=${to.householdRole ?: "null"} reason=$why")
                else Log.i(TAG, "SMARTHOME_CRED_WITHHELD ref=${m.ref} to=${to.deviceId} alg=${to.alg} reason=$why")
                continue
            }
            val secret = store.get(m.ref) ?: continue   // the store logged the DROP
            val blob = try { SealTo.seal(to, recipient, secret, m.ref.toByteArray()) } finally { secret.fill(0) }
            out.put(JSONObject().put("ref", m.ref).put("brand", m.brand).put("kind", m.kind).put("blob", JSONObject(blob)))
            Log.i(TAG, "SMARTHOME_CRED_SENT ref=${m.ref} to=${to.deviceId} access=auto role=${to.householdRole ?: "null"}")
        }
        return out
    }

    companion object {
        private const val TAG = "SmartHomeShare"
        const val MAX_BODY = 8 * 1024

        /** The request body, shared by every route (`/logins`, `/feeds`): one parser, one shape. */
        internal fun parse(body: String): ShareRequestVerifier.Request? = runCatching {
            require(body.length <= MAX_BODY)
            val o = JSONObject(body)
            require(o.optInt("v") == 1)
            ShareRequestVerifier.Request(o.getString("device_id"), o.getString("nonce"), o.getLong("ts"), o.getString("sig"))
        }.getOrNull()

        /** The refusal, shared by every route. */
        internal fun refused(status: Int, r: ShareRequestVerifier.Reason): Response {
            if (status == 400) Log.w(TAG, "SMARTHOME_CRED_REFUSED reason=${r.wire} (unparseable body)")
            return Response(status, JSONObject().put("v", 1).put("refused", r.wire).put("message", r.userMessage ?: JSONObject.NULL))
        }
    }
}
