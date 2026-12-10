package com.dashieapp.Dashie.halite.preferences

/**
 * "Does THIS TABLET use Home Assistant?" — the one definition (HC §17, 2026-09-28).
 *
 * HA mode on AND a real address set. `haEnabled` alone is not enough: it DEFAULTS TRUE, so a tablet that never
 * set HA up reads as "has HA". The address alone is not enough either: a user who switched HA off still has one.
 * Per tablet, not per account — the HA address lives in this device's prefs.
 *
 * ⚠️ This means FULL HA: the tablet runs the HA dashboard. It is NOT "can this tablet talk to a Home Assistant" — a
 * tablet can also hold an HA CONNECTION made from Settings → Smart Home with full HA off (HC 11-11). For that question
 * use [com.dashieapp.Dashie.halite.smarthome.ha.HaSource] (`kind` / `available` / `connectionMode` / `credentials`).
 * The two are deliberately separate predicates (O 11-11, condition 1); pick by the question you are asking.
 */
object HaConfigured {
    fun of(conn: ConnectionPreferences): Boolean =
        conn.haEnabled && conn.buildFullUrl().let { it.isNotEmpty() && it != ConnectionPreferences.DEFAULT_HA_URL }
}
