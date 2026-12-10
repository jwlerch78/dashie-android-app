package com.dashieapp.Dashie.controlcenter

import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind

/**
 * The Smart Home Control Center card (HC §17). Own file for the same reason as [buildSportsCard]:
 * [ControlCenterStateProvider] sits at its size budget.
 *
 * ⚠️ Gated by its CALLER on `AlphaSurfaces.smartHome` (alpha AND no Home Assistant on this tablet). Do not add a
 * second gate here. ON (green) means the family switched Smart Home on (John, 2026-09-29) — not that anything is
 * connected yet; v1 still only discovers.
 */
internal fun buildSmartHomeCard(prefs: SmartHomePreferences): ControlCenterCard {
    if (!prefs.enabled) return ControlCenterCard("smart-home", "Smart Home", CardStatus.OFF, "Off", "open-smart-home")
    return ControlCenterCard("smart-home", "Smart Home", CardStatus.ON,
        smartHomeSummary(prefs.lastScan.filter { it.isPrimary }.map { it.kind }), "open-smart-home")
}

/** "2 cameras · 5 lights & switches · 1 other" over the MAIN-list devices only (routers, TVs etc. are not counted). */
internal fun smartHomeSummary(kinds: List<DeviceKind>): String {
    if (kinds.isEmpty()) return "No devices found yet"
    val cams = kinds.count { it == DeviceKind.CAMERA }
    val lights = kinds.count { it == DeviceKind.LIGHT_SWITCH }
    val other = kinds.size - cams - lights
    return listOfNotNull(
        cams.takeIf { it > 0 }?.let { "$it camera${if (it == 1) "" else "s"}" },
        lights.takeIf { it > 0 }?.let { "$it light${if (it == 1) "" else "s"} & switch${if (it == 1) "" else "es"}" },
        other.takeIf { it > 0 }?.let { "$it other" },
    ).joinToString(" · ")
}
