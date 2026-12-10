package com.dashieapp.Dashie.halite.settings.fragments

import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import com.dashieapp.Dashie.halite.smarthome.ha.HaSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** HC 11-11: the Connections rows on the tablet's Smart Home page (Kotlin first; the JS Settings gets nothing). */
class SmartHomeConnectionsTest {
    private fun ha(rows: List<SettingsItem>) = rows.single { it.id == SmartHomeConnections.ROW_HA } as SettingsItem.Navigation
    private fun tp(rows: List<SettingsItem>) = rows.single { it.id == SmartHomeConnections.ROW_TPLINK } as SettingsItem.Navigation

    /** HC 11-12 (John: "remove the subtext under Home Assistant … Remove the 'tap to disconnect' subtext too"): no row has one. */
    @Test fun the_home_assistant_row_follows_what_this_tablet_holds_and_carries_no_subtext() {
        assertEquals("Not connected", ha(SmartHomeConnections.rows(false, false, HaSource.Kind.NONE)).value)
        assertEquals("Connected", ha(SmartHomeConnections.rows(false, false, HaSource.Kind.LINK)).value)
        assertEquals("Dashboard", ha(SmartHomeConnections.rows(false, false, HaSource.Kind.FULL)).value)
        for (k in HaSource.Kind.values()) for (held in listOf(true, false)) {
            val rows = SmartHomeConnections.rows(false, held, k)
            assertTrue("no sublabel on any Connections row ($k, $held)", rows.filterIsInstance<SettingsItem.Navigation>().all { it.sublabel == null })
        }
    }

    @Test fun the_tplink_row_says_whether_the_phone_shared_its_sign_in() {
        assertEquals("Shared from your phone", tp(SmartHomeConnections.rows(false, true, HaSource.Kind.NONE)).value)
        assertEquals("Not signed in", tp(SmartHomeConnections.rows(false, false, HaSource.Kind.NONE)).value)
    }

    @Test fun a_kid_tablet_gets_no_connections_rows() {
        assertTrue(SmartHomeConnections.rows(true, true, HaSource.Kind.LINK).isEmpty())
    }

    @Test fun the_address_starts_from_the_home_assistant_the_scan_found() {
        val hub = DiscoveredDevice(ip = "192.168.86.20", name = "Home Assistant", brand = "Home Assistant", model = null,
            kind = DeviceKind.HUB, haDomain = null, protocols = setOf("home-assistant"), access = LocalAccess.LOCAL)
        assertEquals("http://192.168.86.20:8123", SmartHomeConnections.suggestedAddress(listOf(hub)))
        assertEquals("", SmartHomeConnections.suggestedAddress(listOf(hub.copy(brand = "Lutron"))))
    }
}
