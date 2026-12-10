package com.dashieapp.Dashie.halite.smarthome

import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceClassifier
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.BleBeacons
import com.dashieapp.Dashie.halite.smarthome.discovery.probes.BleDecoders
import com.dashieapp.Dashie.halite.smarthome.household.HomeDeviceRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Presence beacons in the Smart Home scan (John, 2026-10-01): a phone app's beacon is recognised by its own id. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BleBeaconsTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** iBeacon 2f234454-cf6d-4a0f-adf2-f4911ba9ffa6, major 1, minor 2, -59 dBm at one metre (0xC5). */
    private fun ibeacon(mac: String, rssi: Int) = BleDecoders.Advert(mac, null, rssi, manufacturer = mapOf(BleBeacons.APPLE_ID to bytes(
        0x02, 0x15,
        0x2f, 0x23, 0x44, 0x54, 0xcf, 0x6d, 0x4a, 0x0f, 0xad, 0xf2, 0xf4, 0x91, 0x1b, 0xa9, 0xff, 0xa6,
        0x00, 0x01, 0x00, 0x02, 0xC5)))

    @Test fun an_ibeacon_is_read_with_its_id_and_a_distance() {
        val f = BleDecoders.decode(ibeacon("4A:11:22:33:44:55", rssi = -79))!!
        assertEquals("2f234454-cf6d-4a0f-adf2-f4911ba9ffa6:1:2", f.fields["beaconId"])
        assertEquals("10.0", f.fields["distanceM"])          // 20 dB below the 1 m power = 10 m in free space
        val d = DeviceClassifier.classify(f)
        assertEquals(DeviceKind.SENSOR, d.kind)
        assertEquals("Beacon (major 1, minor 2)", d.name)
        assertEquals("about 10.0 m away · -79 dBm", d.details["Reading"])
        assertEquals("1.0", BleDecoders.decode(ibeacon("4A:11:22:33:44:55", rssi = -59))!!.fields["distanceM"])
    }

    @Test fun the_same_beacon_from_a_new_phone_address_is_the_same_device() {
        val before = DeviceClassifier.classify(BleDecoders.decode(ibeacon("4A:11:22:33:44:55", -60))!!)
        val after = DeviceClassifier.classify(BleDecoders.decode(ibeacon("7B:66:77:88:99:00", -60))!!)
        assertEquals(HomeDeviceRecord.key(before), HomeDeviceRecord.key(after))
        assertEquals("id:2f234454-cf6d-4a0f-adf2-f4911ba9ffa6:1:2", HomeDeviceRecord.key(before))
    }

    @Test fun an_eddystone_uid_is_read_with_the_zero_metre_power_corrected() {
        // Frame 0x00, -18 dBm at 0 m (0xEE) = -59 at 1 m; namespace 00..09, instance 0a..0f.
        val a = BleDecoders.Advert("5C:00:00:00:00:01", null, -59, service = mapOf(BleBeacons.EDDYSTONE to bytes(
            0x00, 0xEE, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 0x0a, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f)))
        val f = BleDecoders.decode(a)!!
        assertEquals("00010203040506070809:0a0b0c0d0e0f", f.fields["beaconId"])
        assertEquals("1.0", f.fields["distanceM"])
    }

    @Test fun CONTROL_an_ordinary_iphone_advert_and_a_short_ibeacon_are_not_beacons() {
        // Apple "Nearby Info" (type 0x10), what every iPhone sends: same company id, not a beacon.
        assertNull(BleDecoders.decode(BleDecoders.Advert("6D:00:00:00:00:01", null, -50,
            manufacturer = mapOf(BleBeacons.APPLE_ID to bytes(0x10, 0x05, 0x01, 0x18, 0x7a, 0x3b, 0x2c)))))
        assertNull(BleDecoders.decode(BleDecoders.Advert("6D:00:00:00:00:02", null, -50,
            manufacturer = mapOf(BleBeacons.APPLE_ID to bytes(0x02, 0x15, 0x2f, 0x23)))))
        assertNull(BleDecoders.decode(BleDecoders.Advert("6D:00:00:00:00:03", null, -50,
            service = mapOf(BleBeacons.EDDYSTONE to bytes(0x10, 0xEE, 0x03, 0x65, 0x78)))))   // Eddystone-URL: not an id
    }
}
