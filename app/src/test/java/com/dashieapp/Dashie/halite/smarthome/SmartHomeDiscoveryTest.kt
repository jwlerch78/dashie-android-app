package com.dashieapp.Dashie.halite.smarthome

import com.dashieapp.Dashie.halite.smarthome.tplink.KasaXor
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.AlphaSurfaces
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.HaConfigured
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.controlcenter.CardStatus
import com.dashieapp.Dashie.controlcenter.buildSmartHomeCard
import com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences.Companion.ACCESS_LEVEL_ALPHA
import com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences.Companion.ACCESS_LEVEL_BETA
import com.dashieapp.Dashie.halite.settings.SettingsPageGate
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceClassifier
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.BleDecoders
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.Finding
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.OnvifProbe
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.SsdpProbe
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.TplinkProbe
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Smart Home discovery v1 (HC §17): parsers, classification, merge, and the alpha-AND-no-HA gate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34]) // Robolectric max is 35; the app targets 36 (same pin as the sidebar tests)
class SmartHomeDiscoveryTest {

    // Shape of the real reply from John's Tapo C120 (captured from a Mac, 2026-09-28).
    private val c120Reply = """<SOAP-ENV:Envelope><SOAP-ENV:Body><wsdd:ProbeMatches><wsdd:ProbeMatch>
        <wsdd:Scopes>onvif://www.onvif.org/name/C120 onvif://www.onvif.org/hardware/C120 onvif://www.onvif.org/Profile/Streaming</wsdd:Scopes>
        <wsdd:XAddrs>http://192.168.86.50:2020/onvif/device_service</wsdd:XAddrs></wsdd:ProbeMatch></wsdd:ProbeMatches></SOAP-ENV:Body></SOAP-ENV:Envelope>"""

    @Test fun `ONVIF ProbeMatch from a Tapo C120 becomes a Tapo camera`() {
        val f = OnvifProbe.parseProbeMatch("192.168.86.50", c120Reply)!!
        assertEquals("C120", f.fields["hardware"])
        val d = DeviceClassifier.classify(f)
        assertEquals(DeviceKind.CAMERA, d.kind)
        assertEquals("TP-Link Tapo", d.brand)
        assertEquals("camera", d.haDomain)
        assertTrue(d.protocols.containsAll(setOf("onvif", "rtsp")))
    }

    @Test fun `CONTROL - a non-ProbeMatch reply is not a camera`() {
        assertNull(OnvifProbe.parseProbeMatch("1.2.3.4", "<Envelope><Hello/></Envelope>"))
    }

    @Test fun `TP-Link legacy XOR round-trips and a HS105 is a local switch`() {
        val json = """{"system":{"get_sysinfo":{"alias":"String Lights","model":"HS105(US)","type":"IOT.SMARTPLUGSWITCH"}}}"""
        val wire = KasaXor.encrypt(json.toByteArray())
        assertEquals(json, String(KasaXor.decrypt(wire)))
        val d = DeviceClassifier.classify(TplinkProbe.parseLegacy("192.168.86.29", wire)!!)
        assertEquals("String Lights", d.name)
        assertEquals(DeviceKind.LIGHT_SWITCH, d.kind)
        assertEquals("switch", d.haDomain)
        assertEquals(LocalAccess.LOCAL, d.access)
    }

    @Test fun `TP-Link 20002 KLAP dimmer is a light that needs the account`() {
        val body = """{"result":{"device_model":"HS220(US)","device_type":"SMART.KASASWITCH","mgt_encrypt_schm":{"encrypt_type":"KLAP"}}}"""
        val f = TplinkProbe.parseNew("192.168.86.243", ByteArray(16) + body.toByteArray())!!
        val d = DeviceClassifier.classify(f)
        assertEquals("light", d.haDomain)
        assertEquals(LocalAccess.NEEDS_ACCOUNT, d.access)
        assertEquals("KLAP", d.details["Encryption"])
    }

