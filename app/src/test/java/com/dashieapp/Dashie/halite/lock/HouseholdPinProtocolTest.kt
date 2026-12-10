package com.dashieapp.Dashie.halite.lock

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-307 §3: when NOT_RECEIVED may deny. FLOOR: proves the rule (Kids app, or an announced v1 page) and that the
 * absence of an announcement changes nothing. It does NOT prove the JS announces before the picker draws - that is
 * the JS leg on settings-store / core-initializer's static import.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HouseholdPinProtocolTest {

    @Before fun setUp() = HouseholdPinProtocol.resetForTest()
    @After fun tearDown() = HouseholdPinProtocol.resetForTest()

    @Test
    fun `family app, page never announced - not enforcing (old JS gets today's behavior)`() {
        HouseholdPinProtocol.kidsApp = { false }
        assertFalse(HouseholdPinProtocol.enforcing())
        assertEquals("family-unknown", HouseholdPinProtocol.runtime())
    }

    @Test
    fun `family app, page announced v1 - enforcing`() {
        HouseholdPinProtocol.kidsApp = { false }
        HouseholdPinProtocol.lastPageSource = "vercel-staging"
        HouseholdPinProtocol.announce(1)
        assertTrue(HouseholdPinProtocol.enforcing())
        assertEquals("family-vercel-staging", HouseholdPinProtocol.runtime())
    }

    @Test
    fun `an unknown version is refused, not honored`() {
        HouseholdPinProtocol.kidsApp = { false }
        HouseholdPinProtocol.announce(2)
        assertFalse(HouseholdPinProtocol.enforcing())
    }

    @Test
    fun `the Kids app enforces without any announcement`() {
        HouseholdPinProtocol.kidsApp = { true }
        assertTrue(HouseholdPinProtocol.enforcing())
        assertEquals("kids-app", HouseholdPinProtocol.runtime())
    }
}
