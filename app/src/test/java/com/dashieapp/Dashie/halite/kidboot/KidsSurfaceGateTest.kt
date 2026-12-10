package com.dashieapp.Dashie.halite.kidboot

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Dashie Kids has no Control Center and one Settings deep link (KS-STRUCTURE-dashie-kids-tablet-settings.md §3).
 * The family-app legs come first: every answer must be "allowed" there, because show() and navigateToPage run the
 * gate on EVERY flavor.
 */
class KidsSurfaceGateTest {

    @After fun reset() = KidsSurfaceGate.resetForTest()

    private fun kids() { KidsSurfaceGate.enabled = { true } }

    /** Every page SettingsActivity.navigateToPage can route today, HA ones included. */
    private val familyPages = listOf(
        "voice_ai", "voice_assistant", "preferences", "home_assistant", "home_assistant_url", "music", "photos", "camera",
        "battery_charging", "connections", "video_feeds", "screensaver", "sleep", "advanced", "account", "display",
        "locations", "chores_rewards", "family", "calendar", "sports", "smart_home", "",
    )

    // Mutation: drop the `!enabled()` arm ⇒ red (the family app would lose every Settings page).
    @Test fun `the family app keeps its Control Center and every Settings page`() {
        KidsSurfaceGate.enabled = { false }
        assertFalse(KidsSurfaceGate.refuseControlCenter())
        assertFalse(KidsSurfaceGate.tabletSettingsInsteadOfControlCenter())
        assertFalse(KidsSurfaceGate.sellsNothing())
        (familyPages + "kid_tablet").forEach { assertTrue(it, KidsSurfaceGate.settingsPageAllowed(it)) }
    }

    @Test fun `Dashie Kids refuses the Control Center and every paywall`() {
        kids()
        assertTrue(KidsSurfaceGate.refuseControlCenter())
        assertTrue(KidsSurfaceGate.tabletSettingsInsteadOfControlCenter())
        assertTrue(KidsSurfaceGate.sellsNothing())
    }

    // 🔴 The "HA can never be switched on in Kids" pin: with no HA page reachable, getHaConnectionSettings'
    // enabled/has_token have no writer from the UI. Mutation: add "home_assistant" to SETTINGS_PAGES ⇒ red.
    // First release (John 11-19: "Hide the home screen and home icon"; "Don't allow locking dashie"): KidsFirstRelease.
    // Mutation: either constant true, or drop it from the gate => red. The family app has no Home button and keeps the lock.
    @Test fun `first release - Dashie Kids has no Home button and no kid lock, the family app keeps the lock`() {
        KidsSurfaceGate.enabled = { true }
        assertFalse(KidsSurfaceGate.kidHomeButton())
        assertFalse(KidsSurfaceGate.kidLockAllowed())
        KidsSurfaceGate.enabled = { false }
        assertFalse(KidsSurfaceGate.kidHomeButton())
        assertTrue(KidsSurfaceGate.kidLockAllowed())
    }

    @Test fun `in Dashie Kids a deep link opens the Parents page and nothing else`() {
        kids()
        assertEquals(setOf("kid_tablet"), KidsSurfaceGate.SETTINGS_PAGES)
        assertTrue(KidsSurfaceGate.settingsPageAllowed("kid_tablet"))
        familyPages.forEach { assertFalse(it, KidsSurfaceGate.settingsPageAllowed(it)) }
    }

    private fun src(path: String): String {
        val f = File("src/main/java/com/dashieapp/Dashie/$path")
        assertTrue("run from the app module: ${f.absolutePath}", f.exists())
        return f.readText()
    }

