package com.dashieapp.Dashie.halite.travel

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
 * Checks a typed home address against the `event-travel` edge function's geocoder, so the parent SEES what
 * the address resolved to before it is saved.
 *
 * John, 2026-09-19: the household's home address is the origin for "how long is the drive to the game" and
 * "leave by 8:25". 🔴 **A mis-geocoded address is silent and permanent**: every drive time afterwards is
 * measured from the wrong place, and nothing on any screen says so. The confirmation is therefore not a
 * nicety — it is the only moment the household can catch it.
 *
 * Same call shape and account-JWT auth as [com.dashieapp.Dashie.halite.notify.NotificationPrefsClient] and
 * FamilyAlertNotifier, on a daemon thread. The function holds the maps credential; nothing here does.
 *
 * ⚠️ VERIFICATION IS ADVISORY, NEVER A GATE. An unreachable function, an expired JWT, a kiosk with no
 * account — none of them may block a parent from saving an address they typed. A failure reports
 * [Result.Unverified] and the caller saves anyway; drive times simply fall back to the family ZIP until the
 * address resolves, which is exactly the behaviour of a household that has not set one.
 */
object HomeAddressClient {

    /** What the geocoder made of the typed text. */
    sealed class Result {
        /** The address resolved. [label] is the provider's own formatted address, to show back. */
        data class Found(val label: String) : Result()
        /** The function answered, and no place matches this text. */
        object NotFound : Result()
        /** We could not ask (offline, no account, function down). Save anyway; do not block. */
        data class Unverified(val why: String) : Result()
    }

    @Volatile private var prefs: HalitePreferences? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val exec: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "home-address-client").apply { isDaemon = true }
    }

    fun wire(prefs: HalitePreferences) {
        this.prefs = prefs
    }

    /**
     * Geocode [query]. The callback runs on a BACKGROUND thread — marshal to the UI thread yourself.
     */
    fun verify(query: String, onResult: (Result) -> Unit) {
        val q = query.trim()
        if (q.isEmpty()) {
            onResult(Result.NotFound)
            return
        }
        exec.execute {
            val result = try {
                val jwt = accountJwt() ?: throw IOException("no account JWT")
                if (BuildConfig.SUPABASE_URL.isBlank()) throw IOException("no SUPABASE_URL in this flavor")
                val body = JSONObject().put("op", "geocode").put("query", q)
                    .toString().toRequestBody(JSON)
                val request = Request.Builder()
                    .url(BuildConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/event-travel")
                    .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer $jwt")
                    .post(body)
                    .build()
                client.newCall(request).execute().use { resp ->
                    val text = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: ${text.take(160)}")
                    val parsed = JSONObject(text)
                    val place = parsed.optJSONObject("place")
                    val label = place?.optString("label").orEmpty()
                    // The function answers 200 with a `reason` and no place for the ordinary misses
                    // (unknown address, provider unconfigured, daily ceiling). Only a missing place with
                    // an explicit not-found reason is a real "no such address"; everything else is a
                    // failure to ASK, which must not read as "your address is wrong".
                    when {
                        label.isNotBlank() -> Result.Found(label)
                        parsed.optString("reason") == "not_found" -> Result.NotFound
                        else -> Result.Unverified(parsed.optString("reason", "no answer"))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "home address not verified: ${e.message}")
                Result.Unverified(e.message ?: "unreachable")
            }
            onResult(result)
        }
    }

    private fun accountJwt(): String? {
        val conn = prefs?.connection ?: return null
        return if (conn.hasSupabaseJwt && !conn.isSupabaseJwtExpired) conn.supabaseJwt else null
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()
    private const val TAG = "HomeAddressClient"
}
