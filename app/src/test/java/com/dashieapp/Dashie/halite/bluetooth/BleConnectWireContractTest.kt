package com.dashieapp.Dashie.halite.bluetooth

import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.util.UUID

/**
 * Bluetooth for HA, connections (contract row 178b): the channel wire, byte-identical with the integration's
 * `tests/fixtures/ble-connect-wire.json` (read by test_ble_connect.py). What the bridge SENDS for a connect must be the
 * services shape ble_connect.build_services reads, and every op HA sends must be one the bridge carries out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BleConnectWireContractTest {

    /** Same constant as test_ble_connect.py. Re-copy the file rather than "fixing" this. */
    private val fixtureSha256 = "ae6ac87b7a07d8169da26452b5fc9b0916b5c761e8c90e551454d0b6e45cea9a"

    private fun fixture(): JSONObject {
        val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/ble-connect-wire.json")!!.readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("ble-connect-wire.json differs from the integration's copy", fixtureSha256, hash)
        return JSONObject(String(bytes))
    }

    private fun canon(v: Any?): Any? = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().associateWith { canon(v.get(it)) }
        is JSONArray -> (0 until v.length()).map { canon(v.get(it)) }
        is Number -> v.toLong()
        else -> v
    }

    private fun uuid(short: String) = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")

    @Test fun every_op_ha_sends_is_one_the_bridge_carries_out() {
        val ops = fixture().getJSONObject("requests").let { r -> r.keys().asSequence().map { r.getJSONObject(it).getString("op") }.toSet() }
        assertTrue("fixture ops $ops not all in ${HaBleGattBridge.OPS}", HaBleGattBridge.OPS.containsAll(ops))
    }

    @Test fun connect_result_services_have_the_shape_the_integration_reads() {
        val battery = BluetoothGattService(uuid("180f"), BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val level = BluetoothGattCharacteristic(uuid("2a19"),
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY, BluetoothGattCharacteristic.PERMISSION_READ)
        val cccd = BluetoothGattDescriptor(uuid("2902"), BluetoothGattDescriptor.PERMISSION_WRITE)
        level.addDescriptor(cccd); battery.addCharacteristic(level)
        val custom = BluetoothGattService(uuid("ffe0"), BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val ffe1 = BluetoothGattCharacteristic(uuid("ffe1"),
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0)
        custom.addCharacteristic(ffe1)
        // The fixture's handle numbering, assigned by object (the bridge uses a counter; any unique ints will do).
        val handles = mapOf<Any, Int>(battery to 1, custom to 2, level to 3, cccd to 4, ffe1 to 5)
        val json = HaBleGattBridge.servicesJson(listOf(battery, custom)) { handles.getValue(it) }
        val expected = fixture().getJSONObject("responses").getJSONObject("connect").getJSONArray("services")
        assertEquals(canon(expected), canon(json))
    }

    @Test fun channel_url_is_the_webhooks_with_the_channel_path() {
        assertEquals("ws://192.168.86.46:8123/api/dashie/ble_channel/abc", HaBleChannel.channelUrl("http://192.168.86.46:8123/api/webhook/abc"))
        assertEquals("wss://ha.local/api/dashie/ble_channel/abc", HaBleChannel.channelUrl("https://ha.local/api/webhook/abc"))
        assertNull(HaBleChannel.channelUrl("http://ha.local/somewhere"))
    }

    @Test fun hex_round_trips_as_the_wire_writes_it() {
        val d = fixture().getJSONObject("requests").getJSONObject("write").getString("d")
        assertEquals(d, HaBleStream.hex(HaBleGattBridge.hexToBytes(d)))
    }
}
