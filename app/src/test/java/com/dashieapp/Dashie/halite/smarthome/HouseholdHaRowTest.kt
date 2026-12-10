package com.dashieapp.Dashie.halite.smarthome

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import com.dashieapp.Dashie.halite.smarthome.household.HomeDeviceRecord
import com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.security.MessageDigest

/**
 * A device from Home Assistant in the household list (HC-HANDOFF-20261011_IPHONE_HA_CONNECTION). Before T2 (10-14) a
 * tablet SKIPPED it with a DROP WARN (O condition 4, still what an older build does); since T2 it reads it. Fed the
 * REAL shipped shape (dashieapp_staging tools/smart-home-fixtures/home-device-record-ha.json, byte-identical here):
 * NO `ip` and `access: HOME_ASSISTANT`. A malformed HA row still fails inside HouseholdSync.cached's per-row catch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HouseholdHaRowTest {

    /** Same constant as smart-home.test.ts. Re-copy the file rather than "fixing" this. */
    private val haFixtureSha256 = "afd7b261e00232bdfbe3dcbb58c5ceebf488927f5157c5bf61b13369c204fec1"

    private fun resource(name: String): ByteArray = javaClass.classLoader!!.getResourceAsStream("smart-home/$name")!!.readBytes()

    private fun haRow(): JSONObject {
        val bytes = resource("home-device-record-ha.json")
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("home-device-record-ha.json differs from dashieapp_staging's copy", haFixtureSha256, hash)
        return JSONObject(String(bytes))
    }

    private fun seed(vararg rows: JSONObject): Context {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        // "rows_json" is HouseholdSync's cache key (KEY_JSON): what a pull leaves for cached() to read.
        ctx.getSharedPreferences(HouseholdSync.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("rows_json", JSONArray(rows.toList()).toString()).commit()
        return ctx
    }

    private fun scannedRow() = JSONObject(String(resource("home-device-record.json")))

    @Test fun the_fixture_is_the_shipped_shape_no_ip_and_the_new_access() {
        val r = haRow().getJSONObject("record")
        assertFalse("the HA record must NOT carry ip, or this test proves the wrong thing", r.has("ip"))
        assertEquals("HOME_ASSISTANT", r.getString("access"))
    }

    /** T2 (10-14): this tablet READS the row. An older tablet still skips it, which is what O's condition 4 required. */
    @Test fun the_ha_row_is_read_as_a_home_assistant_device_beside_the_rest() {
        ShadowLog.clear()
        val devices = HouseholdSync.cached(seed(scannedRow(), haRow()))
        assertEquals(listOf("TP-Link Tapo C120", "Dining chandelier"), devices.map { it.name })
        val ha = devices[1]
        assertEquals(LocalAccess.HOME_ASSISTANT, ha.access)
        assertEquals(DeviceKind.LIGHT_SWITCH, ha.kind)
        assertEquals("light.dining_chandelier", ha.ha?.entityId)
        assertEquals("dining_room", ha.ha?.areaId)
        assertEquals("", ha.ip)
        assertEquals("the iPhone's own device_key", haRow().getString("device_key"), HomeDeviceRecord.key(ha))
        assertTrue(ShadowLog.getLogsForTag("SmartHomeScan").none { it.msg.startsWith("DROP") })
    }

    @Test fun an_ha_row_missing_its_entity_or_registry_id_is_skipped_loudly_and_the_rest_kept() {
        for (strip in listOf("ha", "stableId")) {
            ShadowLog.clear()
            val bad = haRow().also { it.getJSONObject("record").remove(strip) }
            assertEquals("strip=$strip", listOf("TP-Link Tapo C120"), HouseholdSync.cached(seed(scannedRow(), bad)).map { it.name })
            assertTrue("strip=$strip", ShadowLog.getLogsForTag("SmartHomeScan").any { it.msg.startsWith("DROP: household row 1 unreadable") })
        }
    }

    @Test fun an_ha_device_survives_the_tablets_own_json_round_trip() {
        val d = HouseholdSync.cached(seed(haRow())).single()
        assertEquals(d, SmartHomePreferences.fromJson(SmartHomePreferences.toJson(d)))
    }

    @Test fun control_a_list_without_the_ha_row_drops_nothing() {
        ShadowLog.clear()
        assertEquals(1, HouseholdSync.cached(seed(scannedRow())).size)
        assertTrue(ShadowLog.getLogsForTag("SmartHomeScan").none { it.msg.startsWith("DROP") })
    }
}
