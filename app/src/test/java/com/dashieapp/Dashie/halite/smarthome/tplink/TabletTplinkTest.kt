package com.dashieapp.Dashie.halite.smarthome.tplink

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The tablet's TP-Link gates in front of TplinkControl: a kid tablet and an address the household never chose are
 * refused with NOTHING sent (the control is never even built); a chosen device goes through. Refusals first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TabletTplinkTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val origHousehold = TabletTplink.household; private val origPull = TabletTplink.pullHousehold
    private val origKid = TabletTplink.isKidTablet; private val origControl = TabletTplink.control
    private val origTapped = TabletTplink.tapped; private var taps = 0

    private var kid = false; private var cache = listOf<DiscoveredDevice>(); private var afterPull: List<DiscoveredDevice>? = null
    private var pulls = 0; private var controlCalls = 0

    private fun dimmer(ip: String = "192.168.86.243", proto: String = "tplink-klap") = DiscoveredDevice(
        ip = ip, name = "Boys lights", brand = "TP-Link", model = "HS220(US)", kind = DeviceKind.LIGHT_SWITCH, haDomain = null,
        protocols = setOf(proto), access = LocalAccess.NEEDS_ACCOUNT)
    private fun args(ip: String = "192.168.86.243", via: String = "klap") = JSONObject()
        .put("scope", "owner-1").put("ip", ip).put("via", via).put("lv", 2).put("family", "smart").put("action", "relay").put("value", true)

    @Before fun up() {
        TabletTplink.tapped = { taps++ }
        TabletTplink.isKidTablet = { kid }
        TabletTplink.household = { cache }
        TabletTplink.pullHousehold = { pulls++; afterPull?.let { cache = it; true } ?: false }
        TabletTplink.control = { c ->
            controlCalls++
            TplinkControl(keysFor = { null }, klapTransport = { error("the gate test never reaches a device") })
        }
    }

    @After fun down() {
        TabletTplink.household = origHousehold; TabletTplink.pullHousehold = origPull
        TabletTplink.isKidTablet = origKid; TabletTplink.control = origControl; TabletTplink.tapped = origTapped
    }

    @Test fun a_kid_tablet_is_refused_before_anything() {
        kid = true; cache = listOf(dimmer())
        assertEquals("""{"ok":false,"reason":"kid_tablet"}""", TabletTplink.perform(ctx, args()).toString())
        assertEquals(0, controlCalls); assertEquals(0, pulls)
    }

    @Test fun an_address_the_household_never_chose_is_refused_after_one_pull() {
        cache = listOf(dimmer())
        assertEquals("""{"ok":false,"reason":"not_household"}""", TabletTplink.perform(ctx, args(ip = "192.168.86.1")).toString())
        assertEquals(1, pulls); assertEquals(0, controlCalls)
    }

    @Test fun the_right_address_with_the_wrong_protocol_is_not_household() {
        cache = listOf(dimmer(proto = "tplink-legacy"))
        assertEquals("not_household", TabletTplink.perform(ctx, args(via = "klap")).getString("reason"))
        assertEquals(0, controlCalls)
    }

    @Test fun a_device_found_by_the_pull_goes_through() {
        afterPull = listOf(dimmer())
        TabletTplink.perform(ctx, args())
        assertEquals(1, pulls); assertEquals("control: a chosen device reaches TplinkControl", 1, controlCalls)
    }

    @Test fun a_cached_chosen_device_goes_through_without_a_pull() {
        cache = listOf(dimmer())
        TabletTplink.perform(ctx, args())
        assertEquals(0, pulls); assertEquals(1, controlCalls)
    }

    /** A device that has no keys answers no_matching_key, which TplinkControl turns into not_signed_in. */
    private fun noKeys() { TabletTplink.control = { TplinkControl(keysFor = { null }, klapTransport = { throw KlapNoMatchingKeyException() }) } }

    /** John 11-11: a TAP on a "Sign in to control" tile asks a sibling for the keys, as opening a camera does. */
    @Test fun a_tap_that_answers_not_signed_in_asks_a_sibling_once() {
        cache = listOf(dimmer()); noKeys()
        assertEquals("not_signed_in", TabletTplink.perform(ctx, args()).getString("reason"))
        assertEquals(1, taps)
    }

    /** A status READ never asks (a page load would otherwise browse the LAN), and a refusal before the device never asks. */
    @Test fun a_read_or_a_refused_tap_does_not_ask() {
        cache = listOf(dimmer()); noKeys()
        assertEquals("not_signed_in", TabletTplink.perform(ctx, args().put("action", "read")).getString("reason"))
        kid = true
        TabletTplink.perform(ctx, args())
        assertEquals(0, taps)
    }
}
