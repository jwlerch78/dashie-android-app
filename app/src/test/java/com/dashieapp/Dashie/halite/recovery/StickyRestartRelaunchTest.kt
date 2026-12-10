package com.dashieapp.Dashie.halite.recovery

import com.dashieapp.Dashie.halite.recovery.StickyRestartRelaunch.Decision
import com.dashieapp.Dashie.halite.recovery.StickyRestartRelaunch.Inputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The decision of the shared START_STICKY relaunch (board BW1 (a)+(b), 2026-10-11). Each leg names the
 * mutation that turns it red.
 */
class StickyRestartRelaunchTest {

    private val now = 10_000_000L

    /** A device that SHOULD be relaunched: nothing alive, a real kill, auto-reload on, exempt, no recent attempt. */
    private fun base(source: String = "keepalive") = Inputs(
        source = source, nowMs = now, activityAlive = false, benignExit = null, autoReloadOnCrash = true,
        exempt = true, exemptDetail = "displayOverOtherApps=true homeApp=false",
        lastRelaunchMs = 0, lastHandledMs = 0, lastHandledBy = null, lastHandledWhat = null,
    )

    private fun skip(d: Decision): Decision.Skip { assertTrue("expected a skip, got $d", d is Decision.Skip); return d as Decision.Skip }

    @Test fun `a real kill on an exempt device relaunches`() =
        assertEquals(Decision.Relaunch, StickyRestartRelaunch.decide(base()))

    // Mutation: drop the exemption guard -> red (a device Android will refuse is "relaunched" into nothing).
    @Test fun `not exempt is a loud DROP naming both exemptions`() {
        val s = skip(StickyRestartRelaunch.decide(base().copy(exempt = false, exemptDetail = "displayOverOtherApps=false homeApp=false")))
        assertEquals("not-exempt", s.reason)
        assertEquals(false, s.expected)
        assertTrue(s.detail, s.detail.contains("homeApp=false"))
    }

    // OUR POLICY (not a platform fact): the exemption INPUT is the overlay permission ONLY. Measured on ONE device:
    // Samsung SM-X200, Android 14, 2026-10-11 12:20 (BW1 arm ④) - Dashie held the Home role with the overlay off and
    // Android refused the start (BAL_BLOCK). Android 10-13 and Fire OS are unmeasured.
    // The predicate itself (overlay only) is pinned in BackgroundLaunchExemptionTest.
    // Mutation: feed the decision from canDrawOverlays||isHomeApp, or any other input -> red.
    @Test fun `the exemption input is the shared mayLaunchFromBackground (overlay only, measured on Android 14)`() {
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/halite/recovery/StickyRestartRelaunch.kt").readText()
            .replace(Regex("(?s)/\\*.*?\\*/"), "").replace(Regex("//[^\n]*"), "")
        assertTrue("exempt must come from BackgroundLaunchExemption.mayLaunchFromBackground",
            Regex("exempt\\s*=\\s*BackgroundLaunchExemption\\.mayLaunchFromBackground\\(").containsMatchIn(src))
        assertTrue("isHomeApp must not feed the relaunch decision", !src.contains("isHomeApp("))
    }

    // With the overlay off, a Home-app device is a not-exempt DROP whose detail still says homeApp=true, so a reader
    // can see the Home role was held and did not help.
    @Test fun `a Home-app device without the overlay is a not-exempt DROP that still reports homeApp`() {
        val s = skip(StickyRestartRelaunch.decide(base().copy(exempt = false, exemptDetail = "displayOverOtherApps=false homeApp=true")))
        assertEquals("not-exempt", s.reason)
        assertTrue(s.detail, s.detail.contains("homeApp=true"))
    }

    // The decision must reach the PERSISTED log from a fresh sticky-restart process (no Activity has run init).
    // Mutation: drop the init -> red. Measured need: vc364 on the Fire logged source=keepalive to logcat only.
    @Test fun `onStickyRestart initialises PersistentLog before its first write`() {
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/halite/recovery/StickyRestartRelaunch.kt").readText()
        val body = src.substring(src.indexOf("fun onStickyRestart("))
        val init = body.indexOf("PersistentLog.init(")
        val firstWrite = Regex("PersistentLog\\.(warn|info)\\(").find(body)?.range?.first ?: -1
        assertTrue("PersistentLog.init must come before the first write (init=$init firstWrite=$firstWrite)", init in 0 until firstWrite)
    }

    @Test fun `activity already alive and a benign exit are EXPECTED skips, not drops`() {
        assertEquals(true, skip(StickyRestartRelaunch.decide(base().copy(activityAlive = true))).expected)
        assertEquals(true, skip(StickyRestartRelaunch.decide(base().copy(benignExit = "AppUpgrade"))).expected)
    }

    @Test fun `auto reload off is a DROP`() =
        assertEquals("auto-reload-off", skip(StickyRestartRelaunch.decide(base().copy(autoReloadOnCrash = false))).reason)

    // Mutation: remove the source dedupe -> red (the API and keep-alive services would both launch after one kill).
    @Test fun `the second service after one kill is already-handled, expected, and does not launch`() {
        val s = skip(StickyRestartRelaunch.decide(base(source = "keepalive").copy(
            lastHandledMs = now - 10_000, lastHandledBy = "api", lastHandledWhat = "relaunch", lastRelaunchMs = now - 10_000)))
        assertEquals("already-handled", s.reason)
        assertEquals(true, s.expected)
    }

    // The dedupe must not swallow a later, separate kill from the other service (outside the window).
    @Test fun `a different source outside the handled window decides on its own`() =
        assertEquals(Decision.Relaunch, StickyRestartRelaunch.decide(base(source = "keepalive").copy(
            lastHandledMs = now - StickyRestartRelaunch.HANDLED_WINDOW_MS - 1, lastHandledBy = "api", lastHandledWhat = "relaunch",
            lastRelaunchMs = now - StickyRestartRelaunch.COOLDOWN_MS - 1)))

    // Mutation: drop the cooldown -> red (a device the system keeps killing would be relaunched in a loop).
    @Test fun `a repeat kill by the SAME source inside the cooldown is a DROP cooldown`() {
        val s = skip(StickyRestartRelaunch.decide(base(source = "keepalive").copy(
            lastHandledMs = now - 20_000, lastHandledBy = "keepalive", lastHandledWhat = "relaunch", lastRelaunchMs = now - 20_000)))
        assertEquals("cooldown", s.reason)
        assertEquals(false, s.expected)
    }
}
