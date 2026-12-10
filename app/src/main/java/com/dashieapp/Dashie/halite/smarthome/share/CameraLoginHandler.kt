package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder
import org.json.JSONObject
import java.net.InetAddress
import java.security.PrivateKey

/**
 * `POST /camera-login` (camera plan B1, U-STRUCTURE-20261023_PHONE_CAMERA_LOGIN, O approved 10-24): a parent's phone types
 * a camera login and hands it to this tablet SEALED, on the home Wi-Fi only (John 10-24: "Home Wi-Fi only"); the tablet
 * stores it as `cam:<rule id>` and both its own screen (DirectFeed) and the relay play with it. The phone keeps nothing.
 *   request  `{"v":1,"device_id","nonce","ts","sig","sealed":<string>}`; sealed to THIS tablet's key, AAD
 *            `camera-login|<nonce>`, plaintext `{"v":1,"ref":"cam:<rule id>","user","pass"}`; sig per [RequestSignature.cameraLogin]
 *   200      `{"v":1,"stored":"cam:<rule id>"}`   ·   403 `{"v":1,"refused":<wire>,"message":<text|null>}`   ·   400 malformed
 * Contract row 210, vectors camera-login-vectors.json. Reuses the /logins parts at RelayAdmission's grain (the verifier's
 * constants and access decision, SubnetCheck, the ONE nonce ledger), not `verify()`, whose bytes have no body line.
 *
 * Checks, AND'd in this order: [SealedPush]'s (malformed → off_subnet → stale → the server list → the signature over the
 * bytes REBUILT from the sealed string received → nonce → access → `household_role` owner|parent → unseal), then the rule is
 * known here. SealedPush is shared with `/tplink-keys` so the two routes cannot drift (HC 10-26).
 * 🔴 KNOWN HOLE, inherited: 'owner' means `family_member_id` NULL (smart-home-household-keys.ts, the same assumption its
 * `access=auto` makes), so a member's key registered WITHOUT a family_member_id is admitted as the owner. The role check
 * is only as tight as that column.
 * 🔴 An unknown rule is PULLED first, and refused `unknown_rule` (nothing stored) if still unknown: a login stored for a
 * rule this tablet lacks would be swept as stale by the next seed (U, 10-24). The final check and the put run under
 * [lock] (LoginShareListener, whose sync runs the seed), so a seed that read the rules before the pull cannot sweep it.
 * The login is never logged; the plaintext buffer is zeroed after the put.
 */
class CameraLoginHandler(
    private val keys: () -> List<HouseholdKeyList.Key>?,
    private val firstUse: (String) -> Boolean,
    private val myKey: () -> PrivateKey?,
    private val rules: () -> Set<String>,
    private val pull: () -> Boolean,
    private val store: CredentialStore,
    private val lock: Any,
    private val subnets: () -> List<SubnetCheck.Subnet> = SubnetCheck::localSubnets,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The refusals only this route has; the shared ones are [ShareRequestVerifier.Reason] (whose set row 233 pins). */
    enum class Refusal(val wire: String, val userMessage: String? = null) {
        NOT_MANAGER(SealedPush.NOT_MANAGER, "Only a parent or the account owner can add a camera login."),
        UNSEAL_FAILED(SealedPush.UNSEAL_FAILED),
        UNKNOWN_RULE("unknown_rule", "This tablet doesn't have this camera yet. Try again in a moment."),
    }

    private val push = SealedPush(
        aadPrefix = "camera-login", logTag = "CAMLOGIN_REFUSED", notManagerMessage = Refusal.NOT_MANAGER.userMessage!!,
        sign = RequestSignature::cameraLogin, keys = keys, firstUse = firstUse, myKey = myKey, subnets = subnets, now = now)

    fun handle(peer: InetAddress, body: String): LoginShareHandler.Response {
        val opened = when (val r = push.open(peer, body)) {
            is SealedPush.Result.Refused -> return r.response
            is SealedPush.Result.Opened -> r
        }
        val deviceId = opened.deviceId; val plain = opened.plain
        try {
            val p = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull()
            val ref = p?.optString("ref").orEmpty(); val user = p?.optString("user").orEmpty()
            if (p == null || p.optInt("v") != 1 || !ref.startsWith(FeedCredentialSeeder.PREFIX) || !CredentialStore.REF.matches(ref) || user.isEmpty() || !p.has("pass")) {
                return LoginShareHandler.refused(400, ShareRequestVerifier.Reason.MALFORMED)
            }
            val ruleId = ref.removePrefix(FeedCredentialSeeder.PREFIX)
            if (ruleId !in rules() && !(pull() && ruleId in rules())) return refuse(Refusal.UNKNOWN_RULE, deviceId, "ref=$ref")
            val secret = JSONObject().put("v", 1).put("user", user).put("pass", p.optString("pass")).toString().toByteArray()
            val stored = try {
                synchronized(lock) { ruleId in rules() && store.put(ref, "rtsp", FeedCredentialSeeder.KIND, secret) }
            } finally { secret.fill(0) }
            if (!stored) return refuse(Refusal.UNKNOWN_RULE, deviceId, "ref=$ref (gone before the put, or the store refused)")
            Log.i(TAG, "CAMLOGIN: stored $ref from=${deviceId.take(64)}")
            return LoginShareHandler.Response(200, JSONObject().put("v", 1).put("stored", ref))
        } finally { plain.fill(0) }
    }

    private fun refuse(r: Refusal, deviceId: String, why: String? = null): LoginShareHandler.Response =
        push.respond(r.wire, r.userMessage, deviceId, why)

    companion object {
        private const val TAG = "SmartHomeShare"
        /** John 10-24 (U's structure, decision 3): "Parents and owner". One set, in [SealedPush]. */
        val MANAGERS = SealedPush.MANAGERS
    }
}
