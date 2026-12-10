package com.dashieapp.Dashie.halite.bluetooth

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.dashieapp.Dashie.halite.preferences.BluetoothHaPreferences
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Bluetooth for HA, connections: the tablet's end of the live channel to the Dashie HA integration
 * (`ble_channel.py`), open while "Let Home Assistant connect" is on. HA's connection requests arrive here and go to
 * [HaBleGattBridge]; answers, notifications and disconnects go back the same way. Wire: `ble-connect-wire.json`
 * (contract row 178b).
 *
 * The URL is the webhook's, with `/api/webhook/` → `/api/dashie/ble_channel/` (same credential, same LAN-only rule).
 * Primary origin first, then the fallback, alternating on failure; reconnects with backoff (2 s → 60 s).
 * [isOpen] is what HaBleStream reports to HA as `"connect"`, which is what makes HA offer this tablet for connections.
 */
class HaBleChannel(private val context: Context, private val prefs: BluetoothHaPreferences) {

    private val client = OkHttpClient.Builder().pingInterval(30, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
    private val sched = Executors.newSingleThreadScheduledExecutor { Thread(it, "HaBleChannel") }
    private val bridge = HaBleGattBridge(context, ::sendReply, ::send)
    @Volatile private var ws: WebSocket? = null
    @Volatile var isOpen = false; private set
    @Volatile private var running = false
    private var backoffMs = 0L
    private var useFallback = false

    fun start() { if (!running) { running = true; HaBleScannerService.Stats.channelOpen = false; sched.execute(::open) } }

    fun stop() {
        running = false
        ws?.close(1000, "stopped"); ws = null; isOpen = false; HaBleScannerService.Stats.channelOpen = null
        bridge.shutdown(); sched.shutdown()
        Log.i(TAG, "SMARTHOME_BLE_CHANNEL stopped")
    }

    private fun open() {
        if (!running) return
        val base = if (useFallback && prefs.webhookFallbackUrl.isNotEmpty()) prefs.webhookFallbackUrl else prefs.webhookUrl
        val url = channelUrl(base) ?: run { Log.w(TAG, "DROP: no channel URL (webhook '$base'); HA cannot connect through this tablet"); return }
        ws = client.newWebSocket(Request.Builder().url(url).build(), listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            ws = webSocket; isOpen = true; backoffMs = 0; HaBleScannerService.Stats.channelOpen = true
            send(JSONObject().put("t", "hello").put("v", VERSION).put("slots", HaBleGattBridge.MAX_CONNECTIONS).put("free", bridge.free))
            Log.i(TAG, "SMARTHOME_BLE_CHANNEL open via ${if (useFallback) "fallback" else "HA's"} origin")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val msg = runCatching { JSONObject(text) }.getOrNull() ?: run { Log.w(TAG, "DROP: non-JSON channel frame from HA"); return }
            if (msg.optString("t") == "req") bridge.handle(msg)
            else Log.w(TAG, "DROP: channel frame of unknown type '${msg.optString("t")}' from HA")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket, "closed $code $reason")

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            lost(webSocket, "${t.javaClass.simpleName} ${t.message} http=${response?.code}")
    }

    private fun lost(socket: WebSocket, why: String) {
        if (socket !== ws) return
        isOpen = false; ws = null; HaBleScannerService.Stats.channelOpen = false
        bridge.closeAll("channel lost")
        if (!running) return
        if (prefs.webhookFallbackUrl.isNotEmpty()) useFallback = !useFallback
        backoffMs = (if (backoffMs == 0L) 2_000L else backoffMs * 2).coerceAtMost(60_000L)
        Log.w(TAG, "SMARTHOME_BLE_CHANNEL lost ($why); retrying in ${backoffMs / 1000} s")
        runCatching { sched.schedule(::open, backoffMs, TimeUnit.MILLISECONDS) }
    }

    private fun sendReply(id: Int, ok: Boolean, result: JSONObject) {
        send(result.put("t", "res").put("id", id).put("ok", ok))
        if (!ok) Log.w(TAG, "SMARTHOME_BLE_GATT request $id failed: ${result.optString("err")}")
    }

    private fun send(msg: JSONObject) {
        if (ws?.send(msg.toString()) != true) Log.w(TAG, "DROP: channel closed; could not send ${msg.optString("t")} ${msg.optString("ev")}")
    }

    companion object {
        private const val TAG = "HaBleChannel"
        const val VERSION = 1

        /** `http://ha:8123/api/webhook/<id>` → `ws://ha:8123/api/dashie/ble_channel/<id>`; null if not a webhook URL. */
        fun channelUrl(webhookUrl: String): String? {
            if (!webhookUrl.contains("/api/webhook/")) return null
            return webhookUrl.replace("/api/webhook/", "/api/dashie/ble_channel/")
                .replaceFirst(Regex("^http"), "ws")
        }

        /** Android 12+ needs BLUETOOTH_CONNECT ("Nearby devices") to connect; older versions only BLUETOOTH. */
        fun connectPermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyArray()

        fun permitted(context: Context): Boolean = connectPermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }
}
