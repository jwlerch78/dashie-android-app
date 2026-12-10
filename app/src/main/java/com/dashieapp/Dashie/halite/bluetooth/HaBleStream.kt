package com.dashieapp.Dashie.halite.bluetooth

import android.os.SystemClock
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.BluetoothHaPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Posts what the radio hears to the Dashie HA integration's webhook, in batches (Smart Home P9, contract row 178).
 *
 * Batches every [FLUSH_SECONDS]. Within a batch, adverts identical but for RSSI collapse to the latest one: a sensor
 * repeats the same payload many times a second (~300/min from one Inkbird), and HA needs each CHANGE, not each copy.
 * A new reading is a new payload, so it is never collapsed away.
 *
 * The reply carries the integration's scan config whenever ours is stale; it is saved and [onConfig] fires so the
 * scanner can rebuild its screen-off filters.
 */
class HaBleStream(
    private val prefs: BluetoothHaPreferences,
    private val screenOn: () -> Boolean,
    private val onConfig: () -> Unit,
    /** Is the connections channel open? Reported as `"connect"`, which makes HA offer this tablet for connections. */
    private val connectOpen: () -> Boolean = { false },
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    private val executor = Executors.newSingleThreadScheduledExecutor { Thread(it, "HaBleStream") }
    private val pending = LinkedHashMap<String, Advert>()
    private var task: ScheduledFuture<*>? = null
    private var failures = 0
    /** Consecutive failures on the CURRENT origin; at [SWITCH_AFTER] the other origin is tried (and back again). */
    private var originFailures = 0
    private var useFallback = false
    /** Failed batches since the last success, across both origins; past a full round on each, back off. */
    private var roundFailures = 0
    private var backoffUntil = 0L
    private var backoffMs = 0L
    private var forwarded = 0L
    private var droppedOverflow = 0

    fun start() {
        if (task != null) return
        task = executor.scheduleWithFixedDelay({ runCatching { flush(enabled = true) }.onFailure {
            Log.w(TAG, "DROP: flush crashed: $it")
        } }, FLUSH_SECONDS, FLUSH_SECONDS, TimeUnit.SECONDS)
    }

    /** Stop batching and tell HA to unregister this tablet's scanner. */
    fun stop() {
        task?.cancel(false); task = null
        executor.execute { runCatching { flush(enabled = false) } }
    }

    fun offer(a: Advert) {
        val key = a.address + ":" + a.name + ":" + a.manufacturerData.entries.joinToString { it.key.toString() + hex(it.value) } +
            a.serviceData.entries.joinToString { it.key + hex(it.value) }
        synchronized(pending) {
            if (pending.size >= MAX_PENDING && key !in pending) { droppedOverflow++; return }
            pending.remove(key); pending[key] = a
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun flush(enabled: Boolean) {
        val fallback = prefs.webhookFallbackUrl
        val url = if (useFallback && fallback.isNotEmpty()) fallback else prefs.webhookUrl
        if (url.isEmpty()) {
            if (enabled && failures++ % 60 == 0) Log.w(TAG, "DROP: no webhook yet; the HA integration has not handed one over")
            synchronized(pending) { pending.clear() }
            return
        }
        // Unreachable from here on every origin: retry rarely, not every 5 s forever (battery, heat, noise).
        if (enabled && SystemClock.elapsedRealtime() < backoffUntil) { synchronized(pending) { pending.clear() }; return }
        val batch = synchronized(pending) { pending.values.toList().also { pending.clear() } }
        if (enabled && batch.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        val body = JSONObject().apply {
            put("v", 1); put("enabled", enabled); put("screenOn", screenOn()); put("connect", enabled && connectOpen())
            put("configHash", prefs.scanConfigHash)
            put("adverts", JSONArray().apply { batch.forEach { put(toJson(it, now)) } })
        }
        val request = Request.Builder().url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        try {
            client.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                HaBleScannerService.Stats.lastForwardAt = System.currentTimeMillis()
                HaBleScannerService.Stats.lastForwardOk = resp.isSuccessful
                if (!resp.isSuccessful) {
                    if (failures++ % 20 == 0) Log.w(TAG, "DROP: HA refused a batch of ${batch.size}: HTTP ${resp.code} (${originLabel()})")
                    originFailed()
                    return
                }
                failures = 0; originFailures = 0; roundFailures = 0; backoffMs = 0L; backoffUntil = 0L
                if (HaBleScannerService.Stats.unreachable) {
                    HaBleScannerService.Stats.unreachable = false
                    Log.i(TAG, "SMARTHOME_BLE_REACHABLE again via ${originLabel()}")
                }
                forwarded += batch.size
                val reply = runCatching { JSONObject(text) }.getOrNull()
                Log.i(TAG, "SMARTHOME_BLE_FORWARD n=${batch.size} accepted=${reply?.optInt("accepted")} " +
                    "status=${reply?.optString("status")} total=$forwarded overflow=$droppedOverflow screen=${screenOn()}")
                droppedOverflow = 0
                BluetoothHaDevices.onReply(reply)
                reply?.takeIf { it.has("connectSupported") }?.let { HaBleScannerService.Stats.connectSupported = it.optBoolean("connectSupported") }
                reply?.optJSONObject("config")?.let { config ->
                    prefs.setScanConfig(config.toString(), reply.optString("configHash"))
                    Log.i(TAG, "SMARTHOME_BLE_CONFIG matchers=${config.optJSONArray("matchers")?.length()} " +
                        "addresses=${config.optJSONArray("addresses")?.length()}")
                    onConfig()
                }
            }
        } catch (e: Exception) {
            HaBleScannerService.Stats.lastForwardAt = System.currentTimeMillis()
            HaBleScannerService.Stats.lastForwardOk = false
            if (failures++ % 20 == 0) Log.w(TAG, "DROP: batch of ${batch.size} not delivered (${originLabel()}): ${e.javaClass.simpleName} ${e.message}")
            originFailed()
        }
    }

    private fun originLabel() = if (useFallback) "fallback origin" else "HA's origin"

    /** After [SWITCH_AFTER] straight failures, try the other origin; a working one sticks until it fails in turn. */
    private fun originFailed() {
        // A full round on every origin failed: HA's webhook is local_only, so this house needs the tablet to reach HA
        // on a LOCAL address and has none that works (e.g. HTTPS-proxy-only with no usable internal_url). Say so once,
        // then back off to a slow floor; the first success, a new hand-off or a service restart re-arms it.
        val origins = if (prefs.webhookFallbackUrl.isEmpty()) 1 else 2
        if (++roundFailures >= SWITCH_AFTER * origins) {
            if (!HaBleScannerService.Stats.unreachable) {
                HaBleScannerService.Stats.unreachable = true
                Log.w(TAG, "DROP: SMARTHOME_BLE_UNREACHABLE no local address for Home Assistant works from this tablet " +
                    "($origins origin(s) tried); Bluetooth for HA needs one. Backing off.")
            }
            backoffMs = (if (backoffMs == 0L) 30_000L else backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            backoffUntil = SystemClock.elapsedRealtime() + backoffMs
        }
        if (++originFailures < SWITCH_AFTER || prefs.webhookFallbackUrl.isEmpty()) return
        useFallback = !useFallback; originFailures = 0
        Log.w(TAG, "SMARTHOME_BLE_ORIGIN switched to ${originLabel()} after $SWITCH_AFTER failed batches")
    }

    companion object {
        private const val TAG = "HaBleStream"
        const val FLUSH_SECONDS = 5L
        private const val MAX_PENDING = 2000
        private const val SWITCH_AFTER = 6 // 30 s of failed batches
        private const val MAX_BACKOFF_MS = 10 * 60_000L

        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

        /** Wire shape: contract row 178 / ble_scanner.py `_parse_advert`. */
        fun toJson(a: Advert, nowElapsedMs: Long): JSONObject = JSONObject().apply {
            put("a", a.address); put("r", a.rssi)
            a.name?.let { put("n", it) }
            if (a.serviceUuids.isNotEmpty()) put("u", JSONArray(a.serviceUuids))
            if (a.serviceData.isNotEmpty()) put("sd", JSONObject().apply { a.serviceData.forEach { (k, v) -> put(k, hex(v)) } })
            if (a.manufacturerData.isNotEmpty()) put("md", JSONObject().apply { a.manufacturerData.forEach { (k, v) -> put(k.toString(), hex(v)) } })
            a.txPower?.let { put("tx", it) }
            put("age", (nowElapsedMs - a.elapsedRealtimeMs).coerceAtLeast(0))
        }
    }
}
