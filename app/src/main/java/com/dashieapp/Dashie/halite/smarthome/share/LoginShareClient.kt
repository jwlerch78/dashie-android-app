package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.util.Base64
import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyPair
import com.dashieapp.Dashie.util.DeviceIdentity
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyPair
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * The requester half of plan P3 on a tablet: ask a holder ([HolderBrowser] finds it) for the household's logins, then
 * keep each one in this tablet's own [CredentialStore], re-sealed to its own key. Wire shape: contract row 210.
 *
 * Fails closed: no key, no holder, or a refusal leaves the store untouched. A refusal is logged with its reason, and
 * the one with a user-visible message (off_subnet) is kept in [lastRefusalMessage] for the Smart Home page.
 */
object LoginShareClient {
    private const val TAG = "SmartHomeShare"
    private val http = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    private val rng = SecureRandom()

    @Volatile var lastRefusalMessage: String? = null
        private set

    /** The POST /logins body, signed with [kp] (this device's Keystore key). */
    fun buildRequest(deviceId: String, kp: KeyPair, route: String, now: Long = System.currentTimeMillis()): JSONObject {
        val nonce = Base64.encodeToString(ByteArray(16).also(rng::nextBytes), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val sig = RequestSignature.signRsa(kp.private, RequestSignature.message(route, deviceId, nonce, now))
        return JSONObject().put("v", 1).put("device_id", deviceId).put("nonce", nonce).put("ts", now).put("sig", sig)
    }

    /** Stores every login in a 200 response; returns how many were kept. Each must open with OUR key and its own ref. */
    fun absorb(resp: JSONObject, kp: KeyPair, store: CredentialStore, from: String): Int {
        resp.optString("refused").takeIf { it.isNotBlank() }?.let { reason ->
            lastRefusalMessage = resp.optString("message").takeUnless { resp.isNull("message") || it.isBlank() }
            Log.w(TAG, "SMARTHOME_CRED_PULL refused reason=$reason from=$from")
            return 0
        }
        lastRefusalMessage = null
        val logins = resp.optJSONArray("logins") ?: return 0
        var kept = 0
        for (i in 0 until logins.length()) {
            val o = logins.optJSONObject(i) ?: continue
            val ref = o.optString("ref")
            val secret = try {
                CredentialSealer.unseal(o.getJSONObject("blob").toString(), kp.private, ref.toByteArray())
            } catch (e: Exception) {
                Log.w(TAG, "DROP: SMARTHOME_CRED_RECEIVED unopenable ref=$ref from=$from: ${e.javaClass.simpleName}"); continue
            }
            try {
                if (store.put(ref, o.optString("brand"), o.optString("kind"), secret)) {
                    kept++; Log.i(TAG, "SMARTHOME_CRED_RECEIVED ref=$ref from=$from")
                }
            } finally { secret.fill(0) }
        }
        if (kept > 0) com.dashieapp.Dashie.halite.smarthome.SmartHomePageEvents.loginsChanged("sibling_pull")
        return kept
    }

    /** Blocking (network). Asks the holder at [host]:[port]; returns the number of logins kept, or -1 on failure. */
    fun pullFrom(context: Context, host: String, port: Int, keys: () -> KeyPair? = DeviceKeyPair::getOrCreate): Int {
        val kp = keys() ?: return -1   // DeviceKeyPair logged the DROP
        val body = buildRequest(DeviceIdentity.registrationId(context), kp, RequestSignature.LOGINS).toString()
        val from = "$host:$port"
        return try {
            val req = Request.Builder().url("http://$from/logins").post(body.toRequestBody("application/json".toMediaType())).build()
            http.newCall(req).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (r.code != 200 && r.code != 403) { Log.w(TAG, "DROP: SMARTHOME_CRED_PULL HTTP ${r.code} from=$from"); return -1 }
                absorb(JSONObject(text), kp, CredentialStore(context, keys), from)
            }
        } catch (e: Exception) {
            Log.w(TAG, "DROP: SMARTHOME_CRED_PULL failed from=$from: ${e.message}"); -1
        }
    }
}
