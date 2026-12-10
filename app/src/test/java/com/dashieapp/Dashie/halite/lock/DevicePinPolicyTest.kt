package com.dashieapp.Dashie.halite.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * PIN unify A+B (KS, John 2026-10-11/12): a signed-in tablet's kiosk lock asks for the HOUSEHOLD PIN; otherwise the
 * device's own lock_pin, unchanged. The refusal legs matter most: "the household PIN opens it" must not be
 * indistinguishable from "the gate accepts anything".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DevicePinPolicyTest {

    private var linked = true
    private var householdLen = 4
    private var devicePin = "5678"
    private var notice = false

    private fun policy() = DevicePinPolicy(
        isLinked = { linked },
        householdLength = { householdLen },
        verifyHousehold = { householdLen == 4 && it == "1234" },
        deviceHasPin = { devicePin.isNotEmpty() },
        verifyDevice = { devicePin.isNotEmpty() && it == devicePin },
        noticeShown = { notice },
        markNoticeShown = { notice = true },
    )

    @Test
    fun `signed in with a household PIN - household opens, the old device PIN is refused`() {
        val p = policy()
        assertEquals(DevicePinPolicy.Source.HOUSEHOLD, p.log("settings"))
        assertTrue(p.verify("1234"))
        assertFalse("the old lock_pin must stop opening the lock", p.verify("5678"))
        assertFalse(p.verify("0000"))
        assertTrue(p.hasPin())
    }

    @Test
    fun `signed in with no household PIN - the device PIN keeps working`() {
        householdLen = 0
        val p = policy()
        assertEquals(DevicePinPolicy.Source.DEVICE, p.log("settings"))
        assertTrue(p.verify("5678"))
        assertFalse(p.verify("1234"))
    }

    @Test
    fun `not signed in - device PIN even if a household record lingers`() {
        linked = false
        val p = policy()
        assertEquals(DevicePinPolicy.Source.DEVICE, p.source())
        assertTrue(p.verify("5678"))
        assertFalse(p.verify("1234"))
        assertTrue("an accountless kiosk sets its own PIN", p.tabletMaySetPin())
        assertNull("accountless keeps the device recovery", p.forgotHint())
    }

    @Test
    fun `a household PIN the pad cannot take falls back to the device PIN`() {
        householdLen = 6
        assertEquals(DevicePinPolicy.Source.DEVICE, policy().source())
    }

    @Test
    fun `signed in, no PIN anywhere - nothing to ask, and the tablet may not create one`() {
        householdLen = 0; devicePin = ""
        val p = policy()
        assertFalse(p.hasPin())
        assertFalse(p.tabletMaySetPin())
        assertEquals(KidPinGate.NO_PIN_HINT, p.setPinMessage())
    }

    @Test
    fun `household Forgot names the app, the same words as the kid gate`() {
        val p = policy()
        assertEquals(KidPinGate.FORGOT_HINT, p.forgotHint())
        assertFalse(p.tabletMaySetPin())
        assertTrue(p.setPinMessage().contains(DevicePinPolicy.CHANGE_IN_APP))
    }

    @Test
    fun `the household notice shows exactly once`() {
        val p = policy()
        assertEquals(DevicePinPolicy.HOUSEHOLD_NOTICE, p.subtitle("Enter PIN to open settings"))
        assertEquals("Enter PIN to open settings", p.subtitle("Enter PIN to open settings"))
    }

    @Test
    fun `the device PIN never shows the household notice`() {
        linked = false
        assertEquals("Enter PIN", policy().subtitle("Enter PIN"))
        assertFalse(notice)
    }
}