    @Test fun `CONTROL - garbage on the TP-Link ports parses to nothing`() {
        assertNull(TplinkProbe.parseLegacy("1.2.3.4", byteArrayOf(1, 2, 3)))
        assertNull(TplinkProbe.parseNew("1.2.3.4", ByteArray(20)))
    }

    @Test fun `SSDP 200 is parsed, a non-200 is not`() {
        val ok = SsdpProbe.parseResponse("192.168.86.54", "HTTP/1.1 200 OK\r\nSERVER: Samsung-Linux/4.1, UPnP/1.0\r\nST: upnp:rootdevice\r\n\r\n")
        assertEquals(DeviceKind.MEDIA, DeviceClassifier.classify(ok!!).kind)
        assertNull(SsdpProbe.parseResponse("1.2.3.4", "NOTIFY * HTTP/1.1\r\n\r\n"))
    }

    @Test fun `merge - a real name and brand beat the generic Matter placeholders`() {
        val matter = DeviceClassifier.classify(Finding("10.0.0.9", "mdns", mapOf("type" to "_matter._tcp", "instance" to "ABC-123")))
        val kasa = DeviceClassifier.classify(Finding("10.0.0.9", "tplink-legacy", mapOf("name" to "Kitchen", "model" to "KP125M")))
        val merged = matter.merge(kasa)
        assertEquals("Kitchen", merged.name)
        assertEquals("TP-Link Kasa", merged.brand)
        assertEquals(DeviceKind.LIGHT_SWITCH, merged.kind)
        assertTrue(merged.protocols.containsAll(setOf("mdns:_matter._tcp", "tplink-legacy")))
    }

    /** John 10-13: graduated to BETA. HC 11-13 (John: "let's not hide Smart Home as an option"): a full-HA tablet gets it too. */
    @Test fun `🔴 gate - beta, with or without full HA`() {
        assertTrue(AlphaSurfaces.smartHome(ACCESS_LEVEL_ALPHA, haConfigured = false))
        assertTrue("beta, no HA (graduated 10-13)", AlphaSurfaces.smartHome(ACCESS_LEVEL_BETA, haConfigured = false))
        assertTrue("beta WITH full HA (11-13)", AlphaSurfaces.smartHome(ACCESS_LEVEL_BETA, haConfigured = true))
        assertTrue("alpha WITH full HA (11-13)", AlphaSurfaces.smartHome(ACCESS_LEVEL_ALPHA, haConfigured = true))
        assertFalse("standard tier WITH full HA", AlphaSurfaces.smartHome("standard", haConfigured = true))
        assertFalse("standard tier, no HA", AlphaSurfaces.smartHome("standard", haConfigured = false))
        assertFalse("unsynced", AlphaSurfaces.smartHome("", haConfigured = false))
    }

    @Test fun `🔴 gate from prefs - an HA tablet in the beta cohort has Smart Home, whatever the retired pref says`() {
        val conn = ConnectionPreferences(ApplicationProvider.getApplicationContext())
        conn.haUrl = "http://192.168.86.46:8123"
        assertTrue(AlphaSurfaces.smartHome(ACCESS_LEVEL_BETA, conn))
        conn.haAsSmartHomeConnection = true
        assertTrue("the retired pref changes nothing", AlphaSurfaces.smartHome(ACCESS_LEVEL_BETA, conn))
        conn.haAsSmartHomeConnection = false
        assertFalse("CONTROL: outside the cohort, still closed", AlphaSurfaces.smartHome("standard", conn))
    }

