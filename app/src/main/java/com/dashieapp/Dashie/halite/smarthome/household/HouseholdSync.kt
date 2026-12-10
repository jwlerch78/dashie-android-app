package com.dashieapp.Dashie.halite.smarthome.household

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.util.StableDeviceId
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The household device list in the cloud (build plan P1): a tablet uploads what its scan found, and every Smart Home
 * page merges in what the other tablets found ([HomeDeviceRecord.merge]). Native-direct to database-operations, as
 * `ScheduleCloudMirror`, so it works with no webapp loaded. No account JWT → nothing to sync; the page shows this
 * tablet's own scan, as before.
 *
 * The pulled list is cached in its own prefs file, CLEARED on sign-out (SignOutScopeManifest): it belongs to the
 * account, unlike the scan cache, which describes the house and is kept.
 */
object HouseholdSync {

    private const val TAG = "SmartHomeScan"
    const val PREFS_NAME = "dashie_smart_home_household"
    internal const val KEY_JSON = "rows_json"   // DeviceLabels reads user_name from the same rows
    private const val KEY_AT = "pulled_at"
    const val STALE_MS = 60_000L

    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    /** After a finished scan: this tablet's devices into the household list. Off the main thread. */
    fun upload(context: Context, devices: List<DiscoveredDevice>) {
        if (devices.isEmpty()) return
        val app = context.applicationContext
        Thread({
            runCatching {
                val rows = JSONArray().apply { devices.take(200).forEach { put(HomeDeviceRecord.toRow(it)) } }
                val out = call(app, "upsert_home_devices", JSONObject().put("device_id", StableDeviceId.read(app)).put("devices", rows))
                Log.i(TAG, "SMARTHOME_LIST_UPLOADED n=${out?.optInt("upserted", -1)}")
            }.onFailure { Log.w(TAG, "DROP: household list upload failed: ${it.message}") }
        }, "HouseholdUpload").start()
    }

    /** Refresh the cached household list if it is older than [STALE_MS]; [onDone] runs on this worker thread. */
    fun pullIfStale(context: Context, onDone: () -> Unit = {}) {
        val app = context.applicationContext
        val store = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - store.getLong(KEY_AT, 0L) < STALE_MS) return
        Thread({ if (pullNow(app)) onDone() }, "HouseholdPull").start()
    }

    /**
     * Pull the household list NOW and cache it. BLOCKING: call it off the main thread (the widget's bridge worker does).
     * @return true when the list was read and cached; false (with a DROP) when it could not be.
     */
    fun pullNow(context: Context): Boolean {
        val app = context.applicationContext
        return runCatching {
            val out = call(app, "list_home_devices", JSONObject()) ?: return false
            val rows = out.optJSONArray("devices") ?: JSONArray()
            app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_JSON, rows.toString()).putLong(KEY_AT, System.currentTimeMillis()).apply()
            Log.i(TAG, "SMARTHOME_LIST_PULLED n=${rows.length()} source=cloud")
            true
        }.getOrElse { Log.w(TAG, "DROP: household list pull failed: ${it.message}"); false }
    }

    /** The cached household list (possibly empty). A row this tablet can't read is dropped with a WARN. */
    fun cached(context: Context): List<DiscoveredDevice> {
        val json = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_JSON, null)
            ?: return emptyList()
        val rows = runCatching { JSONArray(json) }.getOrElse { return emptyList() }
        return (0 until rows.length()).mapNotNull { i ->
            runCatching { HomeDeviceRecord.fromRow(rows.getJSONObject(i)) }
                .onFailure { Log.w(TAG, "DROP: household row $i unreadable: $it") }.getOrNull()
        }
    }

    /**
     * One database-operations call with the account JWT; null when there is no account to sync with. [jwtOverride] is
     * for a caller that captured the JWT before a sign-out sweep cleared it (DeviceKeyRegistrar.revokeOnSignOut).
     */
    internal fun call(context: Context, operation: String, data: JSONObject, jwtOverride: String? = null): JSONObject? {
        val conn = ConnectionPreferences(context)
        val jwt = jwtOverride ?: if (conn.hasSupabaseJwt && !conn.isSupabaseJwtExpired) conn.supabaseJwt else return null
        if (BuildConfig.SUPABASE_URL.isBlank()) return null
        val request = Request.Builder()
            .url(BuildConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/database-operations")
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer $jwt")
            .post(JSONObject().put("operation", operation).put("data", data).toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string() ?: "{}"
            check(resp.isSuccessful) { "$operation HTTP ${resp.code}: ${text.take(200)}" }
            val parsed = JSONObject(text)
            check(parsed.optBoolean("success")) { parsed.optString("error", "$operation failed") }
            return parsed
        }
    }
}
