package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences

/**
 * Bluetooth for HA (Smart Home P9): this tablet's radio serving Home Assistant as a remote Bluetooth scanner.
 *
 * Its OWN prefs file, deliberately outside SettingsSyncNotifier's SYNCED_PREF_FILES: nothing here syncs yet.
 * O's review F4 (10-03) syncs [enabled] only, `scope: 'device'`, when the settings page lands; everything else is
 * device-local by nature (the webhook is THIS tablet's, and the learned filters are what THIS radio has heard).
 *
 * The webhook id is a credential (it is what lets a POST into HA), so it never leaves the tablet and is never logged
 * in full.
 */
class BluetoothHaPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** "Bluetooth for Home Assistant" — DEFAULT OFF. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_ENABLED, value).apply() }

    /** "Let Home Assistant connect" — DEFAULT OFF. Opens HaBleChannel while the scanner runs. */
    var connectEnabled: Boolean
        get() = prefs.getBoolean(KEY_CONNECT_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_CONNECT_ENABLED, value).apply() }

    /** Handed over by the Dashie HA integration (`setHaBleWebhook`). Empty until it does. */
    val webhookId: String get() = prefs.getString(KEY_WEBHOOK_ID, "").orEmpty()

    /** Full URL to POST batches to, built at hand-off from HA's own internal URL or this tablet's HA address. */
    val webhookUrl: String get() = prefs.getString(KEY_WEBHOOK_URL, "").orEmpty()

    /**
     * Second origin for the same webhook: THIS tablet's own HA address, used when HA's internal URL (the primary) cannot
     * be reached from here, e.g. an unset or stale `internal_url`. Empty when it is the same origin.
     */
    val webhookFallbackUrl: String get() = prefs.getString(KEY_WEBHOOK_FALLBACK_URL, "").orEmpty()

    fun setWebhook(id: String, url: String, fallbackUrl: String = "") {
        prefs.edit().putString(KEY_WEBHOOK_ID, id).putString(KEY_WEBHOOK_URL, url)
            .putString(KEY_WEBHOOK_FALLBACK_URL, fallbackUrl.takeIf { it != url }.orEmpty()).apply()
    }

    /** The integration's scan config (`ble_matchers.py`), as received, and its hash. */
    val scanConfigJson: String get() = prefs.getString(KEY_CONFIG, "").orEmpty()
    val scanConfigHash: String get() = prefs.getString(KEY_CONFIG_HASH, "").orEmpty()

    fun setScanConfig(json: String, hash: String) {
        prefs.edit().putString(KEY_CONFIG, json).putString(KEY_CONFIG_HASH, hash).apply()
    }

    /**
     * Exact names this radio heard, with the screen on, on devices a WILDCARD HA matcher wants (BleLearnedFilters):
     * name → HA domain, OLDEST FIRST (least recently heard), so the scanner can evict from the front at the cap.
     *
     * No learned ADDRESSES (John, 2026-10-04): most sensors rotate their address, so 7 of 8 learned on the Samsung
     * matched nothing 20 min later. Only the addresses HA itself sends are used. No time-based expiry either: a device
     * can only be (re-)learned with the screen on, so expiring it could lose an asleep-only device for good.
     */
    var learnedNames: LinkedHashMap<String, String>
        get() {
            val raw = prefs.getString(KEY_LEARNED_NAMES_JSON, null) ?: return LinkedHashMap()
            return runCatching {
                val arr = org.json.JSONArray(raw)
                LinkedHashMap<String, String>().apply {
                    for (i in 0 until arr.length()) arr.getJSONObject(i).let { put(it.getString("n"), it.optString("d")) }
                }
            }.getOrElse { android.util.Log.w("BluetoothHaPrefs", "DROP: learned names unreadable: $it"); LinkedHashMap() }
        }
        set(value) {
            val arr = org.json.JSONArray().apply { value.forEach { (n, d) -> put(org.json.JSONObject().put("n", n).put("d", d)) } }
            prefs.edit().putString(KEY_LEARNED_NAMES_JSON, arr.toString())
                .remove(KEY_LEARNED_NAMES_V0).remove(KEY_LEARNED_ADDRESSES_V0).apply()
        }

    companion object {
        const val PREFS_NAME = "dashie_ha_ble_prefs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_CONNECT_ENABLED = "connect_enabled"
        private const val KEY_WEBHOOK_ID = "webhook_id"
        private const val KEY_WEBHOOK_URL = "webhook_url"
        private const val KEY_WEBHOOK_FALLBACK_URL = "webhook_fallback_url"
        private const val KEY_CONFIG = "scan_config_json"
        private const val KEY_CONFIG_HASH = "scan_config_hash"
        private const val KEY_LEARNED_NAMES_JSON = "learned_names_json"
        // Unordered sets written by 125a05ecb..f3a2881b2 (never on a shipped build); cleared on the next save.
        private const val KEY_LEARNED_NAMES_V0 = "learned_names"
        private const val KEY_LEARNED_ADDRESSES_V0 = "learned_addresses"
    }
}