    /**
     * The trap HaConfigured exists for: `haEnabled` DEFAULTS TRUE, so a fresh tablet that never set HA up must still
     * read as NO HA (it gets the page), while a real address flips it to HA (it doesn't).
     */
    @Test fun `🔴 HaConfigured - a fresh tablet is NOT an HA tablet, a real address makes it one`() {
        val conn = ConnectionPreferences(ApplicationProvider.getApplicationContext())
        assertTrue("default haEnabled is true — the trap", conn.haEnabled)
        assertFalse("fresh tablet ⇒ no HA", HaConfigured.of(conn))
        conn.haUrl = "http://192.168.86.46:8123"
        assertTrue("real address ⇒ HA", HaConfigured.of(conn))
        conn.haEnabled = false
        assertFalse("address but HA switched off ⇒ no HA", HaConfigured.of(conn))
    }

    /** HC 11-13: HA state no longer gates Smart Home, so only the cohort decides the deep link. */
    @Test fun `🔴 deep link - the cohort decides, HA or not`() {
        val page = SettingsPageGate.PAGE_SMART_HOME
        assertNull(SettingsPageGate.refusal(page, ACCESS_LEVEL_ALPHA))
        assertNull(SettingsPageGate.refusal(page, ACCESS_LEVEL_ALPHA, haConfigured = false))
        assertNull("an HA tablet opens it too (11-13)", SettingsPageGate.refusal(page, ACCESS_LEVEL_ALPHA, haConfigured = true))
        assertNotNull("CONTROL: standard tier refused", SettingsPageGate.refusal(page, "standard", haConfigured = false))
    }

    private fun freshPrefs() = SmartHomePreferences(ApplicationProvider.getApplicationContext()).also {
        ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences(SmartHomePreferences.PREFS_NAME, 0).edit().clear().commit()
    }

    @Test fun `🔴 card - grey and Off by default, green with a summary once enabled`() {
        val prefs = freshPrefs()
        buildSmartHomeCard(prefs).let { assertEquals(CardStatus.OFF, it.status); assertEquals("Off", it.summary) }
        prefs.lastScan = listOf(
            DeviceClassifier.classify(OnvifProbe.parseProbeMatch("192.168.86.50", c120Reply)!!),
            DeviceClassifier.classify(OnvifProbe.parseProbeMatch("192.168.86.245", c120Reply)!!),
            DeviceClassifier.classify(Finding("192.168.86.29", "tplink-legacy", mapOf("name" to "String Lights", "model" to "HS105(US)"))),
            DeviceClassifier.classify(Finding("192.168.86.1", "ssdp", mapOf("server" to "Router"))),
        )
        prefs.enabled = true
        buildSmartHomeCard(prefs).let {
            assertEquals(CardStatus.ON, it.status)
            assertEquals("router is not counted", "2 cameras · 1 light & switch", it.summary)
        }
    }

    @Test fun `saved scan survives a new prefs instance (app restart) with every field`() {
        val prefs = freshPrefs()
        val kasa = DeviceClassifier.classify(TplinkProbe.parseNew("192.168.86.243",
            ByteArray(16) + """{"result":{"device_model":"HS220(US)","device_type":"SMART.KASASWITCH","mgt_encrypt_schm":{"encrypt_type":"KLAP"}}}""".toByteArray())!!)
        prefs.lastScan = listOf(kasa)
        assertEquals(listOf(kasa), SmartHomePreferences(ApplicationProvider.getApplicationContext()).lastScan)
        assertTrue(prefs.lastScanAt > 0)
    }

    @Test fun `CONTROL - a corrupt saved scan reads as empty, not a crash`() {
        assertTrue(SmartHomePreferences.decode("{not json").isEmpty())
        assertTrue(SmartHomePreferences.decode("""[{"ip":"1.2.3.4"}]""").isEmpty())
    }

