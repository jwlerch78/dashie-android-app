package com.dashieapp.Dashie.halite.smarthome.ha

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.SmartHomePageEvents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Structure E (HC 11-12, O-approved): the widget's 10 s read sends ONE command (get_states) while HA's registries are kept,
 * and the registries come back on age, wake, a new HA connection, another HA address, and EVERY tap. Each leg counts what
 * reached the fake HA, never what TabletHa says it did. Plus the no-credentials DROP: once, then a count on recovery.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TabletHaRegistriesTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val originalClient = TabletHa.client
    private val originalCreds = TabletHa.credentials
    private val sent = mutableListOf<String>()
    private var clock = 1_000_000L
    private var base: String? = "http://192.168.50.10:8123"

    private val fakeHa = HaSocket { _, _, commands ->
        commands.map { c ->
            val type = c.getString("type"); sent += type
            when (type) {
                "config/area_registry/list" -> JSONArray().put(JSONObject().put("area_id", "kitchen").put("name", "Kitchen"))
                "config/device_registry/list" -> JSONArray()
                "config/entity_registry/list" -> JSONArray().put(JSONObject().put("id", "r1").put("entity_id", "light.k")
                    .put("disabled_by", JSONObject.NULL).put("hidden_by", JSONObject.NULL).put("area_id", "kitchen"))
                "get_states" -> JSONArray().put(JSONObject().put("entity_id", "light.k").put("state", "on").put("attributes", JSONObject()))
                else -> error("unexpected $type")
            }
        }
    }

    private fun registryReads() = sent.count { it == "config/entity_registry/list" }
    private fun stateReads() = sent.count { it == "get_states" }
    /** The widget's call: JsBridgeSmartHomeDelegate.haInventory → inventory(force = true). */
    private fun tick() = TabletHa.inventory(ctx, force = true)

    @Before fun up() {
        TabletHa.resetForTest()
        TabletHa.now = { clock }
        TabletHa.client = HaClient(fakeHa, settleMs = listOf(0))
        TabletHa.credentials = { b -> base?.let { it to "token" } }
    }

    @After fun down() {
        TabletHa.client = originalClient; TabletHa.credentials = originalCreds
        TabletHa.resetForTest()
    }

    @Test fun the_tick_reads_states_only_while_the_registries_are_kept_and_the_join_still_holds() {
        val first = tick()
        repeat(29) { clock += 10_000; tick() }
        assertEquals("registries once in 30 ticks (~5 min): $sent", 1, registryReads())
        assertEquals(30, stateReads())
        val later = tick()
        assertTrue(first.ok && later.ok)
        // The kept registries still name the area: a states-only read must not lose it.
        assertEquals(listOf("Kitchen"), later.areas.map { it.name })
        assertEquals("kitchen", later.entities.single().areaId)
    }

    @Test fun registries_come_back_when_five_minutes_old() {
        tick(); clock += TabletHa.REGISTRY_MS; tick()
        assertEquals(2, registryReads())
    }

    @Test fun waking_the_tablet_forgets_the_registries() {
        tick()
        SmartHomePageEvents.screensaver(true); SmartHomePageEvents.screensaver(false)
        clock += 10_000; tick()
        assertEquals(2, registryReads())
    }

    @Test fun a_new_or_cleared_ha_connection_forgets_them() {
        tick()
        HaLink(ctx).store("http://192.168.50.10:8123", "a", "r", 1800)
        clock += 10_000; tick()
        assertEquals(2, registryReads())
        HaLink(ctx).clear("test")
        clock += 10_000; tick()
        assertEquals(3, registryReads())
    }

    @Test fun another_ha_address_never_reuses_the_kept_registries() {
        tick(); base = "http://192.168.50.99:8123"; clock += 10_000; tick()
        assertEquals(2, registryReads())
    }

    /** The same-HA check before a tap: the KDoc's "never switched on a stale reading of the registry" still holds. */
    @Test fun a_tap_always_reads_the_registries() {
        tick(); clock += 10_000
        TabletHa.inventory(ctx, force = true, fullRegistry = true)
        assertEquals(2, registryReads())
    }

    @Test fun no_credentials_drops_once_and_the_recovery_carries_the_count() {
        ShadowLog.clear()
        base = null
        repeat(5) { clock += 10_000; tick() }
        val warns = ShadowLog.getLogs().filter { it.msg.startsWith("DROP: SMARTHOME_HA_INVENTORY no HA credentials") }
        assertEquals("the DROP line itself is logged ONCE in 5 ticks", 1, warns.size)
        val drop = TabletHa.noCredentialsDrop
        assertTrue(drop.isFiring)
        assertEquals("4 repeats unlogged after the first", 4, drop.suppressedCount)
        base = "http://192.168.50.10:8123"; clock += 10_000; tick()
        assertFalse("credentials back: the DROP closed", drop.isFiring)
        assertTrue("the recovery line carries the count", ShadowLog.getLogs().any { it.msg.startsWith("SMARTHOME_HA_INVENTORY credentials present again (suppressed=4 ") })
        assertEquals(0, drop.suppressedCount)
    }
}
