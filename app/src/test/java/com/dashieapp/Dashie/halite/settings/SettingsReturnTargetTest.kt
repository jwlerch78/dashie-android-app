package com.dashieapp.Dashie.halite.settings

import android.app.Activity
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Settings opened from the DASHBOARD (the JS bridge launcher: the header chooser's "Change default theme",
 * the TV calendar focus overlay, the rotator menu) must close back to the dashboard. It shared the Control
 * Center's result launcher and returned RESULT_REOPEN_CC, so MainActivity showed the Control Center on the
 * first Back (Y on the .41, vc236, 2026-09-14). The caller now declares the target in the Intent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsReturnTargetTest {

    private val context: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    // The family-app legs run on every variant, and in a dashieKids* build KIDS_APP is true: pin the gate off for them.
    // The one Kids leg turns it on itself.
    @org.junit.Before fun familyApp() { com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.enabled = { false } }
    @org.junit.After fun resetGate() = com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.resetForTest()

    private fun ccIntent() = Intent(context, SettingsActivity::class.java).putExtra("navigate_to", "display")

    @Test fun `🔴 the dashboard intent opens the page and declares the dashboard return`() {
        val intent = SettingsReturnTarget.dashboardIntent(context, SettingsSubScreenLinks.DISPLAY_THEME)
        assertEquals(SettingsSubScreenLinks.DISPLAY_THEME, intent.getStringExtra("navigate_to"))
        assertTrue("the launcher must declare the return target",
            intent.getBooleanExtra(SettingsReturnTarget.EXTRA_RETURN_TO_DASHBOARD, false))
        assertEquals(SettingsActivity::class.java.name, intent.component?.className)
    }

    @Test fun `🔴 bridge-opened Settings closes without the Control Center`() {
        val intent = SettingsReturnTarget.dashboardIntent(context, SettingsSubScreenLinks.DISPLAY_THEME)
        assertEquals(SettingsActivity.RESULT_CLOSE_NO_CC, SettingsReturnTarget.closeResult(intent))
    }

    @Test fun `CONTROL - Control-Center-opened Settings still reopens the Control Center`() {
        assertEquals(SettingsActivity.RESULT_REOPEN_CC, SettingsReturnTarget.closeResult(ccIntent()))
    }

    /** SettingsActivity's denied PIN (and its feature-gate / missing-page exits) call a bare `finish()`. */
    @Test fun `🔴 a bare finish after entry - a cancelled PIN - from the bridge returns no Control Center`() {
        val intent = SettingsReturnTarget.dashboardIntent(context, SettingsSubScreenLinks.DISPLAY_THEME)
        val activity = Robolectric.buildActivity(Activity::class.java, intent).setup().get()
        SettingsReturnTarget.markEntry(activity)
        activity.finish()
        assertEquals(SettingsActivity.RESULT_CLOSE_NO_CC, shadowOf(activity).resultCode)
    }

    // Dashie Kids has no Control Center to return to. Mutation: drop `|| kidsApp()` from either function ⇒ red.
    @Test fun `🔴 in Dashie Kids every Settings close returns to the kid view, never the Control Center`() {
        com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.enabled = { true }
        try {
            assertEquals(SettingsActivity.RESULT_CLOSE_NO_CC, SettingsReturnTarget.closeResult(ccIntent()))
            val activity = Robolectric.buildActivity(Activity::class.java, ccIntent()).setup().get()
            SettingsReturnTarget.markEntry(activity)
            activity.finish()
            assertEquals(SettingsActivity.RESULT_CLOSE_NO_CC, shadowOf(activity).resultCode)
        } finally {
            com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.resetForTest()
        }
    }

    @Test fun `CONTROL - a bare finish from the Control Center path keeps its old result`() {
        val activity = Robolectric.buildActivity(Activity::class.java, ccIntent()).setup().get()
        SettingsReturnTarget.markEntry(activity)
        activity.finish()
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
    }
}
