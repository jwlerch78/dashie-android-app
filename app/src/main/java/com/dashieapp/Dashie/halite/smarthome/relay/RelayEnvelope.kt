package com.dashieapp.Dashie.halite.smarthome.relay

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import com.dashieapp.Dashie.halite.smarthome.share.SealTo
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier
import org.json.JSONObject
import java.security.PrivateKey

/**
 * The relay's channel messages (relay structure §3 "Channel envelope", AGREED with U 10-15). One broadcast event `relay`
 * on the private `relay:<owner id>` topic; the WebView carries these strings UNOPENED (O's condition 1).
 *   offer  `{"v":1,"type":"offer","to":<tablet id>,"nonce","sealed":<blob>}`  sealed to THIS tablet's key, aad
 *          `relay-offer|<nonce>`, plaintext `{"device_id","nonce","ts","camera_ref","sdp","sig"}`
 *   answer `{"v":1,"type":"answer","to":<phone id>,"nonce":<offer nonce>,"sealed":<blob>}` sealed to the phone's key by
 *          its alg ([SealTo]), aad `relay-answer|<offer nonce>`, plaintext `{"tablet_device_id","nonce","ts","camera_ref","sdp","sig"}`
 *   end    `{"v":1,"type":"end","to":<phone id>,"nonce":<offer nonce>,"reason"}` in clear, unsigned, ADVISORY on the phone
 * The nonce is in clear because it is the aad and the replay key, and it must ALSO match inside the seal. Identity,
 * camera and addresses are all sealed (decision 6), so a household JWT on the topic reads only ciphertext.
 */
object RelayEnvelope {
    private const val TAG = "SmartHomeRelay"
    /** A sealed SDP of a few KB, base64'd, plus fields; anything bigger is not an offer. */
    const val MAX_MESSAGE = 96 * 1024

    sealed class Inbound {
        data class Offer(val offer: RelayAdmission.Offer) : Inbound()
        /** Addressed to another tablet, or not an offer: normal routing, not a drop. */
        object NotForMe : Inbound()
        /**
         * For this tablet but unusable; [reason] is logged as a DROP. ⚠️ No `end` can be sent for it: the phone's identity is
         * INSIDE the seal, so an offer that doesn't open has no known sender to address. That phone times out.
         */
        data class Bad(val nonce: String?, val reason: String) : Inbound()
    }

    fun parse(message: String, myDeviceId: String, myKey: PrivateKey): Inbound {
        val o = runCatching { JSONObject(message) }.getOrNull()?.takeIf { message.length <= MAX_MESSAGE }
            ?: return bad(null, "malformed")
        if (o.optString("type") != "offer" || o.optString("to") != myDeviceId) return Inbound.NotForMe
        val nonce = o.optString("nonce").takeIf { o.optInt("v") == 1 && ShareRequestVerifier.NONCE.matches(it) }
            ?: return bad(null, "malformed")
        val sealed = o.optJSONObject("sealed") ?: return bad(nonce, "malformed")
        val plain = runCatching {
            JSONObject(String(CredentialSealer.unseal(sealed.toString(), myKey, "relay-offer|$nonce".toByteArray()), Charsets.UTF_8))
        }.getOrNull() ?: return bad(nonce, "unseal_failed")
        if (plain.optString("nonce") != nonce) return bad(nonce, "nonce_mismatch")
        return runCatching {
            Inbound.Offer(RelayAdmission.Offer(plain.getString("device_id"), nonce, plain.getLong("ts"), plain.getString("sig"),
                plain.getString("sdp"), plain.getString("camera_ref")))
        }.getOrElse { bad(nonce, "malformed") }
    }

    /** The sealed answer for [to]; null (logged) when its key can't be used, and the caller sends [end] instead. */
    fun answer(to: HouseholdKeyList.Key, offerNonce: String, tabletId: String, ts: Long, cameraRef: String, answerSdp: String, sig: String): String? {
        val plain = JSONObject().put("tablet_device_id", tabletId).put("nonce", offerNonce).put("ts", ts)
            .put("camera_ref", cameraRef).put("sdp", answerSdp).put("sig", sig).toString().toByteArray(Charsets.UTF_8)
        val blob = runCatching { SealTo.seal(to, SealTo.publicKey(to), plain, "relay-answer|$offerNonce".toByteArray()) }.getOrElse {
            PersistentLog.warn(TAG, "DROP: SMARTHOME_RELAY answer not sealable to=${to.deviceId.take(64)} alg=${to.alg}"); return null
        }
        return JSONObject().put("v", 1).put("type", "answer").put("to", to.deviceId).put("nonce", offerNonce)
            .put("sealed", JSONObject(blob)).toString()
    }

    fun end(toDeviceId: String, nonce: String, reason: String): String =
        JSONObject().put("v", 1).put("type", "end").put("to", toDeviceId).put("nonce", nonce).put("reason", reason).toString()

    private fun bad(nonce: String?, reason: String): Inbound {
        PersistentLog.warn(TAG, "DROP: SMARTHOME_RELAY offer unusable reason=$reason nonce=${nonce ?: "-"}")
        return Inbound.Bad(nonce, reason)
    }
}
