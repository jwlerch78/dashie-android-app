package com.dashieapp.Dashie

import com.dashieapp.Dashie.LockTaskVerifyPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Board D-084: on a Samsung, screen pinning only engages once the user taps OK on the system's
 * "App is pinned" confirmation. A single read 750 ms after `startLockTask()` therefore saw
 * `LOCK_TASK_MODE_NONE` and declared the ROM unable to pin — a false toast, a false `DROP:`,
 * and a false durable `PersistentLog` line on a device that pins fine.
 */
class LockTaskVerifyPolicyTest {

    /** Poll the way MainKioskController does, with the pin engaging at [engagesAtMs] (null = never). */
    private fun simulate(engagesAtMs: Long?, hostInFront: Boolean = true): List<Decision> {
        val out = mutableListOf<Decision>()
        var t = LockTaskVerifyPolicy.FIRST_CHECK_MS
        while (true) {
            val d = LockTaskVerifyPolicy.decide(t, engagesAtMs != null && t >= engagesAtMs, hostInFront)
            out += d
            if (d !is Decision.KeepWaiting) return out
            t += d.nextCheckInMs
            check(out.size < 1000) { "never terminated" }
        }
    }

    @Test
    fun `pinned immediately (device owner, or a ROM with no confirmation) - engaged on the first check`() {
        assertEquals(Decision.Engaged(LockTaskVerifyPolicy.FIRST_CHECK_MS), simulate(engagesAtMs = 0).single())
    }

    @Test
    fun `not engaged at the first check is NOT a verdict - keep waiting`() {
        // The D-084 defect in one assertion.
        val d = LockTaskVerifyPolicy.decide(LockTaskVerifyPolicy.FIRST_CHECK_MS, engaged = false, hostInFront = true)
        assertTrue("expected KeepWaiting, got $d", d is Decision.KeepWaiting)
    }

    @Test
    fun `Samsung - user taps OK after 8 seconds - engaged, never a give-up`() {
        val ds = simulate(engagesAtMs = 8_000)
        assertTrue(ds.none { it is Decision.GaveUp })
        val engaged = ds.last() as Decision.Engaged
        assertTrue("records roughly when it engaged: ${engaged.afterMs}", engaged.afterMs in 8_000..9_000)
    }

    @Test
    fun `never engages - gives up once, after the window, with a toast when Dashie is in front`() {
        val ds = simulate(engagesAtMs = null)
        assertEquals(1, ds.count { it is Decision.GaveUp })
        assertEquals(Decision.GaveUp(showToast = true), ds.last())
    }

    @Test
    fun `never engages while another app is in front - no toast over that app`() {
        // An app launched from the dashboard unpins us; a toast from Dashie saying "can't pin"
        // on top of that app would be both confusing and wrong.
        assertEquals(Decision.GaveUp(showToast = false), simulate(engagesAtMs = null, hostInFront = false).last())
    }

    @Test
    fun `the give-up message does not claim the device cannot pin`() {
        // We cannot tell "declined the confirmation" from "ROM has no pinning". The old text
        // asserted the second on every Samsung.
        assertFalse(LockTaskVerifyPolicy.TOAST_TEXT.contains("support", ignoreCase = true))
    }

    // ── Source pin: MainKioskController actually uses the policy ────────────────

    @Test
    fun `MainKioskController polls through the policy and no longer asserts unsupported`() {
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/MainKioskController.kt")
        assertTrue("expected to find ${src.absolutePath}", src.exists())
        val code = src.readLines().joinToString("\n") { it.substringBefore("//") }
        val fn = code.substringAfter("private fun verifyLockTaskEngaged(").substringBefore("\n    fun ")
        assertTrue("verifyLockTaskEngaged must decide via LockTaskVerifyPolicy.decide( (D-084)", fn.contains("LockTaskVerifyPolicy.decide("))
        assertTrue("toast must use the policy's truthful text", fn.contains("LockTaskVerifyPolicy.TOAST_TEXT"))
        assertFalse("the false claim must be gone from the code", code.contains("doesn't support screen pinning"))
        assertFalse("the false durable log line must be gone", code.contains("no-op on \${Build.MANUFACTURER}"))
    }
}
