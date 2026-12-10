package com.dashieapp.Dashie.halite.bluetooth

import android.os.SystemClock
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * What the Bluetooth for Home Assistant page shows (Smart Home P9): HA's OWN devices this tablet hears, in HA's names,
 * and whether HA uses this tablet or another receiver for each. Everything else the radio hears is only counted: it
 * is mostly phones and TVs on rotating addresses, nothing a family can act on (John, 10-04).
 *
 * Live and in-process, like HaBleScannerService.Stats. Names come from the integration's scan config
 * (BleLearnedFilters.names); "via" from each batch reply (`heardVia`, ble_webhook.py `_heard_via`).
 */
object BluetoothHaDevices {

    enum class Via { THIS, OTHER, UNKNOWN }

    data class Device(val address: String, val name: String, val rssi: Int, val heardAgoMs: Long, val via: Via)

    /** Something nearby HA does not use: what it calls itself (if anything) and who made it (if it says). */
    data class Other(val address: String, val label: String, val rssi: Int, val heardAgoMs: Long)

    private data class Heard(val at: Long, val rssi: Int, val name: String?, val companyId: Int?)

    /** "Nearby" on the page means heard within this window. */
    const val RECENT_MS = 10 * 60_000L
    /** Forget an address entirely after this (bounds the map; rotating addresses never come back). */
    private const val FORGET_MS = 60 * 60_000L
    /** HA's answer is per batch (5 s); older than this and it no longer describes now. */
    private const val VIA_FRESH_MS = 60_000L

    private val heard = ConcurrentHashMap<String, Heard>()
    @Volatile private var via: Map<String, String> = emptyMap()
    @Volatile private var viaAt = 0L

    fun heard(address: String, rssi: Int, name: String? = null, companyId: Int? = null, now: Long = SystemClock.elapsedRealtime()) {
        // A device's name is often only in its scan response: keep the last one seen rather than blanking it.
        val prev = heard[address]
        heard[address] = Heard(now, rssi, name ?: prev?.name, companyId ?: prev?.companyId)
    }

    /** From a batch reply; a reply without `heardVia` (an older integration) leaves "via" unknown. */
    fun onReply(reply: JSONObject?, now: Long = SystemClock.elapsedRealtime()) {
        via = parseVia(reply) ?: return
        viaAt = now
    }

    /** HA's devices heard in the last [RECENT_MS], strongest first. */
    fun helping(names: Map<String, String>, now: Long = SystemClock.elapsedRealtime()): List<Device> {
        forgetOld(now)
        return names.keys.mapNotNull { device(it, names, now) }.filter { it.heardAgoMs <= RECENT_MS }.sortedByDescending { it.rssi }
    }

    /** Everything else heard in the last [RECENT_MS]. */
    fun othersNearby(names: Map<String, String>, now: Long = SystemClock.elapsedRealtime()): Int = others(names, now).size

    /** The rest, strongest first, for the "Other devices nearby" list. */
    fun others(names: Map<String, String>, now: Long = SystemClock.elapsedRealtime()): List<Other> {
        forgetOld(now)
        return heard.filter { (address, h) -> address !in names && now - h.at <= RECENT_MS }
            .map { (address, h) -> Other(address, otherLabel(address, h), h.rssi, now - h.at) }
            .sortedByDescending { it.rssi }
    }

    /** "Living Room TV"; else "Apple device (…6C:27)"; else "Unnamed device (…6C:27)". */
    private fun otherLabel(address: String, h: Heard): String {
        h.name?.takeIf { it.isNotBlank() }?.let { return it }
        val tail = "(…${address.takeLast(5)})"
        return COMPANIES[h.companyId]?.let { "$it device $tail" } ?: "Unnamed device $tail"
    }

    /** Bluetooth SIG company identifiers of makers a household is likely to see (assigned numbers). */
    private val COMPANIES = mapOf(
        0x004C to "Apple", 0x0006 to "Microsoft", 0x0075 to "Samsung", 0x00E0 to "Google", 0x0171 to "Amazon",
        0x05A7 to "Sonos", 0x009E to "Bose", 0x0087 to "Garmin", 0x038F to "Xiaomi", 0x0059 to "Nordic",
    )

    /** One of HA's devices, however long ago it was heard (the detail page outlives the 10-minute list). */
    fun device(address: String, names: Map<String, String>, now: Long = SystemClock.elapsedRealtime()): Device? {
        val h = heard[address] ?: return null
        val v = if (now - viaAt > VIA_FRESH_MS) null else via[address]
        return Device(address, names[address].orEmpty().ifBlank { address }, h.rssi, now - h.at,
            when (v) { "this" -> Via.THIS; "other" -> Via.OTHER; else -> Via.UNKNOWN })
    }

    fun signalLabel(rssi: Int): String = when {
        rssi >= -65 -> "Strong"
        rssi >= -80 -> "Good"
        else -> "Weak"
    }

    fun agoLabel(ms: Long): String = when {
        ms < 10_000 -> "Just now"
        ms < 60_000 -> "${ms / 1000} seconds ago"
        ms < 120_000 -> "1 minute ago"
        else -> "${ms / 60_000} minutes ago"
    }

    fun viaLabel(v: Via): String = when (v) {
        Via.THIS -> "This tablet"
        Via.OTHER -> "Another receiver"
        Via.UNKNOWN -> "Not known yet"
    }

    private fun forgetOld(now: Long) { heard.entries.removeIf { now - it.value.at > FORGET_MS } }

    internal fun parseVia(reply: JSONObject?): Map<String, String>? {
        val o = reply?.optJSONObject("heardVia") ?: return null
        return o.keys().asSequence().associate { it.uppercase() to o.optString(it) }
    }

    @androidx.annotation.VisibleForTesting
    internal fun reset() { heard.clear(); via = emptyMap(); viaAt = 0L }
}
