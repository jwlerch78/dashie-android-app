package com.dashieapp.Dashie.halite.smarthome.ha

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.HaRef
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T3's two gates, each OBSERVED as "nothing sent" (no call_service reached the fake HA), beside the control that
 * sends: connection mode off; a row whose registry id is not in THIS tablet's HA (same entity_id, other install).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TabletHaTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val conn = ConnectionPreferences(ctx)
    private val originalClient = TabletHa.client
    private val originalCreds = TabletHa.credentials
    private val originalHousehold = TabletHa.household
    private val originalKid = TabletHa.isKidTablet
    private val originalPull = TabletHa.pullHousehold
    private var pulls = 0
    /** What the household list becomes after a pull (null = the pull fails). */
    private var afterPull: List<DiscoveredDevice>? = null
    private var cache: List<DiscoveredDevice> = emptyList()
    private var kid = false
    private var doorOpen = false
    private val DOOR_ID = "d00rd00rd00rd00rd00rd00rd00rd00r"
    private val sent = mutableListOf<String>()
    private var lightOn = false

    private val MY_ID = "0a1b2c3d4e5f40718293a4b5c6d7e8f9"
    private fun row(registryId: String = MY_ID, entityId: String = "light.dining") = DiscoveredDevice(
        ip = "", name = "Dining", brand = "Zooz", model = null, kind = DeviceKind.LIGHT_SWITCH, haDomain = "light",
        protocols = setOf("home-assistant"), access = LocalAccess.HOME_ASSISTANT, stableId = registryId, ha = HaRef(entityId),
    )

    /** This tablet's HA: one light, registry id [MY_ID]. Turns on when told to. */
    private val fakeHa = HaSocket { _, _, commands ->
        commands.map { c ->
            val type = c.getString("type"); sent += type
            when (type) {
                "config/area_registry/list", "config/device_registry/list" -> JSONArray()
                "config/entity_registry/list" -> JSONArray().put(JSONObject().put("id", MY_ID).put("entity_id", "light.dining")
                    .put("disabled_by", JSONObject.NULL).put("hidden_by", JSONObject.NULL))
                    .put(JSONObject().put("id", DOOR_ID).put("entity_id", "cover.garage_door").put("disabled_by", JSONObject.NULL).put("hidden_by", JSONObject.NULL))
                "get_states" -> JSONArray().put(JSONObject().put("entity_id", "light.dining").put("state", if (lightOn) "on" else "off").put("attributes", JSONObject()))
                    .put(JSONObject().put("entity_id", "cover.garage_door").put("state", if (doorOpen) "opening" else "closed").put("attributes", JSONObject()))
                "call_service" -> {
                    when (c.getString("service")) { "open_cover" -> doorOpen = true; "turn_on" -> lightOn = true; "turn_off" -> lightOn = false }
                    JSONObject.NULL
                }
                else -> error("unexpected $type")
            }
        }
    }

    /** Connection mode = an HA LINK with full HA off (HC 11-12: the full-HA toggle is retired; a link is the only way). */
    @Before fun up() {
        TabletHa.resetForTest()
        conn.haEnabled = false
        HaLink(ctx).store("http://192.168.50.10:8123", "a", "r", 1800)
        TabletHa.client = HaClient(fakeHa, settleMs = listOf(0))
        TabletHa.credentials = { "http://192.168.50.10:8123" to "token" }
        TabletHa.isKidTablet = { kid }
        // Never the network: a pull replaces the cache with [afterPull].
        TabletHa.pullHousehold = { pulls++; afterPull?.let { cache = it; true } ?: false }
    }

    @After fun down() {
        TabletHa.client = originalClient; TabletHa.credentials = originalCreds; TabletHa.household = originalHousehold
        TabletHa.isKidTablet = originalKid; TabletHa.pullHousehold = originalPull
        HaLink(ctx).clear("test")
        TabletHa.resetForTest()
    }

    /** HC 11-11 Part B: a tablet with full HA OFF and an HA connection made from Smart Home controls its HA rows. */
    @Test fun a_linked_tablet_with_full_ha_off_controls_this_has_rows() {
        conn.haEnabled = false
        HaLink(ctx).store("http://192.168.50.10:8123/lovelace", "a", "r", 1800)
        assertTrue(TabletHa.connectionMode(ctx))
        val r = TabletHa.perform(ctx, row(), "relay", true)
        assertTrue("expected ok, got $r", r.ok)
        assertTrue("call_service" in sent)
    }

    @Test fun no_full_ha_and_no_link_is_still_no_ha_nothing_sent() {
        conn.haEnabled = false; HaLink(ctx).clear("test")
        assertEquals("no_ha", TabletHa.perform(ctx, row(), "relay", true).reason)
        assertTrue(sent.isEmpty())
    }

    @Test fun control_in_connection_mode_a_row_from_this_ha_is_switched_and_confirmed() {
        val r = TabletHa.perform(ctx, row(), "relay", true)
        assertTrue("expected ok, got $r", r.ok)
        assertEquals(true, r.state?.on)
        assertTrue("call_service sent", "call_service" in sent)
    }

    /** HC 11-13 (John: Smart Home and the HA dashboard independent): a FULL-HA tablet controls this HA's rows. Kingtop Pool 2. */
    @Test fun a_full_ha_tablet_controls_this_has_rows() {
        conn.haEnabled = true; conn.haUrl = "http://192.168.50.10:8123"
        assertTrue(TabletHa.connectionMode(ctx))
        val r = TabletHa.perform(ctx, row(), "relay", true)
        assertTrue("expected ok, got $r", r.ok)
        assertTrue("call_service" in sent)
    }

    /** ...and the household gate still holds for it: an entity nobody chose is refused, nothing sent. */
    @Test fun a_full_ha_tablet_still_refuses_an_entity_the_household_did_not_choose() {
        conn.haEnabled = true; conn.haUrl = "http://192.168.50.10:8123"
        val r = TabletHa.performEntity(ctx, "lock.front_door", "relay", true)
        assertEquals("not_household", r.reason)
        assertTrue("nothing at all may reach HA: $sent", sent.isEmpty())
    }

    /** ...and a full-HA KID tablet is still refused at action time (the kid gate runs first, whatever the source). */
    @Test fun a_full_ha_kid_tablet_is_still_refused() {
        conn.haEnabled = true; conn.haUrl = "http://192.168.50.10:8123"; kid = true
        val r = TabletHa.perform(ctx, row(), "relay", true)
        assertEquals("kid_tablet", r.reason)
        assertTrue("nothing at all may reach HA: $sent", sent.isEmpty())
    }

    @Test fun a_row_from_another_home_assistant_is_not_switched_even_with_the_same_entity_id() {
        val r = TabletHa.perform(ctx, row(registryId = "99999999999999999999999999999999"), "relay", true)
        assertEquals("not_this_ha", r.reason)
        assertTrue("no call_service: $sent", "call_service" !in sent)
        assertEquals(false, lightOn)
    }

    @Test fun a_matching_registry_id_with_a_different_entity_id_is_not_switched() {
        val r = TabletHa.perform(ctx, row(entityId = "light.kitchen"), "relay", true)
        assertEquals("not_this_ha", r.reason)
        assertTrue("call_service" !in sent)
    }

    // ── the widget's path: it names only an entity_id ──
    @Test fun control_an_entity_the_household_chose_is_switched() {
        TabletHa.household = { listOf(row()) }
        assertTrue(TabletHa.performEntity(ctx, "light.dining", "relay", true).ok)
        assertEquals(true, lightOn)
    }

    @Test fun an_entity_nobody_chose_is_refused_as_not_household_even_though_this_ha_has_it() {
        TabletHa.household = { cache }; cache = emptyList(); afterPull = emptyList()
        assertEquals("not_household", TabletHa.performEntity(ctx, "light.dining", "relay", true).reason)
        assertEquals("a miss pulls exactly once", 1, pulls)
        assertTrue("nothing at all may reach HA: $sent", sent.isEmpty())
    }

    /** 🔴 THE Fire 10-14 leg: the tablet never pulled the list, the household DID choose the light. Red on vc395's code. */
    @Test fun an_empty_cache_still_switches_a_row_the_household_chose() {
        TabletHa.household = { cache }; cache = emptyList(); afterPull = listOf(row())
        val r = TabletHa.performEntity(ctx, "light.dining", "relay", true)
        assertTrue("refused ${r.reason}: the never-pulled list blocked a chosen device", r.ok)
        assertTrue(lightOn); assertEquals(1, pulls)
    }

    @Test fun a_failed_pull_is_not_household_and_sends_nothing() {
        TabletHa.household = { cache }; cache = emptyList(); afterPull = null
        assertEquals("not_household", TabletHa.performEntity(ctx, "light.dining", "relay", true).reason)
        assertTrue("nothing at all may reach HA: $sent", sent.isEmpty())
    }

    @Test fun a_hit_in_the_cache_does_not_pull() {
        TabletHa.household = { listOf(row()) }
        assertTrue(TabletHa.performEntity(ctx, "light.dining", "relay", true).ok)
        assertEquals(0, pulls)
    }

    @Test fun a_household_row_from_another_ha_with_the_same_entity_is_refused() {
        TabletHa.household = { listOf(row(registryId = "99999999999999999999999999999999")) }
        assertEquals("not_this_ha", TabletHa.performEntity(ctx, "light.dining", "relay", true).reason)
        assertTrue("call_service" !in sent)
    }

    // ── 🔴 the kid tablet, at ACTION time (U 10-14: proximity is the only control on the garage) ──
    private fun door() = row(registryId = DOOR_ID, entityId = "cover.garage_door").copy(kind = DeviceKind.GARAGE_LOCK, haDomain = "cover")

    @Test fun control_a_non_kid_tablet_in_connection_mode_opens_the_garage() {
        TabletHa.household = { listOf(door()) }
        assertTrue(TabletHa.performEntity(ctx, "cover.garage_door", "cover_open", null).ok)
        assertTrue(doorOpen)
    }

    @Test fun a_kid_tablet_cannot_open_the_garage_by_the_widget_path_nothing_sent() {
        kid = true
        TabletHa.household = { listOf(door()) }
        assertEquals("kid_tablet", TabletHa.performEntity(ctx, "cover.garage_door", "cover_open", null).reason)
        assertTrue("nothing at all may reach HA: $sent", sent.isEmpty())
        assertEquals(false, doorOpen)
    }

    @Test fun a_kid_tablet_cannot_open_the_garage_by_the_detail_page_path_nothing_sent() {
        kid = true
        assertEquals("kid_tablet", TabletHa.perform(ctx, door(), "cover_open", null).reason)
        assertTrue(sent.isEmpty())
        assertEquals(false, doorOpen)
    }

    @Test fun no_home_assistant_on_the_tablet_sends_nothing() {
        conn.haEnabled = false; HaLink(ctx).clear("test")
        assertEquals("no_ha", TabletHa.perform(ctx, row(), "relay", true).reason)
        assertTrue(sent.isEmpty())
    }
}
