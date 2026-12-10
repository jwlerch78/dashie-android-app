package com.dashieapp.Dashie.halite.smarthome

import com.dashieapp.Dashie.halite.smarthome.tplink.KasaXor
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceClassifier
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.OnvifProbe
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.SsdpProbe
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.TplinkProbe
import com.dashieapp.Dashie.halite.smarthome.household.HomeDeviceRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * The household device list (build plan P1). Contract row 169: the row shape is read here AND by the server's
 * smart-home.test.ts from one fixture, byte-identical in both repos (dashieapp_staging
 * tools/smart-home-fixtures/home-device-record.json), so a field renamed on either side goes red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeDeviceRecordTest {

    /** Same constant as smart-home.test.ts. Re-copy the file rather than "fixing" this. */
    private val fixtureSha256 = "4e670bca47913eeadcb4209ef61124dec1245bd5b715dd4a078ead1002544a17"

    private fun fixture(): JSONObject {
        val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/home-device-record.json")!!.readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("home-device-record.json differs from dashieapp_staging's copy", fixtureSha256, hash)
        return JSONObject(String(bytes))
    }

    /** Key-order-free form of a JSON value (Android's org.json has no `similar`). */
    private fun canon(v: Any?): Any? = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().associateWith { canon(v.get(it)) }
        is org.json.JSONArray -> (0 until v.length()).map { canon(v.get(it)) }
        else -> v
    }

    @Test fun the_shared_record_reads_and_writes_back_unchanged_with_its_key() {
        val fx = fixture()
        val d = SmartHomePreferences.fromJson(fx.getJSONObject("record"))
        assertEquals(canon(fx.getJSONObject("record")), canon(SmartHomePreferences.toJson(d)))
        assertEquals(fx.getString("device_key"), HomeDeviceRecord.key(d))
        assertEquals(canon(fx), canon(HomeDeviceRecord.toRow(d)))
    }

    @Test fun each_protocol_gives_its_own_id_so_a_moved_ip_is_the_same_device() {
        val onvif = OnvifProbe.parseProbeMatch("192.168.86.245", """<d:ProbeMatches><d:ProbeMatch><w:EndpointReference>
            <w:Address>urn:uuid:3FA1C2DE-0000-4C12-9A55-C120C120C120</w:Address></w:EndpointReference>
            <d:Scopes>onvif://www.onvif.org/name/C120 onvif://www.onvif.org/hardware/C120</d:Scopes></d:ProbeMatch></d:ProbeMatches>""")!!
        assertEquals("3fa1c2de-0000-4c12-9a55-c120c120c120", DeviceClassifier.classify(onvif).stableId)

        val sysinfo = """{"system":{"get_sysinfo":{"alias":"Porch","model":"HS105(US)","type":"IOT.SMARTPLUGSWITCH","mac":"50:C7:BF:AA:BB:CC"}}}"""
        val plug = TplinkProbe.parseLegacy("192.168.86.29", KasaXor.encrypt(sysinfo.toByteArray()))!!
        assertEquals("50c7bfaabbcc", DeviceClassifier.classify(plug).stableId)

        val upnp = SsdpProbe.parseResponse("192.168.86.54", "HTTP/1.1 200 OK\r\nSERVER: x\r\nUSN: uuid:ABCD-1234::upnp:rootdevice\r\n\r\n")!!
        assertEquals("abcd-1234", DeviceClassifier.classify(upnp).stableId)

        val moved = DeviceClassifier.classify(plug).copy(ip = "192.168.86.77")
        assertEquals(HomeDeviceRecord.key(DeviceClassifier.classify(plug)), HomeDeviceRecord.key(moved))
    }

    @Test fun a_device_with_no_id_falls_back_to_brand_and_ip() {
        val d = DiscoveredDevice("192.168.86.20", "Fire TV", "Amazon Fire TV", null, DeviceKind.MEDIA, null, setOf("mdns"), LocalAccess.UNKNOWN)
        assertEquals("ip:Amazon Fire TV|192.168.86.20", HomeDeviceRecord.key(d))
    }

    @Test fun this_tablet_wins_and_other_tablets_add_what_it_did_not_see() {
        val mine = SmartHomePreferences.fromJson(fixture().getJSONObject("record"))
        val theirsSame = mine.copy(name = "Stale name from the other tablet")
        val theirsOnly = mine.copy(ip = "192.168.86.50", stableId = "other-camera", name = "Garage C120")
        val merged = HomeDeviceRecord.merge(listOf(mine), listOf(theirsSame, theirsOnly))
        assertEquals(listOf("TP-Link Tapo C120", "Garage C120"), merged.map { it.name })
    }

    @Test fun a_row_not_seen_for_a_week_says_so() {
        val row = fixture().put("not_seen_recently", true)
        assertEquals(HomeDeviceRecord.NOT_SEEN_RECENTLY, HomeDeviceRecord.fromRow(row).details[HomeDeviceRecord.LAST_SEEN])
    }
}
