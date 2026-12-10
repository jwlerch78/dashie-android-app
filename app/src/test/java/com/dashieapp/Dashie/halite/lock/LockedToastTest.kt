package com.dashieapp.Dashie.halite.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The blocked-swipe toast names the unlock that exists for the lock that blocked it (John 10-13; O's PIN point). */
class LockedToastTest {

    @Test
    fun `kid lock with a household PIN - phone app, and Parents with the PIN`() {
        val t = LockedToast.text(kidLocked = true, parentsAsksPin = true)
        assertFalse(t.contains("side menu", ignoreCase = true))
        assertTrue(t.contains("Dashie app"))
        assertTrue(t.contains("Parents"))
    }

    @Test
    fun `kid lock with NO household PIN - never points at Parents, which would let the kid out`() {
        val t = LockedToast.text(kidLocked = true, parentsAsksPin = false)
        assertFalse(t.contains("Parents"))
        assertFalse(t.contains("side menu", ignoreCase = true))
        assertTrue(t.contains("Dashie app"))
    }

    @Test
    fun `CONTROL - the dashboard's Lock to app keeps its side-menu line, PIN or not`() {
        assertEquals("App is locked → unlock in side menu", LockedToast.text(kidLocked = false, parentsAsksPin = true))
        assertEquals("App is locked → unlock in side menu", LockedToast.text(kidLocked = false, parentsAsksPin = false))
    }

    @Test
    fun `kid lock gets the large bottom bar, the dashboard lock keeps its toast`() {
        assertTrue(LockedToast.useBar(kidLocked = true))
        assertFalse(LockedToast.useBar(kidLocked = false))
    }

    @Test
    fun `GATE - MainActivity asks with the kid lock's answer and the Parents gate's own PIN check`() {
        val main = File("src/main/java/com/dashieapp/Dashie/MainActivity.kt")
        assertTrue("run from the app module: ${main.absolutePath}", main.exists())
        val src = main.readText()
        // D-307: the ONE function the gate and the message share (KidPinGate.asksPin), not a second read of the store.
        assertTrue(src.contains("LockedNoticeBar.show(this, KidLockController.isLocked(), com.dashieapp.Dashie.halite.lock.KidPinGate.asksPin(HouseholdPinStore(this)))"))
        assertFalse("the old literal must not be back in MainActivity", src.contains("\"App is locked → unlock in side menu\""))
        // The same condition KidPinGate lets people through on - if that changes, this toast must follow it.
        val gate = File("src/main/java/com/dashieapp/Dashie/halite/lock/KidPinGate.kt").readText()
        assertTrue(gate.contains("fun asksPin(pins: HouseholdPinStore): Boolean = pins.state() == PinState.SET"))
        assertTrue("the pad is reached only from SET", gate.contains("PinState.SET -> Unit"))
    }
}
