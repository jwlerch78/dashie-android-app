package com.dashieapp.Dashie.halite.smarthome.household

import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import org.json.JSONObject

/**
 * One device in the household list (build plan P1): `{device_key, record}` both ways. `record` IS the tablet's own
 * device JSON ([SmartHomePreferences.toJson]), so the cloud copy and the scan cache are one shape. Contract row 169
 * (.reference/JS_KOTLIN_CONTRACTS.md), gated by a byte-identical fixture read here and by smart-home.test.ts.
 */
object HomeDeviceRecord {

    /**
     * The household-list key. The protocol's own id when there is one; the IP only as a fallback, because DHCP moves
     * it (O's review, 09-30). The ONLY place the key is computed: the server stores what it is given.
     */
    fun key(d: DiscoveredDevice): String = when {
        d.ha != null -> "ha:${d.stableId}"   // the iPhone's key for the same row (ha-import.js), so merge never doubles it
        else -> d.stableId?.let { "id:$it" } ?: "ip:${d.brand}|${d.ip}"
    }

    fun toRow(d: DiscoveredDevice): JSONObject =
        JSONObject().put("device_key", key(d)).put("record", SmartHomePreferences.toJson(d))

    /** A listed row → the device, marked when the household hasn't seen it for a week. */
    fun fromRow(row: JSONObject): DiscoveredDevice {
        val d = SmartHomePreferences.fromJson(row.getJSONObject("record"))
        return if (row.optBoolean("not_seen_recently")) d.copy(details = d.details + (LAST_SEEN to NOT_SEEN_RECENTLY)) else d
    }

    /**
     * What a page shows: this tablet's scan, plus devices only other tablets have seen. Where both have a device,
     * this tablet's fresher reading wins.
     */
    fun merge(local: List<DiscoveredDevice>, household: List<DiscoveredDevice>): List<DiscoveredDevice> {
        val seen = local.map(::key).toSet()
        return local + household.filter { key(it) !in seen }
    }

    const val LAST_SEEN = "Last seen"
    const val NOT_SEEN_RECENTLY = "Not seen recently"
}
