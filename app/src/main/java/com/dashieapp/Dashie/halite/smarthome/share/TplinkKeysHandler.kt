package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeyStore
import com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeys
import org.json.JSONObject
import java.net.InetAddress
import java.security.PrivateKey

/**
 * `POST /tplink-keys` (tablet TP-Link control, HC 10-26; John: "Phone shares them"): an owner's or parent's phone pushes
 * its TP-Link KLAP keys — never the email or password — SEALED to this tablet, on the home Wi-Fi only.
 *   request  `{"v":1,"device_id","nonce","ts","sig","sealed":<string>}`; sealed to THIS tablet's key, AAD `tplink-keys|<nonce>`,
 *            plaintext `{"v":1,"klap1":<hex32>,"klap2":<hex64>}`; sig per [RequestSignature.tplinkKeys]
 *   200      `{"v":1,"stored":"tplink:account"}`   ·   403 `{"v":1,"refused":<wire>,"message":<text|null>}`   ·   400 malformed
 * Every check is [SealedPush]'s, shared with `/camera-login`. Vectors: tools/smart-home-fixtures/tplink-keys-vectors.json.
 * The keys are never logged; the plaintext buffer is zeroed after the put.
 */
class TplinkKeysHandler(
    keys: () -> List<HouseholdKeyList.Key>?,
    firstUse: (String) -> Boolean,
    myKey: () -> PrivateKey?,
    private val store: TplinkKeyStore,
    subnets: () -> List<SubnetCheck.Subnet> = SubnetCheck::localSubnets,
    now: () -> Long = System::currentTimeMillis,
) {
    private val push = SealedPush(
        aadPrefix = "tplink-keys", logTag = "SMARTHOME_TPLINK_KEYS_REFUSED",
        notManagerMessage = "Only a parent or the account owner can share the TP-Link sign-in.",
        sign = RequestSignature::tplinkKeys, keys = keys, firstUse = firstUse, myKey = myKey, subnets = subnets, now = now)

    fun handle(peer: InetAddress, body: String): LoginShareHandler.Response {
        val opened = when (val r = push.open(peer, body)) {
            is SealedPush.Result.Refused -> return r.response
            is SealedPush.Result.Opened -> r
        }
        val plain = opened.plain
        try {
            val p = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull()
            val keys = p?.takeIf { it.optInt("v") == 1 }?.let { TplinkKeys.fromHex(it.optString("klap1"), it.optString("klap2")) }
                ?: return LoginShareHandler.refused(400, ShareRequestVerifier.Reason.MALFORMED)
            if (!store.put(keys)) return push.respond(STORE_FAILED, null, opened.deviceId, "the store refused (no device key)")
            Log.i(TAG, "SMARTHOME_TPLINK_KEYS stored ${TplinkKeyStore.REF} from=${opened.deviceId.take(64)}")
            com.dashieapp.Dashie.halite.smarthome.SmartHomePageEvents.loginsChanged("tplink_push")
            return LoginShareHandler.Response(200, JSONObject().put("v", 1).put("stored", TplinkKeyStore.REF))
        } finally { plain.fill(0) }
    }

    companion object {
        private const val TAG = "SmartHomeShare"
        const val STORE_FAILED = "store_failed"
    }
}
