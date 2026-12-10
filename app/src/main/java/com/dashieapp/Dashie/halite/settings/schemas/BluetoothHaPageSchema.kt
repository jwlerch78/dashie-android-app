package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.bluetooth.BluetoothHaDevices
import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.settings.schema.SubScreenSchema

/**
 * Bluetooth for Home Assistant (Smart Home P9): a sub-screen of Connections & Battery, plus one detail screen per HA
 * device the tablet has heard. Mockup: Control Center canvas, "Bluetooth" board
 * (`.reference/mockups/20261003_smart_home/control-center-canvas/`).
 *
 * What it shows (John, 10-04, after using the first version): HA's OWN devices this tablet hears, in HA's names, and
 * whether HA uses this tablet for each; everything else is one count. The page asks for the permission when it opens
 * (if the switch is on), and refreshes while open, so the status follows the scanner without leaving the page.
 * Layout (John, 10-06): two cards, no sublabels or footers; the "Other devices nearby" list is a snapshot + Refresh.
 *
 * Connections (graduated from the spike, John 10-07): "Let HA connect to devices", DEFAULT OFF, lets HA control devices through this tablet.
 * Keys and callbacks: BluetoothHaSettingsWiring. Device data: BluetoothHaDevices.
 */
object BluetoothHaPageSchema {

    const val SUB_SCREEN_ID = "connections-bluetooth"
    private const val DEVICE_PREFIX = "connections-bluetooth-device:"
    private const val OTHERS_ID = "connections-bluetooth-others"
    private const val MAX_OTHERS = 50
    private const val REFRESH_MS = 2_000L
    private val enabled = Condition.IsTrue("bleHa.enabled")

    /** The page and its device screens. [devices]: every HA device heard (any age); [others]: the rest, recent;
     *  [snapshot]: the "Other devices nearby" list as last taken, and when (held still until Refresh, John 10-06). */
    fun subScreens(
        devices: List<BluetoothHaDevices.Device>,
        others: List<BluetoothHaDevices.Other>,
        snapshot: Pair<List<BluetoothHaDevices.Other>, String>? = null,
    ): Map<String, SubScreenSchema> =
        mapOf(SUB_SCREEN_ID to page(devices.filter { it.heardAgoMs <= BluetoothHaDevices.RECENT_MS }, others.size),
            OTHERS_ID to othersScreen(snapshot?.first ?: others, snapshot?.second)) +
            devices.associate { DEVICE_PREFIX + it.address to detail(it) }

    // Two cards, no sublabels or footers (John, 10-06: "too spread out and verbose"): the switch with its status, then
    // HA's devices with the count of everything else. Signal and last heard live on each device's own screen.
    private fun page(helping: List<BluetoothHaDevices.Device>, others: Int) = SubScreenSchema(
        title = "Bluetooth for Home Assistant",
        parent = "connections",
        refreshEveryMs = REFRESH_MS,
        onShown = "bleHaPageShown",
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Toggle(id = "ble_ha_enabled", label = "Bluetooth for Home Assistant",
                        settingKey = "bleHa.enabled", onChanged = "bleHaEnabledChanged"),
                    SchemaItem.Info(id = "ble_ha_status", label = "Status", valueKey = "bleHa.statusDisplay",
                        valueColorKey = "bleHa.statusColor", visibleWhen = enabled),
                    // Connections: HA connects to devices through this tablet; its state joins the status line.
                    SchemaItem.Toggle(id = "ble_ha_connect", label = "Let HA connect to devices",
                        settingKey = "bleHa.connectEnabled", onChanged = "bleHaConnectChanged", visibleWhen = enabled),
                    // Android 14+, sideload/staging builds only: "Allow all the time" location so it works after a
                    // restart or an update without anyone opening Dashie (John, 10-06). bleHa.restartState: offer|on|na.
                    SchemaItem.Action(id = "ble_ha_after_restart", label = "Allow it to work after a restart",
                        action = "bleHaAllowAfterRestart",
                        visibleWhen = Condition.And(listOf(enabled, Condition.Equals("bleHa.restartState", "offer")))),
                    SchemaItem.Info(id = "ble_ha_after_restart_on", label = "Works after restart", staticValue = "On",
                        visibleWhen = Condition.And(listOf(enabled, Condition.Equals("bleHa.restartState", "on")))),
                    SchemaItem.Action(id = "ble_ha_app_settings", label = "Open Android settings to allow it",
                        action = "bleHaOpenAppSettings", visibleWhen = Condition.IsTrue("bleHa.needsSystemSettings")),
                )
            ),
            SettingsSection(
                header = "Bluetooth Devices",
                visibleWhen = enabled,
                items = helping.map { d ->
                    SchemaItem.Navigation(
                        id = "ble_ha_dev_${d.address}",
                        label = d.name,
                        displayValue = if (d.via == BluetoothHaDevices.Via.UNKNOWN) null else BluetoothHaDevices.viaLabel(d.via),
                        navigateTo = DEVICE_PREFIX + d.address
                    )
                }.ifEmpty { listOf(SchemaItem.Info(id = "ble_ha_none", label = "None heard yet")) } + listOf(
                    SchemaItem.Navigation(id = "ble_ha_others", label = "Other devices nearby",
                        displayValue = "$others", navigateTo = OTHERS_ID)
                )
            ),
        )
    )

    /** What else the tablet hears, strongest first, as of [takenAt]: a snapshot, so rows don't reorder under the
     *  reader (John, 10-06: "constantly shuffling"); Refresh takes a new one (bleHaOthersShown / bleHaOthersRefresh). */
    private fun othersScreen(others: List<BluetoothHaDevices.Other>, takenAt: String?) = SubScreenSchema(
        title = "Other devices nearby",
        parent = SUB_SCREEN_ID,
        onShown = "bleHaOthersShown",
        sections = listOf(
            SettingsSection(
                header = takenAt?.let { "Updated $it" },
                footer = if (others.size > MAX_OTHERS) "Showing the $MAX_OTHERS strongest of ${others.size}." else null,
                items = listOf<SchemaItem>(SchemaItem.Action(id = "ble_others_refresh", label = "Refresh",
                    action = "bleHaOthersRefresh")) +
                    others.take(MAX_OTHERS).map { o ->
                        SchemaItem.Info(id = "ble_other_${o.address}", label = o.label,
                            staticValue = BluetoothHaDevices.signalLabel(o.rssi))
                    }.ifEmpty { listOf(SchemaItem.Info(id = "ble_other_none", label = "Nothing else heard")) }
            )
        )
    )

    private fun detail(d: BluetoothHaDevices.Device) = SubScreenSchema(
        title = d.name,
        parent = SUB_SCREEN_ID,
        refreshEveryMs = REFRESH_MS,
        sections = listOf(
            SettingsSection(
                items = listOf(
                    SchemaItem.Info(id = "ble_dev_signal", label = "Signal",
                        staticValue = "${BluetoothHaDevices.signalLabel(d.rssi)} (${d.rssi} dBm)"),
                    SchemaItem.Info(id = "ble_dev_heard", label = "Last heard", staticValue = BluetoothHaDevices.agoLabel(d.heardAgoMs)),
                    SchemaItem.Info(id = "ble_dev_via", label = "Home Assistant is using", staticValue = BluetoothHaDevices.viaLabel(d.via)),
                    SchemaItem.Info(id = "ble_dev_address", label = "Bluetooth address", staticValue = d.address),
                )
            )
        )
    )
}
