package com.dashieapp.Dashie.halite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The kid tablet parent page's "don't ask twice" pass (KS 10-13; O's question: what does it permit, for how long?).
 * ONE Settings entry, within 10 s, in memory - never the 3-minute grace window that any later Settings / Control
 * Center entry would see. So a kid who picks the tablet up after a parent backed out is asked again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LockGateOneEntryTest {

    @Before fun reset() = LockGate.clearGrace()

    @Test
    fun `pays for exactly one entry - the next one asks again`() {
        LockGate.grantOneSettingsEntry("test", now = 1_000L)
        assertTrue(LockGate.consumeOneSettingsEntry(now = 2_000L))
        assertFalse(LockGate.consumeOneSettingsEntry(now = 2_001L))
    }

    @Test
    fun `expires after the window - a later entry is not paid for`() {
        LockGate.grantOneSettingsEntry("test", now = 1_000L)
        assertFalse(LockGate.consumeOneSettingsEntry(now = 1_000L + LockGate.VERIFIED_ENTRY_MS))
    }

    @Test
    fun `never opens the 3-minute grace window other gates read`() {
        LockGate.grantOneSettingsEntry("test", now = System.currentTimeMillis())
        assertFalse(LockGate.graceOpen())
    }

    @Test
    fun `nothing granted - nothing to consume, and clearGrace drops a pending pass`() {
        assertFalse(LockGate.consumeOneSettingsEntry())
        LockGate.grantOneSettingsEntry("test")
        LockGate.clearGrace()
        assertFalse(LockGate.consumeOneSettingsEntry())
    }
}
