package com.dashieapp.Dashie.halite.smarthome.household

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** HC 11-13, Kingtop: three HS220s listed as "TP-Link HS220(US)" / "Needs your account" while the widget named and switched them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceLabelsTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    // The shape read off the Kingtop's dashie_smart_home_household cache, 11-13.
    private fun hs220(mac: String) = DiscoveredDevice(ip = "192.168.1.40", name = "TP-Link HS220(US)", brand = "TP-Link", model = "HS220(US)",
        kind = DeviceKind.LIGHT_SWITCH, haDomain = null, protocols = setOf("tplink-klap"), access = LocalAccess.NEEDS_ACCOUNT, stableId = mac)

    private fun cache(vararg rows: Pair<String, Any?>) {
        val arr = JSONArray()
        rows.forEach { (key, name) -> arr.put(JSONObject().put("device_key", key).put("record", JSONObject()).put("user_name", name ?: JSONObject.NULL)) }
        ctx.getSharedPreferences(HouseholdSync.PREFS_NAME, Context.MODE_PRIVATE).edit().putString(HouseholdSync.KEY_JSON, arr.toString()).commit()
    }

    @Test fun the_persons_name_wins_over_the_model_name() {
        cache("id:3c6ad23cbd32" to "Kitchen 2", "id:ac84c67fc3d1" to null)
        val names = DeviceLabels.userNames(ctx)
        assertEquals("Kitchen 2", DeviceLabels.name(hs220("3c6ad23cbd32"), names))
        assertEquals("no user_name: the record's own name", "TP-Link HS220(US)", DeviceLabels.name(hs220("ac84c67fc3d1"), names))
        assertEquals("a null user_name is not the string \"null\"", setOf("id:3c6ad23cbd32"), names.keys)
    }

    @Test fun a_tplink_device_reads_signed_in_only_when_this_tablet_holds_the_keys() {
        assertEquals(DeviceLabels.SIGNED_IN, DeviceLabels.status(hs220("x"), tplinkKeys = true))
        assertEquals("Needs your account", DeviceLabels.status(hs220("x"), tplinkKeys = false))
        val other = hs220("y").copy(brand = "Wyze", protocols = setOf("wyze"))
        assertEquals("keys for TP-Link say nothing about another brand", "Needs your account", DeviceLabels.status(other, tplinkKeys = true))
    }
}
