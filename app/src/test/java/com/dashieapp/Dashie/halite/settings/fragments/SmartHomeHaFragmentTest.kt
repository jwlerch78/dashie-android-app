package com.dashieapp.Dashie.halite.settings.fragments

import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.smarthome.ha.HaSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HC 11-12, part C (mock-up board 5): the Home Assistant page's rows, by what this tablet holds. */
class SmartHomeHaFragmentTest {
    private fun items(k: HaSource.Kind, on: Boolean = false, visible: Boolean = true) = SmartHomeHaFragment.items(k, "192.168.86.46", on, visible)
    private fun action(rows: List<SettingsItem>, id: String) = rows.filterIsInstance<SettingsItem.Action>().singleOrNull { it.id == id }

    @Test fun not_connected_offers_a_green_connect_and_no_disconnect() {
        val rows = items(HaSource.Kind.NONE)
        val c = action(rows, SmartHomeHaFragment.CONNECT)!!
        assertTrue("John 11-12: Connect is green", c.isPositive)
        assertFalse(c.isDanger)
        assertEquals(null, action(rows, SmartHomeHaFragment.DISCONNECT))
    }

    @Test fun connected_shows_the_host_and_a_red_disconnect() {
        val rows = items(HaSource.Kind.LINK)
        assertEquals("192.168.86.46", (rows.single { it.id == "status" } as SettingsItem.ValueDisplay).value)
        assertTrue(action(rows, SmartHomeHaFragment.DISCONNECT)!!.isDanger)
        assertEquals(null, action(rows, SmartHomeHaFragment.CONNECT))
    }

    @Test fun a_full_ha_tablet_offers_neither() {
        val rows = items(HaSource.Kind.FULL)
        assertEquals(null, action(rows, SmartHomeHaFragment.CONNECT))
        assertEquals(null, action(rows, SmartHomeHaFragment.DISCONNECT))
    }

    /** The Advanced row moved here: same state, same gate (linked account, not an HA-only plan). */
    @Test fun the_enable_home_assistant_toggle_mirrors_the_pref_and_keeps_the_old_gate() {
        val t = items(HaSource.Kind.NONE, on = true).filterIsInstance<SettingsItem.Toggle>().single()
        assertEquals(SmartHomeHaFragment.TOGGLE_HA, t.id)
        assertEquals("Enable Home Assistant", t.label)
        assertTrue(t.isChecked)
        assertTrue(items(HaSource.Kind.NONE, visible = false).none { it is SettingsItem.Toggle })
    }
}