    /**
     * The count §3 rests on, held in the source so a new door turns this red instead of opening silently:
     * the CC becomes visible ONLY in showUnlocked(), showUnlocked() is called ONLY from show(), and show()'s first
     * statement is the Kids refusal. A second visibility write or caller means re-counting the doors.
     */
    @Test fun `GATE - the Control Center has one door and the Kids refusal is its first statement`() {
        val cc = src("controlcenter/ControlCenterOverlay.kt")
        val showBody = cc.substringAfter("    fun show() {\n").substringBefore("\n    }\n")
        val firstStatement = showBody.lines().map { it.trim() }.first { it.isNotEmpty() && !it.startsWith("//") }
        assertEquals("if (com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.refuseControlCenter()) {", firstStatement)
        assertTrue(showBody.contains("NativeRouteDrop.drop("))

        val unlockedBody = cc.substringAfter("private fun showUnlocked() {").substringBefore("\n    }\n")
        assertEquals("one isVisible = true, inside showUnlocked", 1, Regex("""isVisible = true""").findAll(cc).count())
        assertTrue(unlockedBody.contains("isVisible = true"))
        assertEquals("one overlayRoot VISIBLE write, inside showUnlocked", 1,
            Regex("""overlayRoot\?\.visibility = View\.VISIBLE""").findAll(cc).count())
        assertTrue(unlockedBody.contains("overlayRoot?.visibility = View.VISIBLE"))
        assertEquals("showUnlocked has one caller", 1, Regex("""showUnlocked\(\)""").findAll(cc).count() - 1)
    }

    // John 10-16: Dashie Kids sells nothing. Both blockPaywall callers inherit it (structure §3).
    @Test fun `GATE - blockPaywall refuses in Dashie Kids before its edition and mode checks`() {
        val body = src("halite/HaEditionGate.kt").substringAfter("fun blockPaywall(context: Context, surface: String): Boolean {")
        val kids = body.indexOf("KidsSurfaceGate.sellsNothing()")
        assertTrue("the Kids check is there", kids > 0)
        assertTrue("before the edition axis", kids < body.indexOf("hasMeteredService"))
    }

    @Test fun `GATE - navigateToPage asks the Kids gate before any other check`() {
        val body = src("halite/settings/SettingsActivity.kt").substringAfter("private fun navigateToPage(navigateTo: String) {")
        val gate = body.indexOf("refuseKidsDeepLink(this, navigateTo)) return")
        assertTrue("the Kids check is there", gate > 0)
        assertTrue("before the alpha gate", gate < body.indexOf("SettingsPageGate.refusal("))
        val helper = src("halite/settings/pages/kidtablet/KidsTabletSettings.kt").substringAfter("fun refuseKidsDeepLink(")
        assertTrue("the helper asks the gate", helper.substringBefore("\n}\n").contains("KidsSurfaceGate.settingsPageAllowed(navigateTo)"))
    }

    // §⑨ (John 10-18: Talk to a friend "Keep in staging and remove from AppStore build"). Mutations: drop the
    // storeBuild term ⇒ the staging leg reds; drop the enabled term ⇒ the family leg reds.
    @Test fun `refuseKidFriends - only the Dashie Kids STORE build refuses`() {
        try {
            KidsSurfaceGate.enabled = { true }; KidsSurfaceGate.storeBuild = { true }
            assertTrue("Kids store", KidsSurfaceGate.refuseKidFriends())
            KidsSurfaceGate.storeBuild = { false }
            assertFalse("Kids staging keeps it", KidsSurfaceGate.refuseKidFriends())
            KidsSurfaceGate.enabled = { false }; KidsSurfaceGate.storeBuild = { true }
            assertFalse("family app keeps it (whatever the field)", KidsSurfaceGate.refuseKidFriends())
        } finally {
            KidsSurfaceGate.resetForTest()
        }
    }

    @Test fun `refuseKidFriends - this variant answers from its own BuildConfig (control)`() {
        KidsSurfaceGate.resetForTest()
        assertEquals(com.dashieapp.Dashie.BuildConfig.KIDS_APP && com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD,
            KidsSurfaceGate.refuseKidFriends())
    }

    // The three entry points that open the mic or start capture ask the gate FIRST (a source pin: the delegate needs a
    // WebView to construct, and the order is the thing that matters).
    @Test fun `GATE - every mic and capture entry of JsBridgeKidFriendDelegate refuses first`() {
        val d = src("webview/delegates/JsBridgeKidFriendDelegate.kt")
        for (fn in listOf("fun micState(): String {", "fun requestMic() {", "fun startCapture(maxSeconds: Int) {")) {
            val body = d.substringAfter(fn).substringBefore("\n    }")
            assertTrue("$fn asks refused() first", body.trimStart().startsWith("if (refused("))
        }
        assertTrue("refused() asks the gate", d.contains("KidsSurfaceGate.refuseKidFriends()"))
    }
}