    @Test fun `SSDP - the device's friendlyName is the name, never the server banner`() {
        val banner = "Linux/4.9.118++, UPnP/1.0, Portable SDK for UPnP devices/1.6.18"
        val bare = DeviceClassifier.classify(SsdpProbe.parseResponse("192.168.86.20", "HTTP/1.1 200 OK\r\nSERVER: $banner\r\n\r\n")!!)
        assertEquals(DiscoveredDevice.NETWORK_DEVICE, bare.name)
        val desc = SsdpProbe.parseDescription("<root><device><friendlyName>Basement TV</friendlyName><manufacturer>Amazon</manufacturer><modelName></modelName></device></root>")
        assertEquals(mapOf("friendlyName" to "Basement TV", "manufacturer" to "Amazon"), desc)
        val named = DeviceClassifier.classify(Finding("192.168.86.20", "ssdp", mapOf("server" to banner) + desc))
        assertEquals("Basement TV", named.name)
        assertEquals("Amazon", named.brand)
    }

    @Test fun `AirPlay is not Apple - a Fire TV keeps its own brand, and its mDNS name beats the SSDP placeholder`() {
        assertEquals("Amazon Fire TV", DeviceClassifier.airplayBrand("AFTTI43"))
        assertEquals("Apple", DeviceClassifier.airplayBrand("AppleTV2,1"))
        assertEquals("AirPlay", DeviceClassifier.airplayBrand("Sonos One"))
        val ssdp = DeviceClassifier.classify(SsdpProbe.parseResponse("192.168.86.20", "HTTP/1.1 200 OK\r\nSERVER: Linux/4.9\r\n\r\n")!!)
        val mdns = DeviceClassifier.classify(Finding("192.168.86.20", "mdns", mapOf("type" to "_airplay._tcp", "instance" to "Den TV", "txt.model" to "AFTTI43")))
        ssdp.merge(mdns).let { assertEquals("Den TV", it.name); assertEquals("Amazon Fire TV", it.brand) }
    }

    @Test fun `HomeKit garage opener - Meross, a cover, in the main list`() {
        val d = DeviceClassifier.classify(Finding("192.168.86.62", "mdns",
            mapOf("type" to "_hap._tcp", "instance" to "MSG100-3165", "txt.md" to "MSG100", "txt.ci" to "4", "txt.sf" to "0")))
        assertEquals("Meross", d.brand)
        assertEquals("cover", d.haDomain)
        assertEquals(DeviceKind.GARAGE_LOCK, d.kind)
        assertEquals("Garage door opener", d.details["Type"])
        assertTrue(d.isPrimary)
    }

    @Test fun `🔴 main list vs also-on-your-network`() {
        val cam = DeviceClassifier.classify(OnvifProbe.parseProbeMatch("192.168.86.50", c120Reply)!!)
        val ha = DeviceClassifier.classify(Finding("192.168.86.46", "mdns", mapOf("type" to "_home-assistant._tcp")))
        val router = DeviceClassifier.classify(SsdpProbe.parseResponse("192.168.86.1", "HTTP/1.1 200 OK\r\nSERVER: Linux MiniUPnPd/1.9\r\n\r\n")!!)
        val tv = DeviceClassifier.classify(Finding("192.168.86.40", "mdns", mapOf("type" to "_airplay._tcp", "instance" to "Living Room Apple TV")))
        val xbox = DeviceClassifier.classify(Finding("192.168.86.30", "mdns", mapOf("type" to "_xboxda._tcp", "instance" to "XboxOne")))
        val matter = DeviceClassifier.classify(Finding("fd54::1", "mdns", mapOf("type" to "_matter._tcp", "instance" to "6EF1-1B669")))
        assertTrue(cam.isPrimary)
        listOf(ha, router, tv, xbox, matter).forEach { assertFalse("${it.name} belongs under Also on your network", it.isPrimary) }
        assertEquals("Microsoft Xbox", xbox.brand)
    }

    // ── Bluetooth sensors ──

