package com.dashieapp.Dashie.halite.videofeed

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.edition.ApiPaths
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.HaTokenExtractor
import com.dashieapp.Dashie.util.LocalHostsTrustingHttpClient
import com.dashieapp.Dashie.util.StableDeviceId
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * HA's feed registry (`/api/dashie/feeds`) and each tablet's mode in it (`/feeds/subscriptions/<deviceId>`), for a
 * tablet WITH Home Assistant. Moved out of VideoFeedPreferences unchanged, apart from one guard: with HA switched
 * off, nothing is sent. Before that guard, an HA address and token kept after switching HA off were enough, and
 * a Smart Home camera reached HA with its login in the URL (vc300-302, found 2026-10-01).
 */
object HaFeedStore {

    private const val TAG = "VideoFeedPreferences"

    /** HA's feeds and this tablet's modes in it, or null when HA can't be asked. Blocking. */
    class Fetched(val feeds: JSONObject, val modes: Map<String, String>)

    fun save(context: Context, rule: JSONObject) = withHa(context, "save ${rule.optString("id")}") { client, baseUrl, token ->
        val trigger = rule.optString("triggerEntityId", "")
        val triggers = JSONArray()
        if (trigger.isNotEmpty()) triggers.put(JSONObject().put("entity_id", trigger).put("state", rule.optString("triggerState", "on")))
        val playSound = rule.optBoolean("playSoundOnTrigger", false)
        val haFeed = JSONObject().apply {
            put("id", rule.optString("id"))
            put("label", rule.optString("name", rule.optString("cameraName", "")))
            put("camera_entity_id", rule.optString("cameraEntityId", ""))
            put("triggers", triggers)
            put("stream_source_type", rule.optString("streamSourceType", "entity"))
            put("stream_source_url", rule.optString("streamSourceUrl", ""))
            put("auto_dismiss_seconds", rule.optInt("autoDismissSeconds", 30))
            put("continue_while_active", rule.optBoolean("continueWhileActive", true))
            put("alert_sound", if (playSound) rule.optString("triggerSound", "extra_wood_knock") else "")
            put("fps", rule.optInt("fps", 10))
            put("quality", rule.optInt("quality", 8))
            put("resolution", rule.optInt("resolution", 480))
            put("frigate_camera_override", rule.optString("frigateCameraOverride", ""))
        }
        val request = Request.Builder().url("$baseUrl${ApiPaths.HA}/feeds")
            .addHeader("Authorization", "Bearer $token")
            .post(haFeed.toString().toRequestBody(JSON)).build()
        client.newCall(request).execute().use { Log.i(TAG, "Save feed to HA: ${rule.optString("id")} → ${it.code}") }
        // This tablet's mode too, so the coordinator knows whether to send it triggers.
        postMode(client, baseUrl, token, context, rule.optString("id"), rule.optString("subscriptionMode", "subscribed"))
    }

    fun setMode(context: Context, feedId: String, mode: String) {
        if (feedId.isEmpty()) return
        withHa(context, "mode $feedId=$mode") { client, baseUrl, token -> postMode(client, baseUrl, token, context, feedId, mode) }
    }

    fun delete(context: Context, feedId: String) = withHa(context, "delete $feedId") { client, baseUrl, token ->
        val request = Request.Builder().url("$baseUrl${ApiPaths.HA}/feeds/${URLEncoder.encode(feedId, "UTF-8")}")
            .addHeader("Authorization", "Bearer $token").delete().build()
        client.newCall(request).execute().use { Log.i(TAG, "Delete feed from HA: $feedId → ${it.code}") }
    }

    fun fetch(context: Context): Fetched? {
        val (baseUrl, token) = HaTokenExtractor.getValidCredentialsSync(HalitePreferences(context)) ?: return null
        val client = client()
        val modes = mutableMapOf<String, String>()
        val deviceId = StableDeviceId.read(context)
        if (deviceId.isNotEmpty()) runCatching {
            val req = Request.Builder().url("$baseUrl${ApiPaths.HA}/feeds/subscriptions/$deviceId")
                .addHeader("Authorization", "Bearer $token").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val json = JSONObject(resp.body?.string() ?: "{}").optJSONObject("feed_modes") ?: return@use
                json.keys().forEach { k -> modes[k] = json.getString(k) }
            }
        }
        val req = Request.Builder().url("$baseUrl${ApiPaths.HA}/feeds").addHeader("Authorization", "Bearer $token").get().build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) { Log.w(TAG, "Pull feeds from HA failed: ${resp.code}"); return null }
            Fetched(JSONObject(resp.body?.string() ?: "{}").optJSONObject("feeds") ?: JSONObject(), modes)
        }
    }

    private fun postMode(client: OkHttpClient, baseUrl: String, token: String, context: Context, feedId: String, mode: String) {
        val deviceId = StableDeviceId.read(context)
        if (feedId.isEmpty() || deviceId.isEmpty()) return
        val body = JSONObject().put("feed_modes", JSONObject().put(feedId, mode))
        val request = Request.Builder().url("$baseUrl${ApiPaths.HA}/feeds/subscriptions/$deviceId")
            .addHeader("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(JSON)).build()
        client.newCall(request).execute().use { Log.i(TAG, "Sync subscription to HA: $feedId=$mode → ${it.code}") }
    }

    /** Run [block] on a worker thread with HA's address and token; refuses, loudly, when HA is off here. */
    private fun withHa(context: Context, what: String, block: (OkHttpClient, String, String) -> Unit) {
        if (DirectFeed.noHa(context)) { Log.w(TAG, "DROP: HA feed $what: Home Assistant is off on this tablet"); return }
        Thread {
            try {
                val (baseUrl, token) = HaTokenExtractor.getValidCredentialsSync(HalitePreferences(context)) ?: return@Thread
                block(client(), baseUrl, token)
            } catch (e: Exception) {
                Log.w(TAG, "Failed HA feed $what", e)
            }
        }.start()
    }

    private fun client() = LocalHostsTrustingHttpClient.builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()

    private val JSON = "application/json".toMediaType()
}
