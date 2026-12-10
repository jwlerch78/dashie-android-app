package com.dashieapp.Dashie.halite.smarthome.share

import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ONE rule for every login type (John 11-11; HC-STRUCTURE-20261111_UNIFIED_LOGIN_PULL.md, O-approved).
 * `cam:` is unchanged from decision 4 (John 10-15). `tplink:` = an Android display AND owner|parent. Other refs are unaffected.
 */
class LoginPolicyTest {
    private val display = "RSA_OAEP_2048"; private val iphone = "P256_ECDH_ECDSA"; private val future = "ED25519_FUTURE"
    private fun key(alg: String, role: String? = "owner") = HouseholdKeyList.Key("d", null, "x", alg, "auto", null, role)

    @Test fun camera_logins_are_unchanged_display_only_and_role_blind() {
        for (role in listOf("owner", "parent", "child", "guest", null)) assertTrue("cam to a $role display", LoginPolicy.mayReceive("cam:garage", key(display, role)))
        assertEquals("camera_login_not_for_this_device", LoginPolicy.refusal("cam:garage", key(iphone)))
        assertFalse(LoginPolicy.mayReceive("cam:garage", key(future)))
    }

    /** The whole table for tplink:. The role leg is load-bearing: an Android PHONE shares the display alg. */
    @Test fun tplink_goes_only_to_an_owner_or_parent_display() {
        assertNull(LoginPolicy.refusal("tplink:account", key(display, "owner")))
        assertNull(LoginPolicy.refusal("tplink:account", key(display, "parent")))
        assertEquals("tplink_role_child", LoginPolicy.refusal("tplink:account", key(display, "child")))
        assertEquals("tplink_role_guest", LoginPolicy.refusal("tplink:account", key(display, "guest")))
        assertEquals("an old server, or no active member", "tplink_role_unknown", LoginPolicy.refusal("tplink:account", key(display, null)))
        assertEquals("tplink_role_weird", LoginPolicy.refusal("tplink:account", key(display, "weird")))
        assertEquals("tplink_not_a_display", LoginPolicy.refusal("tplink:account", key(iphone, "owner")))
        assertEquals("tplink_not_a_display", LoginPolicy.refusal("tplink:account", key(future, "parent")))
    }

    @Test fun garage_logins_are_unaffected_for_every_key() {
        for (alg in listOf(display, iphone, future)) for (role in listOf("owner", "child", null))
            assertTrue(LoginPolicy.mayReceive("garage:main", key(alg, role)))
    }

    /** O 11-11: a prefix nobody added here is shared with NOBODY, an owner's display included. */
    @Test fun an_unknown_login_type_is_refused_for_every_key() {
        for (alg in listOf(display, iphone, future)) for (role in listOf("owner", "parent", null))
            assertEquals("unknown_login_type", LoginPolicy.refusal("lock:front", key(alg, role)))
    }

    private fun dev(proto: String) = DiscoveredDevice(ip = "192.168.86.243", name = "Kitchen 1", brand = "TP-Link", model = "HS220(US)",
        kind = DeviceKind.LIGHT_SWITCH, haDomain = null, protocols = setOf(proto), access = LocalAccess.NEEDS_ACCOUNT)

    @Test fun a_tablet_wants_the_tplink_keys_only_when_it_would_use_them() {
        val klap = listOf(dev("tplink-klap"))
        assertTrue(MissingLogins.tplinkMissing(klap, emptySet(), kidTablet = false))
        assertFalse("already held", MissingLogins.tplinkMissing(klap, setOf("tplink:account"), kidTablet = false))
        assertFalse("a kid tablet does not ask", MissingLogins.tplinkMissing(klap, emptySet(), kidTablet = true))
        assertFalse("no KLAP device in the household", MissingLogins.tplinkMissing(listOf(dev("tplink-legacy")), emptySet(), kidTablet = false))
        assertFalse(MissingLogins.tplinkMissing(emptyList(), emptySet(), kidTablet = false))
    }
}
