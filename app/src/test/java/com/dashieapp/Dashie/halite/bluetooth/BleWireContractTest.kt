package com.dashieapp.Dashie.halite.bluetooth

import org.json.JSONArray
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
import java.security.MessageDigest

/**
 * Bluetooth for HA wire (contract row 178, Smart Home P9). One fixture, byte-identical in the Dashie HA integration
 * (`dashie-ha-integration/tests/fixtures/ble-wire.json`, read by tests/test_ble.py): what this app SENDS must be the
 * batch the webhook reads, and the config the integration SENDS must be what [BleLearnedFilters] reads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BleWireContractTest {

    /** Same constant as test_ble.py. Re-copy the file rather than "fixing" this. */
    private val fixtureSha256 = "e487193551b3dc464549ebe7e28e10096c3ae241c864c9186c76cbfe4616aefb"

    private fun fixture(): JSONObject {
        val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/ble-wire.json")!!.readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("ble-wire.json differs from the integration's copy", fixtureSha256, hash)
        return JSONObject(String(bytes))
    }

    private fun canon(v: Any?): Any? = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().associateWith { canon(v.get(it)) }
        is JSONArray -> (0 until v.length()).map { canon(v.get(it)) }
        is Number -> v.toLong() // Int vs Long is the same JSON number; the wire cannot tell them apart
        else -> v
    }

    private val inkbird = Advert("49:24:03:27:01:C7", -61, "tps", emptyList(), emptyMap(),
        mapOf(10241 to byteArrayOf(0x0a, 0x0b, 0x0c)), null, elapsedRealtimeMs = 1_000)
    private val bthome = Advert("AA:BB:CC:DD:EE:01", -70, null, listOf("0000fcd2-0000-1000-8000-00805f9b34fb"),
        mapOf("0000fcd2-0000-1000-8000-00805f9b34fb" to byteArrayOf(0x40, 0x00)), emptyMap(), -4, elapsedRealtimeMs = 1_250)

    @Test fun what_the_stream_sends_is_the_fixture_batch() {
        val expected = fixture().getJSONObject("batch").getJSONArray("adverts")
        assertEquals(canon(expected.getJSONObject(0)), canon(HaBleStream.toJson(inkbird, nowElapsedMs = 1_250)))
        assertEquals(canon(expected.getJSONObject(1)), canon(HaBleStream.toJson(bthome, nowElapsedMs = 1_250)))
    }

    @Test fun the_fixture_config_parses_and_matches_like_ha() {
        val filters = BleLearnedFilters(fixture().getJSONObject("config").toString())
        assertEquals(4, filters.matchers.size)
        assertEquals(setOf("49:24:03:27:01:C7"), filters.addresses)
        assertEquals("inkbird", filters.wanted(inkbird)?.domain)
        assertEquals("bthome", filters.wanted(bthome)?.domain)

        // Wildcard name: matched for learning, never turned into a filter.
        val iam = inkbird.copy(name = "Ink@IAM-T1-9F", manufacturerData = emptyMap())
        val m = filters.wanted(iam)
        assertNotNull(m); assertTrue(m!!.nameIsWildcard)

        // iBeacon: manufacturer 76 with data starting 02 15; an Apple advert without that prefix is not wanted.
        val beacon = inkbird.copy(name = null, manufacturerData = mapOf(76 to byteArrayOf(0x02, 0x15, 0x01)))
        assertEquals("ibeacon", filters.wanted(beacon)?.domain)
        assertNull(filters.wanted(beacon.copy(manufacturerData = mapOf(76 to byteArrayOf(0x10, 0x05)))))
        assertNull(filters.wanted(inkbird.copy(name = "other", manufacturerData = emptyMap())))
    }

    @Test fun screen_off_filters_cover_addresses_exact_names_and_non_name_matchers_but_not_wildcards() {
        val filters = BleLearnedFilters(fixture().getJSONObject("config").toString())
        // 1 address + exact name "tps" + bthome service data + iBeacon manufacturer = 4; the wildcard adds none.
        assertEquals(4, filters.build(emptySet()).size)
        // Learning the wildcard device's exact name adds exactly that one (no learned addresses: they rotate).
        assertEquals(5, filters.build(setOf("Ink@IAM-T1-9F")).size)
        assertFalse(filters.build(emptySet()).any { it.deviceName == "Ink@IAM-T1*" })
    }

    @Test fun the_fixture_names_and_reply_are_what_the_page_reads() {
        val filters = BleLearnedFilters(fixture().getJSONObject("config").toString())
        assertEquals(mapOf("49:24:03:27:01:C7" to "Pool thermometer"), filters.names)
        assertEquals(mapOf("49:24:03:27:01:C7" to "this", "A4:C1:38:00:00:01" to "other"),
            BluetoothHaDevices.parseVia(fixture().getJSONObject("reply")))
        // An older integration: no names (listed by address), no heardVia (via unknown, not "other").
        assertEquals(mapOf("49:24:03:27:01:C7" to ""), BleLearnedFilters("{\"addresses\":[\"49:24:03:27:01:C7\"]}").names)
        assertNull(BluetoothHaDevices.parseVia(JSONObject("{\"status\":\"ok\"}")))
    }

    @Test fun glob_matches_like_fnmatch() {
        val r = BleLearnedFilters.globToRegex("Ink@IAM-T1*")
        assertTrue(r.matches("Ink@IAM-T1")); assertTrue(r.matches("Ink@IAM-T1-9F")); assertFalse(r.matches("xInk@IAM-T1"))
        assertTrue(BleLearnedFilters.globToRegex("sps?").matches("sps1"))
        assertTrue(BleLearnedFilters.globToRegex("[AB]x").matches("Bx"))
    }

    @Test fun unreadable_config_is_empty_not_fatal() {
        val filters = BleLearnedFilters("{not json")
        assertTrue(filters.matchers.isEmpty()); assertTrue(filters.addresses.isEmpty())
    }
}
