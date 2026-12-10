package com.dashieapp.Dashie.halite.smarthome.keys

import android.content.Context
import android.os.Build
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync
import com.dashieapp.Dashie.util.DeviceIdentity
import org.json.JSONObject
import java.security.KeyPair

/**
 * Puts this tablet's PUBLIC key in `household_device_keys` (plan P2) and marks it revoked at sign-out. Ops:
 * `register_device_key` / `revoke_device_key` (db-ops index.ts, scoped to the caller's (auth_user_id, family_member_id)).
 *
 * Registration is idempotent server-side (a same-scope row is revived), and a local marker in the CLEAR credentials
 * file stops repeat calls; sign-out clears the marker, so the next sign-in registers again. Fails CLOSED: no key, no
 * account, or a refusal means not registered, which means P3 sends this device nothing. Every refusal is a loud DROP.
 */
object DeviceKeyRegistrar {
    private const val TAG = "SmartHomeKeys"
    private const val MARKER = "key_registered_device"

    /** The server call, swappable in tests: (operation, data, jwtOverride) → response, or null with no account. */
    internal var call: (Context, String, JSONObject, String?) -> JSONObject? =
        { ctx, op, data, jwt -> HouseholdSync.call(ctx, op, data, jwt) }

    /** Blocking (network): call off the main thread. @return true when this device's key is registered. */
    fun ensureRegistered(context: Context, keys: () -> KeyPair? = DeviceKeyPair::getOrCreate): Boolean {
        val deviceId = DeviceIdentity.registrationId(context)
        val prefs = context.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(MARKER, null) == deviceId) return true
        val kp = keys() ?: return false   // DeviceKeyPair already logged the DROP
        val data = JSONObject()
            .put("device_id", deviceId)
            .put("public_key", DeviceKeyPair.publicKeyBase64(kp))
            .put("alg", DeviceKeyPair.ALG)
            .put("device_label", label(context))
        return try {
            val resp = call(context, "register_device_key", data, null)
                ?: run { Log.i(TAG, "SMARTHOME_KEY_REGISTER skipped: no account"); return false }
            prefs.edit().putString(MARKER, deviceId).commit()
            Log.i(TAG, "SMARTHOME_KEY_REGISTERED alg=${DeviceKeyPair.ALG} device=$deviceId resp=${resp.optJSONObject("data") ?: resp}")
            true
        } catch (e: Exception) {
            Log.w(TAG, "DROP: SMARTHOME_KEY_REGISTER refused device=$deviceId: ${e.message}")
            false
        }
    }

    /** Off-thread [ensureRegistered], only when Smart Home is on for this tablet (the key exists for Smart Home alone). */
    fun ensureRegisteredAsync(context: Context) {
        val app = context.applicationContext
        if (!com.dashieapp.Dashie.halite.preferences.SmartHomePreferences(app).enabled) return
        Thread { ensureRegistered(app) }.apply { name = "smarthome-key-register" }.start()
    }

    /**
     * Sign-out: revoke this device's key with reason `signout`, using the JWT captured NOW, before the sweep clears it.
     * Best effort, off the calling thread. A failure is logged; the server's 90-day stale sweep is the backstop.
     */
    fun revokeOnSignOut(context: Context) {
        val jwt = runCatching {
            val conn = ConnectionPreferences(context)
            if (conn.hasSupabaseJwt && !conn.isSupabaseJwtExpired) conn.supabaseJwt else null
        }.getOrNull() ?: run { Log.i(TAG, "SMARTHOME_KEY_REVOKE skipped: no live JWT at sign-out"); return }
        val deviceId = runCatching { DeviceIdentity.registrationId(context) }.getOrNull()
            ?: run { Log.w(TAG, "DROP: SMARTHOME_KEY_REVOKE no device id"); return }
        val app = context.applicationContext
        Thread {
            try {
                call(app, "revoke_device_key", JSONObject().put("device_id", deviceId).put("reason", "signout"), jwt)
                Log.i(TAG, "SMARTHOME_KEY_REVOKED reason=signout device=$deviceId")
            } catch (e: Exception) {
                Log.w(TAG, "DROP: SMARTHOME_KEY_REVOKE failed device=$deviceId: ${e.message}")
            }
        }.apply { name = "smarthome-key-revoke" }.start()
    }

    private fun label(context: Context): String =
        runCatching { ConnectionPreferences(context).deviceFriendlyName }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL
}
