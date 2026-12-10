package com.dashieapp.Dashie.halite.kidcalendar

import android.util.Log
import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.halite.HalitePreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Reads and writes one kid's calendar picks (`kid_permissions`, database-operations get/set_kid_permissions) from the
 * native Family settings (N9 piece 8). Same call shape and account-JWT auth as NotificationPrefsClient, so the tablet
 * needs no new JS bridge method. Results arrive on a background thread; marshal to the UI thread yourself.
 *
 * Writes are LOUD: a refusal or failure comes back as [Result.failure] and the caller puts the switch back. A write
 * that silently did nothing would tell a parent a calendar is off a kid's screen when it is not.
 */
object KidPermissionsClient {

    @Volatile private var prefs: HalitePreferences? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val exec: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kid-permissions-client").apply { isDaemon = true }
    }

    fun wire(prefs: HalitePreferences) {
        this.prefs = prefs
    }

    fun get(memberId: String, onResult: (Result<KidCalendarPerms>) -> Unit) {
        exec.execute {
            onResult(runCatching {
                val reply = call("get_kid_permissions", JSONObject().put("member_id", memberId))
                KidCalendarPerms.fromReply(reply) ?: throw IOException("get_kid_permissions: no permissions in reply")
            }.onFailure { Log.w(TAG, "DROP: KIDCAL get_kid_permissions failed for $memberId: ${it.message}") })
        }
    }

    /** Save the calendar half of one kid's picks. The reply's state is returned, so the screen shows what the server holds. */
    fun saveCalendar(memberId: String, perms: KidCalendarPerms, onResult: (Result<KidCalendarPerms>) -> Unit) {
        exec.execute {
            onResult(runCatching {
                val data = JSONObject()
                    .put("member_id", memberId)
                    .put("cal_page", perms.page)
                    .put("cal_tagged", perms.tagged)
                    .put("cal_visibility", perms.visibilityJson())
                val saved = KidCalendarPerms.fromReply(call("set_kid_permissions", data))
                    ?: throw IOException("set_kid_permissions: no permissions in reply")
                Log.i(TAG, "KIDCAL: saved kid=$memberId hidden=${saved.hidden.size} page=${saved.page} tagged=${saved.tagged}")
                saved
            }.onFailure { Log.w(TAG, "DROP: KIDCAL set_kid_permissions failed for $memberId: ${it.message}") })
        }
    }

    private fun call(operation: String, data: JSONObject): JSONObject {
        val jwt = accountJwt() ?: throw IOException("no account JWT")
        if (BuildConfig.SUPABASE_URL.isBlank()) throw IOException("no SUPABASE_URL in this flavor")
        val body = JSONObject().put("operation", operation).put("data", data).toString().toRequestBody(JSON)
        val request = Request.Builder()
            .url(BuildConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/database-operations")
            .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer $jwt")
            .post(body)
            .build()
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) throw IOException("$operation HTTP ${resp.code}: ${text.take(200)}")
            val parsed = JSONObject(text)
            if (!parsed.optBoolean("success")) throw IOException(parsed.optString("error", "$operation failed"))
            return parsed
        }
    }

    private fun accountJwt(): String? {
        val conn = prefs?.connection ?: return null
        return if (conn.hasSupabaseJwt && !conn.isSupabaseJwtExpired) conn.supabaseJwt else null
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()
    private const val TAG = "KidPermissionsClient"
}
