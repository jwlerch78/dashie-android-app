package com.dashieapp.Dashie.halite.lock

import org.junit.Assert.assertEquals
import org.junit.Test

/** John 10-10: a locked Fire uses the immersive re-hide lock, never screen pinning, for the kid lock too. */
class LockToAppModeTest {

    // Mutation: give the kid lock its own Fire rule again (`&& !kidLock`) => red - the Fire would show "App is pinned"
    // with a NO THANKS a kid can tap, on every lock.
    @Test
    fun `a Fire never pins - not for the dashboard lock, not for the kid lock`() {
        assertEquals(true, LockToAppMode.immersiveOnly("Amazon", kidLock = false))
        assertEquals(true, LockToAppMode.immersiveOnly("Amazon", kidLock = true))
        assertEquals(true, LockToAppMode.immersiveOnly("amazon", kidLock = true))
    }

    @Test
    fun `control - other tablets keep screen pinning, kid lock or not`() {
        assertEquals(false, LockToAppMode.immersiveOnly("samsung", kidLock = true))
        assertEquals(false, LockToAppMode.immersiveOnly("samsung", kidLock = false))
    }
}
