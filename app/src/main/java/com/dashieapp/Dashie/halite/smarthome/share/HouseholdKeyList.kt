package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync
import org.json.JSONObject

/**
 * The household's device keys with the SERVER's `access` answer (db-ops `list_household_device_keys`, plan P3).
 *
 * A plain fetch per request, NO cache (O, 10-13), so a revoke or a kid toggle takes effect on the next request.
 * Membership is never re-derived here: the server decided `access`, and the holder only reads it.
 */
object HouseholdKeyList {
    private const val TAG = "SmartHomeShare"

    data class Key(
        val deviceId: String, val label: String?, val publicKey: String, val alg: String,
        val access: String, val reason: String?,
        /** The server's `household_role` (owner|parent|child|guest, or null; database-operations v407+). Absent on an older
         *  server, which reads as null and so refuses wherever a role is required. */
        val householdRole: String? = null,
    )

    /** The server call, swappable in tests. */
    internal var call: (Context, String, JSONObject) -> JSONObject? = { ctx, op, data -> HouseholdSync.call(ctx, op, data) }

    /** Blocking (network). Null when there is no account or the call failed (logged): the verifier then refuses. */
    fun fetch(context: Context): List<Key>? = try {
        val resp = call(context, "list_household_device_keys", JSONObject())
            ?: run { Log.w(TAG, "DROP: SMARTHOME_KEYLIST no account"); null }
        resp?.let { parse(it) }
    } catch (e: Exception) {
        Log.w(TAG, "DROP: SMARTHOME_KEYLIST failed: ${e.message}")
        null
    }

    internal fun parse(resp: JSONObject): List<Key> {
        val arr = resp.optJSONArray("keys") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            runCatching {
                Key(o.getString("device_id"), o.optString("device_label").ifBlank { null }, o.getString("public_key"),
                    o.getString("alg"), o.getString("access"), o.optString("reason").takeUnless { o.isNull("reason") || it.isBlank() },
                    o.optString("household_role").takeUnless { o.isNull("household_role") || it.isBlank() })
            }.onFailure { Log.w(TAG, "DROP: SMARTHOME_KEYLIST row unreadable i=$i") }.getOrNull()
        }
    }
}
