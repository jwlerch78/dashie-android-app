package com.dashieapp.Dashie.halite.bluetooth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the Bluetooth for HA page lists: HA's devices heard recently, in HA's names, with HA's receiver choice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BluetoothHaDevicesTest {

    private val pool = "49:24:03:27:01:C7"
    private val garage = "A4:C1:38:00:00:01"
    private val phone = "5E:B5:14:CB:35:FF"
    private val names = mapOf(pool to "Pool thermometer", garage to "")
    private val t0 = 1_000_000L

    @Before fun reset() = BluetoothHaDevices.reset()

    @Test fun lists_only_has_devices_recently_heard_strongest_first_and_counts_the_rest() {
        BluetoothHaDevices.heard(pool, -80, now = t0)
        BluetoothHaDevices.heard(garage, -55, now = t0)
        BluetoothHaDevices.heard(phone, -40, now = t0)
        val list = BluetoothHaDevices.helping(names, t0 + 1_000)
        assertEquals(listOf(garage, pool), list.map { it.address })
        assertEquals("A4:C1:38:00:00:01", list[0].name) // no HA name: the address stands in
        assertEquals("Pool thermometer", list[1].name)
        assertEquals(1, BluetoothHaDevices.othersNearby(names, t0 + 1_000))

        // Past the 10-minute window it leaves the list, but its detail screen still answers.
        val later = t0 + BluetoothHaDevices.RECENT_MS + 1
        assertEquals(emptyList<String>(), BluetoothHaDevices.helping(names, later).map { it.address })
        assertEquals(0, BluetoothHaDevices.othersNearby(names, later))
        assertEquals("Pool thermometer", BluetoothHaDevices.device(pool, names, later)?.name)
    }

    @Test fun via_comes_from_has_reply_and_goes_stale() {
        BluetoothHaDevices.heard(pool, -60, now = t0)
        BluetoothHaDevices.heard(garage, -60, now = t0)
        assertEquals(BluetoothHaDevices.Via.UNKNOWN, BluetoothHaDevices.device(pool, names, t0)?.via)
        BluetoothHaDevices.onReply(JSONObject("""{"heardVia":{"49:24:03:27:01:c7":"this","A4:C1:38:00:00:01":"other"}}"""), t0)
        assertEquals(BluetoothHaDevices.Via.THIS, BluetoothHaDevices.device(pool, names, t0 + 1)?.via)
        assertEquals(BluetoothHaDevices.Via.OTHER, BluetoothHaDevices.device(garage, names, t0 + 1)?.via)
        // A reply from an older integration (no heardVia) does not wipe the last answer...
        BluetoothHaDevices.onReply(JSONObject("""{"status":"ok"}"""), t0 + 2)
        assertEquals(BluetoothHaDevices.Via.THIS, BluetoothHaDevices.device(pool, names, t0 + 3)?.via)
        // ...but an answer over a minute old no longer describes now.
        assertEquals(BluetoothHaDevices.Via.UNKNOWN, BluetoothHaDevices.device(pool, names, t0 + 61_000)?.via)
    }

    @Test fun others_are_labelled_by_name_then_maker_then_address_and_exclude_has_devices() {
        BluetoothHaDevices.heard(pool, -50, now = t0)                                   // HA's: never in "others"
        BluetoothHaDevices.heard("AC:4D:16:98:6C:27", -70, companyId = 0x004C, now = t0)
        BluetoothHaDevices.heard("11:22:33:44:55:66", -60, name = "Living Room TV", now = t0)
        BluetoothHaDevices.heard("11:22:33:44:55:66", -61, now = t0 + 1)              // scan record without the name
        BluetoothHaDevices.heard("F0:FA:6A:16:14:35", -90, companyId = 0x9999, now = t0)
        val others = BluetoothHaDevices.others(names, t0 + 2)
        assertEquals(listOf("Living Room TV", "Apple device (…6C:27)", "Unnamed device (…14:35)"), others.map { it.label })
        assertEquals(3, BluetoothHaDevices.othersNearby(names, t0 + 2))
    }

    @Test fun labels() {
        assertEquals("Strong", BluetoothHaDevices.signalLabel(-50))
        assertEquals("Good", BluetoothHaDevices.signalLabel(-75))
        assertEquals("Weak", BluetoothHaDevices.signalLabel(-90))
        assertEquals("Just now", BluetoothHaDevices.agoLabel(3_000))
        assertEquals("42 seconds ago", BluetoothHaDevices.agoLabel(42_000))
        assertEquals("5 minutes ago", BluetoothHaDevices.agoLabel(300_000))
    }
}
