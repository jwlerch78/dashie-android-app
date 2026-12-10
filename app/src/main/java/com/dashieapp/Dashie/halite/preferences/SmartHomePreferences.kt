package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.HaRef
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import org.json.JSONArray
import org.json.JSONObject

/**
 * Smart Home (HC §17, alpha): the "Enable Smart Home" switch and the last completed scan.
 *
 * PER DEVICE and deliberately NOT synced (John, 2026-09-29): it becomes household-wide when the shared device list
 * lands (HC §17 step 2), and syncing the switch before there is a shared list would sync a flag with nothing behind it.
 * Sign-out KEEPS it — the list describes the house, not the account (SignOutScopeManifest).
 *
 * The saved scan carries NO credentials: [DiscoveredDevice] has none, by design.
 */
class SmartHomePreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** DEFAULT OFF: the card stays grey until the family turns Smart Home on. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_ENABLED, value).apply() }

    /** "Listen for Bluetooth sensors" — DEFAULT OFF; turning it on is what asks for the permission. */
    var bleEnabled: Boolean
        get() = prefs.getBoolean(KEY_BLE_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_BLE_ENABLED, value).apply() }

    var lastScan: List<DiscoveredDevice>
        get() = decode(prefs.getString(KEY_LAST_SCAN, null))
        set(value) {
            prefs.edit().putString(KEY_LAST_SCAN, encode(value)).putLong(KEY_LAST_SCAN_AT, System.currentTimeMillis()).apply()
        }

    val lastScanAt: Long get() = prefs.getLong(KEY_LAST_SCAN_AT, 0L)
    companion object {
        private const val TAG = "SmartHomePrefs"
        const val PREFS_NAME = "dashie_smart_home_prefs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_BLE_ENABLED = "ble_enabled"
        private const val KEY_LAST_SCAN = "last_scan_json"
        private const val KEY_LAST_SCAN_AT = "last_scan_at"

        fun encode(devices: List<DiscoveredDevice>): String = JSONArray().apply { devices.forEach { put(toJson(it)) } }.toString()

        /**
         * ONE device's JSON: the saved scan here AND the household list's `record` column (build plan P1,
         * HomeDeviceRecord). One shape for both, so the cloud copy can never drift from what a tablet reads back.
         */
        fun toJson(d: DiscoveredDevice): JSONObject = JSONObject().apply {
            put("ip", d.ip); put("name", d.name); put("brand", d.brand); d.model?.let { put("model", it) }
            put("kind", d.kind.name); d.haDomain?.let { put("haDomain", it) }
            put("protocols", JSONArray(d.protocols.toList())); put("access", d.access.name)
            put("details", JSONObject(d.details)); d.stableId?.let { put("stableId", it) }
            d.ha?.let { h -> put("ha", JSONObject().put("entity_id", h.entityId).apply {
                h.areaId?.let { put("area_id", it) }; h.deviceId?.let { put("device_id", it) } }) }
        }

        /**
         * A row the iPhone wrote from Home Assistant (ha-import.js, fixture home-device-record-ha.json) has NO `ip`
         * and `access: HOME_ASSISTANT`. It must carry `stableId` and `ha.entity_id`, or it is unreadable (skipped with
         * a WARN by every caller). Every other row still requires `ip`.
         */
        fun fromJson(o: JSONObject): DiscoveredDevice {
            val access = LocalAccess.valueOf(o.getString("access"))
            val ha = if (access == LocalAccess.HOME_ASSISTANT) o.getJSONObject("ha").let { h ->
                HaRef(h.getString("entity_id"), h.optString("area_id").ifEmpty { null }, h.optString("device_id").ifEmpty { null })
            } else null
            if (ha != null) require(o.optString("stableId").isNotEmpty()) { "HA row without stableId" }
            val protocols = o.getJSONArray("protocols").let { p -> (0 until p.length()).map { p.getString(it) }.toSet() }
            val details = o.optJSONObject("details")?.let { d -> d.keys().asSequence().associateWith { d.getString(it) } }.orEmpty()
            return DiscoveredDevice(
                ip = if (ha != null) "" else o.getString("ip"), name = o.getString("name"), brand = o.getString("brand"),
                model = o.optString("model").ifEmpty { null }, kind = DeviceKind.valueOf(o.getString("kind")),
                haDomain = o.optString("haDomain").ifEmpty { null }, protocols = protocols,
                access = access, details = details,
                stableId = o.optString("stableId").ifEmpty { null }, ha = ha,
            )
        }

        /** A corrupt or older-shaped entry is skipped with a WARN (standing rule 2), never fatal. */
        fun decode(json: String?): List<DiscoveredDevice> {
            if (json.isNullOrBlank()) return emptyList()
            val arr = runCatching { JSONArray(json) }.getOrElse { Log.w(TAG, "DROP: saved scan unreadable: $it"); return emptyList() }
            return (0 until arr.length()).mapNotNull { i ->
                runCatching { fromJson(arr.getJSONObject(i)) }
                    .onFailure { Log.w(TAG, "DROP: saved device $i unreadable: $it") }.getOrNull()
            }
        }
    }
}
