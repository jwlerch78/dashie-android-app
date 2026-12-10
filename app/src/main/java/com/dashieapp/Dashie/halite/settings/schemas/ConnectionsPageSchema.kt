package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.halite.bluetooth.BluetoothHaDevices
import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * Connections & Battery (Smart Home P9): the Control Center's Battery Charging card becomes this hub, holding
 * Bluetooth for Home Assistant, MQTT (moved here from Advanced) and smart charging.
 * Mockup: Control Center canvas, "Hub" board. Name: John, 2026-10-03 ("connections and battery"; the mockup said "Connections & Power").
 *
 * MQTT and smart charging keep their own pages; this hub only links to them (`ext:` targets, handled in
 * SettingsFragmentFactory.createConnectionsFragment).
 */
object ConnectionsPageSchema {

    private val hasBattery = Condition.IsTrue("device.hasBattery")

    /** [bleDevices]/[bleOthers]: the Bluetooth page's live lists; [bleOthersSnapshot]: its held "nearby" list
     *  (BluetoothHaSettingsWiring.connectionsSchema). */
    fun create(
        bleDevices: List<BluetoothHaDevices.Device> = emptyList(),
        bleOthers: List<BluetoothHaDevices.Other> = emptyList(),
        bleOthersSnapshot: Pair<List<BluetoothHaDevices.Other>, String>? = null,
    ) = SettingsPageSchema(
        id = "connections",
        title = "Connections & Battery",
        // One card, no headers or footers (John, 10-06): each section held a single row under a sentence restating it.
        sections = listOf(
            SettingsSection(
                items = listOfNotNull(
                    // 🔴 PLAY-ONLY: absent when BLUETOOTH_HA_ENABLED is false (the `prod` flavor).
                    // John, 2026-10-12: keep the Bluetooth permissions out of the Play build until
                    // he has made the Foreground Service declaration video. src/prod/AndroidManifest.xml
                    // removes the service and its FGS permissions, so on Play this page could not
                    // work — and the switch on it would raise SecurityException, not degrade.
                    // ⚠️ listOfNotNull, NOT a visibleWhen Condition: Condition reads a SETTINGS key,
                    // which is run-time state a device can carry; this is a compile-time constant and
                    // must not be expressible as something a pref could flip back on.
                    SchemaItem.Navigation(
                        id = "connections_bluetooth",
                        label = "Bluetooth for Home Assistant",
                        navigateTo = BluetoothHaPageSchema.SUB_SCREEN_ID,
                        displayValueKey = "bleHa.hubDisplay"
                    ).takeIf { BuildConfig.BLUETOOTH_HA_ENABLED },
                    SchemaItem.Navigation(
                        id = "connections_mqtt",
                        label = "MQTT",
                        navigateTo = "ext:mqtt",
                        displayValueKey = "advanced.mqttStatusDisplay",
                        // Same gate the row had on Advanced: MQTT discovery needs an HA broker.
                        visibleWhen = Condition.IsTrue("home_assistant.enabled")
                    ),
                    SchemaItem.Navigation(
                        id = "connections_battery",
                        label = "Smart charging",
                        navigateTo = "ext:battery_charging",
                        displayValueKey = "power.statusDisplay",
                        visibleWhen = hasBattery
                    ),
                )
            ),
        ),
        // Gated with the row above: hiding the row alone would leave the sub-screen registered and
        // reachable by id (deep link, a stale navigateTo), which is the kind of back door that
        // outlives the reason for the gate.
        subScreens = if (BuildConfig.BLUETOOTH_HA_ENABLED)
            BluetoothHaPageSchema.subScreens(bleDevices, bleOthers, bleOthersSnapshot)
        else emptyMap()   // subScreens is a Map<String, SubScreenSchema>, not a List
    )
}
