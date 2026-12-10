package com.dashieapp.Dashie.halite.auth

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONObject
import javax.crypto.SecretKey

/**
 * Where a Dashie Kids Android tablet keeps its refresh credential: the refresh token AND the device id it is bound to,
 * sealed under [KidsRefreshKey] in prefs file [FILE] (U 11-09; .reference/threads/U-STRUCTURE-20261109_KIDS_REFRESH_TOKEN.md
 * in the web repo). The page reads and writes it through JsBridgeKidsRefreshDelegate; the JS end is
 * js/data/auth/kids-refresh-credential.js.
 *
 * Sign-out: CLEAR (SignOutScopeManifest `wholeFile(FILE, CLEAR)`). The Keystore key is not account data and stays.
 *
 * 🔴 FAIL CLOSED, AND QUIETLY: every failure reads as "no credential", which is today's 72h behaviour. That includes an
 * INVALIDATED key (a lock-screen change, some OEM restores; KS 11-09). Then the blob AND the key are deleted once, with one
 * DROP line, so the next sign-in starts clean. Never a throw to the page, never a retry loop. This is one of the three
 * mechanisms that would otherwise re-create the sign-out this exists to remove (the design's hazard class).
 */
class KidsRefreshStore(
    private val prefs: SharedPreferences,
    private val key: () -> SecretKey? = KidsRefreshKey::getOrCreate,
    private val dropKey: () -> Unit = KidsRefreshKey::delete,
) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    data class Credential(val token: String, val deviceId: String)

    fun read(): Credential? {
        val blob = prefs.getString(SLOT, null) ?: return null
        val k = key() ?: return null
        return try {
            val o = JSONObject(String(KidsRefreshSealer.unseal(blob, k, AAD), Charsets.UTF_8))
            Credential(o.getString("token"), o.getString("deviceId"))
        } catch (e: Exception) {
            Log.w(TAG, "DROP: REFRESHTOKEN android credential unreadable (${e.javaClass.simpleName}) - cleared, 72h session only")
            prefs.edit().remove(SLOT).commit()
            dropKey()
            null
        }
    }

    fun write(token: String, deviceId: String): Boolean {
        if (!token.startsWith("dkr_") || deviceId.isBlank()) {
            Log.w(TAG, "DROP: REFRESHTOKEN android set refused - missing or malformed token/deviceId")
            return false
        }
        val k = key() ?: return false
        return try {
            val plain = JSONObject().put("token", token).put("deviceId", deviceId).toString().toByteArray(Charsets.UTF_8)
            prefs.edit().putString(SLOT, KidsRefreshSealer.seal(plain, k, AAD)).commit()
                .also { if (it) Log.i(TAG, "REFRESHTOKEN: android stored for device ${deviceId.take(8)}") }
        } catch (e: Exception) {
            Log.w(TAG, "DROP: REFRESHTOKEN android store failed (${e.javaClass.simpleName})")
            false
        }
    }

    fun clear(): Boolean {
        val had = prefs.contains(SLOT)
        prefs.edit().remove(SLOT).commit()
        Log.i(TAG, "REFRESHTOKEN: android cleared (had=$had)")
        return had
    }

    companion object {
        private const val TAG = "KidsRefresh"
        const val FILE = "dashie_kids_refresh"
        const val SLOT = "credential"
        private val AAD = "$FILE/$SLOT".toByteArray(Charsets.UTF_8)
    }
}
