package com.dashieapp.Dashie.api.handlers

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import com.dashieapp.Dashie.halite.bluetooth.HaBleScannerService
import com.dashieapp.Dashie.halite.preferences.BluetoothHaPreferences
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Bluetooth for HA (Smart Home P9, contract row 178): the two touch points with the Dashie HA integration's poll.
 *
 *  - [deviceInfoEntry]: the `haBle` key in `deviceInfo`. `supported` tells the integration it may hand a webhook to
 *    this app at all (an older app never reports it, so it never receives an unknown command). The webhook id itself
 *    is a credential, so only a short hash of it is reported, for the integration to compare with its own.
 *  - `setHaBleWebhook`: the integration hands over its webhook. Saved, then the scanner is (re)started if the family
 *    has the feature on.
 */
class HaBleApiHandler(private val context: Context) {

    fun deviceInfoEntry(): JSONObject {
        val prefs = BluetoothHaPreferences(context)
        return JSONObject().apply {
            put("supported", context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE))
            put("enabled", prefs.enabled)
            put("webhookHash", prefs.webhookId.takeIf { it.isNotEmpty() }?.let(::webhookHash).orEmpty())
        }
    }

    fun handleSetWebhook(params: Map<String, String>): NanoHTTPD.Response {
        val id = params["webhookId"].orEmpty()
        val path = params["path"].orEmpty()
        if (!WEBHOOK_ID.matches(id) || path != "/api/webhook/$id") {
            Log.w(TAG, "DROP: setHaBleWebhook refused (id ${id.length} chars, path ok=${path == "/api/webhook/$id"})")
            return errorResponse("invalid webhookId or path")
        }
        // Origin order (contract row 178): HA's own internal URL (get_url, allow_external/cloud false) first; this
        // tablet's own HA address second, tried by HaBleStream when the first cannot be reached from here.
        val own = originOf(ConnectionPreferences(context).haUrl)
        val origin = params["url"]?.takeIf { it.startsWith("http") }?.let(::originOf) ?: own
            ?: return errorResponse("no Home Assistant address known")
        BluetoothHaPreferences(context).setWebhook(id, origin + path, own?.let { it + path }.orEmpty())
        Log.i(TAG, "SMARTHOME_BLE_WEBHOOK saved origin=$origin fallback=${own?.takeIf { it != origin } ?: "none"} hash=${webhookHash(id)}")
        HaBleScannerService.sync(context)
        return successResponse("webhook saved")
    }

    companion object {
        private const val TAG = "HaBleApi"
        private val WEBHOOK_ID = Regex("^[0-9a-f]{16,128}$")

        /** First 16 hex of sha256, as the integration computes it (ble_webhook.py `webhook_hash`). */
        fun webhookHash(id: String): String =
            MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

        /** `scheme://host[:port]` of a URL, dropping any dashboard path or query. */
        fun originOf(url: String): String? {
            val u = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return null
            val scheme = u.scheme ?: return null
            val host = u.host ?: return null
            val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
            return "$scheme://$h" + (if (u.port > 0) ":${u.port}" else "")
        }
    }
}