    @Test fun `🔴 Inkbird tps - temperature starts IN the company-id field, battery is byte 7`() {
        // 38.52 °C = 3852 = 0x0F0C little-endian -> company id 0x0F0C; bytes 2..8 follow, battery 0x57 = 87.
        val a = BleDecoders.Advert("49:24:03:27:01:9B", "tps", -70,
            manufacturer = mapOf(0x0F0C to byteArrayOf(0, 0, 0, 0, 0, 0x57, 0)))
        val f = BleDecoders.decode(a)!!
        assertEquals("38.52", f.fields["temperatureC"])
        assertEquals("87", f.fields["battery"])
        assertNull("tps has no humidity", f.fields["humidity"])
        val d = DeviceClassifier.classify(f)
        assertEquals(DeviceKind.SENSOR, d.kind)
        assertEquals("Inkbird", d.brand)
        assertEquals("Inkbird sensor", d.name)  // never "tps"
        assertEquals("101.3°F", d.details["Reading"])
        assertTrue(d.isPrimary)
    }

    @Test fun `Govee H5075 packed temperature and humidity`() {
        // 21.5 °C, 45.3 % -> 215453 = 0x03499D; battery 100.
        val f = BleDecoders.decode(BleDecoders.Advert("A4:C1:38:00:00:01", "GVH5075_ABCD", -60,
            manufacturer = mapOf(BleDecoders.GOVEE_ID to byteArrayOf(0, 0x03, 0x49, 0x9D.toByte(), 100, 0))))!!
        assertEquals("21.5", f.fields["temperatureC"]); assertEquals("45", f.fields["humidity"]); assertEquals("100", f.fields["battery"])
        assertEquals("H5075", f.fields["model"])
    }

    @Test fun `CONTROL - a phone's advert and a wrong-length Inkbird are not sensors`() {
        assertNull(BleDecoders.decode(BleDecoders.Advert("11:22:33:44:55:66", "Pixel 8", -50, manufacturer = mapOf(0x00E0 to byteArrayOf(1, 2, 3)))))
        assertNull(BleDecoders.decode(BleDecoders.Advert("11:22:33:44:55:67", "tps", -50, manufacturer = mapOf(0x0F0C to byteArrayOf(0, 0)))))
        assertEquals("BTHome", BleDecoders.decode(BleDecoders.Advert("11:22:33:44:55:68", null, -50, service = mapOf(BleDecoders.BTHOME to byteArrayOf(0x40))))!!.fields["brand"])
    }

    // ── Cameras ↔ Video Feeds ──

    @Test fun `🔴 camera counts as added when a video feed points at its address`() {
        val cam = DeviceClassifier.classify(OnvifProbe.parseProbeMatch("192.168.86.245", c120Reply)!!)
        val url = com.dashieapp.Dashie.halite.smarthome.CameraFeedLink.tapoRtspUrl("192.168.86.245", "fam ily", "p@ss:w/rd")
        assertEquals("rtsp://fam%20ily:p%40ss%3Aw%2Frd@192.168.86.245:554/stream2", url)
        val feeds = listOf(JSONObject().put("streamSourceType", "rtsp").put("streamSourceUrl", url))
        assertTrue(com.dashieapp.Dashie.halite.smarthome.CameraFeedLink.isAdded(cam, feeds))
        val other = DeviceClassifier.classify(OnvifProbe.parseProbeMatch("192.168.86.50", c120Reply)!!)
        assertFalse(com.dashieapp.Dashie.halite.smarthome.CameraFeedLink.isAdded(other, feeds))
        assertFalse("an HA-entity feed is not an RTSP match", com.dashieapp.Dashie.halite.smarthome.CameraFeedLink.isAdded(cam,
            listOf(JSONObject().put("streamSourceType", "entity").put("streamSourceUrl", ""))))
    }

    @Test fun `device-type pages are exactly the four categories`() {
        assertEquals(listOf(DeviceKind.CAMERA, DeviceKind.LIGHT_SWITCH, DeviceKind.SENSOR, DeviceKind.GARAGE_LOCK), DeviceKind.CATEGORIES)
    }
}
