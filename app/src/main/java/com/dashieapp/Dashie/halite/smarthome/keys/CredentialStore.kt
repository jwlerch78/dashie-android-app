package com.dashieapp.Dashie.halite.smarthome.keys

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.security.KeyPair

/**
 * This tablet's Smart Home logins (plan P2): `dashie_smart_home_credentials`, declared CLEAR in SignOutScopeManifest.
 *
 * Every value is SEALED to this device's own key and unsealed only at use; nothing here is ever written in the clear.
 * Each entry carries `{brand, kind, share_scope}`; `share_scope` is "account" in v1 (§19-4) so §18b can narrow it later
 * without changing the shape. Fails CLOSED: no key → nothing is stored; an unseal failure is a loud DROP and the login
 * reads as absent, with no fallback.
 */
class CredentialStore(context: Context, private val keys: () -> KeyPair? = DeviceKeyPair::getOrCreate) {

    /** [updatedAt]: epoch ms of the last [put], or null for an entry written before it existed. Feeds the camera list's
     *  `rev` (FeedList), so a phone learns a login CHANGED without the login, or anything derived from it, leaving here. */
    data class Meta(val ref: String, val brand: String, val kind: String, val shareScope: String, val updatedAt: Long? = null)

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** @return false (and stores nothing) when this device has no key or [ref] is malformed. */
    fun put(ref: String, brand: String, kind: String, secret: ByteArray): Boolean {
        if (!REF.matches(ref)) { Log.w(TAG, "DROP: SMARTHOME_CRED_PUT bad ref"); return false }
        val kp = keys() ?: run { Log.w(TAG, "DROP: SMARTHOME_CRED_PUT no device key ref=$ref"); return false }
        val sealed = CredentialSealer.seal(secret, kp.public, ref.toByteArray())
        val entry = JSONObject().put("brand", brand).put("kind", kind).put("share_scope", SHARE_SCOPE).put("sealed", sealed)
            .put("updated_at", System.currentTimeMillis())
        prefs.edit().putString(PREFIX + ref, entry.toString()).commit()
        return true
    }

    /** The unsealed secret, or null when absent, keyless, or unopenable (logged). */
    fun get(ref: String): ByteArray? {
        val raw = prefs.getString(PREFIX + ref, null) ?: return null
        val kp = keys() ?: run { Log.w(TAG, "DROP: SMARTHOME_CRED_UNSEAL no device key ref=$ref"); return null }
        return try {
            CredentialSealer.unseal(JSONObject(raw).getString("sealed"), kp.private, ref.toByteArray())
        } catch (e: Exception) {
            Log.w(TAG, "DROP: SMARTHOME_CRED_UNSEAL failed ref=$ref: ${e.javaClass.simpleName}")
            null
        }
    }

    fun list(): List<Meta> = prefs.all.keys.filter { it.startsWith(PREFIX) }.mapNotNull { k ->
        runCatching {
            val o = JSONObject(prefs.getString(k, null)!!)
            Meta(k.removePrefix(PREFIX), o.getString("brand"), o.getString("kind"), o.getString("share_scope"),
                o.optLong("updated_at", 0L).takeIf { it > 0 })
        }.onFailure { Log.w(TAG, "DROP: SMARTHOME_CRED entry unreadable key=$k") }.getOrNull()
    }

    fun remove(ref: String) { prefs.edit().remove(PREFIX + ref).commit() }

    companion object {
        private const val TAG = "SmartHomeCreds"
        const val PREFS_NAME = "dashie_smart_home_credentials"
        private const val PREFIX = "cred:"
        const val SHARE_SCOPE = "account"
        /** The one ref rule; FeedCredentialSeeder checks against it before deriving a ref. */
        internal val REF = Regex("^[A-Za-z0-9_.:-]{1,80}$")
    }
}
