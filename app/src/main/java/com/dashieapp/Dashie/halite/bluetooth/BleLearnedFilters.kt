package com.dashieapp.Dashie.halite.bluetooth

import android.bluetooth.le.ScanFilter
import android.os.ParcelUuid
import android.util.Log
import org.json.JSONObject

/**
 * What the radio keeps listening for with the screen off (Smart Home P9).
 *
 * Android stops UNFILTERED scans while the screen is off; FILTERED scans keep running at full rate (measured on a
 * Fire HD, Android 11: an Inkbird heard ~300 adverts/min asleep with filters, 0 without). So these filters are the
 * load-bearing piece of screen-off listening, not an optimisation. Sources:
 *
 *  1. The HA integration's scan config (`ble_matchers.py`, contract row 178): the Bluetooth matchers of every
 *     integration set up on that HA, plus every Bluetooth address already in HA's device registry.
 *  2. What this radio LEARNED with the screen on: the exact NAME of each advert a wildcard name matcher wanted.
 *     This is what covers HA's wildcard name matchers (55 of 77 name-only matchers), which no filter can express.
 *     Addresses are not learned: most sensors rotate them (7 of 8 dead within 20 min, Samsung spike 10-04).
 *
 * A manufacturer filter carries its data PREFIX (HA's `manufacturer_data_start`), or an EMPTY array, never null:
 * AOSP `ScanFilter.matches` only checks manufacturer data when it is non-null, and a zero-length prefix accepts any
 * advert with that ID (spike `ScanFilterBuilder`, 10-03).
 */
class BleLearnedFilters(configJson: String) {

    data class Matcher(
        val domain: String,
        val localName: String?,
        val manufacturerId: Int?,
        val manufacturerDataStart: ByteArray?,
        val serviceUuid: String?,
        val serviceDataUuid: String?,
    ) {
        private val nameRegex: Regex? = localName?.let { globToRegex(it) }
        val nameIsWildcard: Boolean get() = localName?.any { it == '*' || it == '?' || it == '[' } == true

        /** HA's semantics: every field the matcher names must match. */
        fun matches(a: Advert): Boolean {
            if (nameRegex != null && (a.name == null || !nameRegex.matches(a.name))) return false
            if (manufacturerId != null) {
                val data = a.manufacturerData[manufacturerId] ?: return false
                val start = manufacturerDataStart
                if (start != null && (data.size < start.size || !data.copyOf(start.size).contentEquals(start))) return false
            }
            if (serviceUuid != null && serviceUuid !in a.serviceUuids) return false
            if (serviceDataUuid != null && serviceDataUuid !in a.serviceData) return false
            return true
        }
    }

    val matchers: List<Matcher>
    val addresses: Set<String>
    /** HA's name for each of its devices, by address (the Bluetooth page's list; not a filter). */
    val names: Map<String, String>

    init {
        val o = runCatching { JSONObject(configJson.ifBlank { "{}" }) }.getOrElse {
            Log.w(TAG, "DROP: scan config unreadable: $it"); JSONObject()
        }
        matchers = o.optJSONArray("matchers")?.let { arr ->
            (0 until arr.length()).mapNotNull { i -> runCatching { parseMatcher(arr.getJSONObject(i)) }.getOrNull() }
        }.orEmpty()
        addresses = o.optJSONArray("addresses")?.let { arr ->
            (0 until arr.length()).map { arr.getString(it).uppercase() }.filter { MAC.matches(it) }.toSet()
        }.orEmpty()
        // An older integration sends no names: the page then lists HA's devices by address.
        val named = o.optJSONObject("names")
        names = addresses.associateWith { named?.optString(it).orEmpty() }
    }

    /** Does any of HA's matchers want this advert? (Used to learn, with the screen on.) */
    fun wanted(a: Advert): Matcher? = matchers.firstOrNull { it.matches(a) }

    /**
     * The screen-off filter list: HA's addresses + learned names + every matcher a filter can express. No learned
     * addresses (John, 10-04): most sensors rotate theirs, so only the addresses HA itself sends are used.
     */
    fun build(learnedNames: Set<String>): List<ScanFilter> = buildList {
        addresses.filter { MAC.matches(it) }.forEach {
            add(ScanFilter.Builder().setDeviceAddress(it).build())
        }
        // A wildcard name-only matcher has no filter form: the learned names stand in for it.
        val names = learnedNames + matchers.mapNotNull { m -> m.localName.takeIf { m.isNameOnly() && !m.nameIsWildcard } }
        names.filter { it.isNotBlank() }.forEach { add(ScanFilter.Builder().setDeviceName(it).build()) }
        matchers.filterNot { it.isNameOnly() }.mapNotNull { it.toFilter() }.distinctBy { it.toString() }.forEach { add(it) }
    }

    private fun Matcher.isNameOnly() = manufacturerId == null && serviceUuid == null && serviceDataUuid == null

    /** One filter for a matcher with a non-name field. An exact name narrows it; a wildcard name is left out. */
    private fun Matcher.toFilter(): ScanFilter? {
        val b = ScanFilter.Builder()
        if (localName != null && !nameIsWildcard) b.setDeviceName(localName)
        var any = false
        manufacturerId?.let { b.setManufacturerData(it, manufacturerDataStart ?: ByteArray(0)); any = true }
        serviceUuid?.let { runCatching { b.setServiceUuid(ParcelUuid.fromString(it)) }.onSuccess { any = true } }
        serviceDataUuid?.let { runCatching { b.setServiceData(ParcelUuid.fromString(it), ByteArray(0)) }.onSuccess { any = true } }
        if (!any) Log.w(TAG, "DROP: matcher for $domain has no usable filter field; its devices go unheard with the screen off")
        return if (any) b.build() else null
    }

    companion object {
        private const val TAG = "BleLearnedFilters"
        val MAC = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")

        private fun parseMatcher(o: JSONObject) = Matcher(
            domain = o.getString("domain"),
            localName = o.optString("local_name").ifEmpty { null },
            manufacturerId = if (o.has("manufacturer_id")) o.getInt("manufacturer_id") else null,
            manufacturerDataStart = o.optJSONArray("manufacturer_data_start")?.let { a ->
                ByteArray(a.length()) { a.getInt(it).toByte() }
            },
            serviceUuid = o.optString("service_uuid").ifEmpty { null }?.lowercase(),
            serviceDataUuid = o.optString("service_data_uuid").ifEmpty { null }?.lowercase(),
        )

        /** fnmatch-style, as HA matches `local_name`: `*`, `?` and `[...]`; everything else literal. */
        fun globToRegex(glob: String): Regex {
            val sb = StringBuilder()
            var i = 0
            while (i < glob.length) {
                when (val c = glob[i]) {
                    '*' -> sb.append(".*")
                    '?' -> sb.append('.')
                    '[' -> {
                        val end = glob.indexOf(']', i + 1)
                        if (end < 0) sb.append("\\[") else { sb.append('[').append(glob.substring(i + 1, end).replace("\\", "\\\\")).append(']'); i = end }
                    }
                    else -> sb.append(Regex.escape(c.toString()))
                }
                i++
            }
            return Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL)
        }
    }
}

/** One advertisement, as the scanner hands it on: the shape HaBleStream serialises (contract row 178). */
data class Advert(
    val address: String,
    val rssi: Int,
    val name: String?,
    val serviceUuids: List<String>,
    val serviceData: Map<String, ByteArray>,
    val manufacturerData: Map<Int, ByteArray>,
    val txPower: Int?,
    val elapsedRealtimeMs: Long,
)
