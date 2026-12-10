package com.dashieapp.Dashie.halite.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Adam Tripp's Chromebase showed rtsp://100.115.x.x (ChromeOS ARC) instead of its LAN address. */
class LanAddressPickerTest {

    @Test
    fun `ARC address enumerated first - the LAN address wins (the reported bug)`() {
        assertEquals("192.168.0.23", LanAddressPicker.pick(listOf("arc0" to "100.115.92.2", "eth0" to "192.168.0.23")))
    }

    @Test
    fun `CONTROL - carrier NAT as the ONLY address is still returned, never null`() {
        assertEquals("100.72.1.5", LanAddressPicker.pick(listOf("rmnet0" to "100.72.1.5")))
    }

    @Test
    fun `a private address beats an earlier non-private one`() {
        assertEquals("10.0.0.7", LanAddressPicker.pick(listOf("tun0" to "203.0.113.5", "wlan0" to "10.0.0.7")))
    }

    @Test
    fun `link-local is skipped`() {
        assertEquals("172.20.1.1", LanAddressPicker.pick(listOf("eth1" to "169.254.3.4", "wlan0" to "172.20.1.1")))
    }

    @Test
    fun `range edges - 172_32 is not private, 100_63 is not carrier NAT`() {
        assertEquals("192.168.1.2", LanAddressPicker.pick(listOf("a" to "172.32.0.1", "b" to "192.168.1.2")))
        assertEquals("100.63.255.1", LanAddressPicker.pick(listOf("a" to "100.63.255.1", "b" to "100.115.0.1")))
    }

    @Test
    fun `nothing usable - null, so the caller keeps its 0_0_0_0 fallback`() {
        assertNull(LanAddressPicker.pick(emptyList()))
        assertNull(LanAddressPicker.pick(listOf("lo" to "127.0.0.1", "x" to "not-an-ip")))
    }
}
