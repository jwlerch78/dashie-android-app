package com.dashieapp.Dashie.halite.widgets

import com.dashieapp.Dashie.halite.orientation.PortraitLayoutManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The kid-tablet DEVICE bit (a device fact, not a role) and the portrait bottom-bar rule it feeds.
 * Kid-tablet build plan §7b/§7c. Each leg names the mutation that must turn it red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidTabletDeviceGateTest {

    // Mutation: default `isKidTablet = true` ⇒ red. An old webapp never pushes; it must get the
    // family-dashboard chrome (today's behaviour), never the kid chrome.
    // These legs are the FAMILY app's gate (kidsApp = false, named so they hold in every variant); Dashie Kids' gate,
    // a kid tablet by build, is KidBootTest.inDashieKidsTheDeviceGateIsAKidTabletByBuild.
    @Test
    fun neverReportedIsNotAKidTablet() {
        assertFalse(KidTabletDeviceGate(kidsApp = false).isKidTablet)
    }

    // Mutation: drop the onChanged call in set() ⇒ red. The bit arrives LATE; without the
    // notification the portrait chrome keeps the value it computed before the push (D-124's shape).
    @Test
    fun aChangeNotifiesSoLateComputedChromeRecomputes() {
        val gate = KidTabletDeviceGate(kidsApp = false)
        val seen = mutableListOf<Boolean>()
        gate.onChanged = { seen.add(it) }
        gate.set(true)
        gate.set(false)
        assertEquals(listOf(true, false), seen)
        assertFalse(gate.isKidTablet)
    }

    // Mutation: delete the same-value early return ⇒ red (re-applies chrome on every no-op push).
    @Test
    fun repeatedSameValueDoesNotNotify() {
        val gate = KidTabletDeviceGate(kidsApp = false)
        var count = 0
        gate.onChanged = { count++ }
        gate.set(true); gate.set(true)
        assertEquals(1, count)
    }

    // ── PortraitLayoutManager.usesPortraitBottomBar: the Kotlin twin of layout-service.js ─────
    // Mutation: drop `|| isKidTablet` ⇒ red. A kid tablet is forced into single panel and must still
    // get the bottom bar in portrait (ruling 7).
    @Test
    fun aKidTabletInSinglePanelUsesTheBottomBar() {
        assertTrue(PortraitLayoutManager.usesPortraitBottomBar(true, "single_panel", true))
    }

    // Mutation: `layoutMode == "widgets" || layoutMode == "single_panel"` ⇒ red. A FAMILY dashboard in
    // single panel keeps the side strip in portrait (unchanged behaviour).
    @Test
    fun aFamilyDashboardInSinglePanelKeepsTheSideStrip() {
        assertFalse(PortraitLayoutManager.usesPortraitBottomBar(true, "single_panel", false))
    }

    @Test
    fun widgetsStillUsesTheBottomBarAndNoDashboardNeverDoes() {
        assertTrue(PortraitLayoutManager.usesPortraitBottomBar(true, "widgets", false))
        assertFalse(PortraitLayoutManager.usesPortraitBottomBar(false, "widgets", true))
        assertFalse(PortraitLayoutManager.usesPortraitBottomBar(false, "single_panel", true))
    }

    // ── the cloud-layout guard (plan §3, task 1.4) ─────────────────────────────────────────────
    // Mutation: drop `applyInFlight &&` ⇒ red. A LOCAL choice (the Display dialog leaving kid mode)
    // must never be refused; only a cloud replay is.
    @Test
    fun onlyACloudApplyIsRefusedNeverALocalChoice() {
        assertTrue(KidTabletDeviceGate.shouldRefuseCloudLayoutChange(true, true, "widgets"))
        assertFalse(KidTabletDeviceGate.shouldRefuseCloudLayoutChange(false, true, "widgets"))
    }

    // Mutation: drop `isKidTablet &&` ⇒ red. A family dashboard takes cloud layout changes as today.
    @Test
    fun aFamilyDashboardIsNeverRefused() {
        assertFalse(KidTabletDeviceGate.shouldRefuseCloudLayoutChange(true, false, "widgets"))
    }

    // Mutation: drop the incoming-mode check ⇒ red. single_panel is what a kid tablet should be in.
    @Test
    fun singlePanelIsNeverRefusedOnAKidTablet() {
        assertFalse(KidTabletDeviceGate.shouldRefuseCloudLayoutChange(true, true, "single_panel"))
    }
}
