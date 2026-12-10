package com.dashieapp.Dashie.halite.settings

import com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G3 — the Sports page deep link asks the alpha decision first (release gate, O -3d 2026-09-14).
 *
 * The defect: `SettingsActivity` refused `sports` only through `isHidden("sports")`, which FAILS OPEN — it
 * refuses nothing until JS syncs, and nothing after a sync that predates the `sports` feature_access row (the
 * stale / old-sync case). The gate below takes only the access level, so neither case can open the page.
 */
class SettingsPageGateTest {

    private val sports = SettingsPageGate.PAGE_SPORTS

    @Test fun `🔴 unsynced cold boot - the Sports page is refused`() {
        assertNotNull("access level '' ⇒ refused", SettingsPageGate.refusal(sports, ""))
    }

    @Test fun `🔴 beta - the Sports page is refused whatever hidden_features says`() {
        assertNotNull(SettingsPageGate.refusal(sports, FeatureVisibilityPreferences.ACCESS_LEVEL_BETA))
    }

    @Test fun `🔴 standard - the Sports page is refused`() {
        assertNotNull(SettingsPageGate.refusal(sports, FeatureVisibilityPreferences.ACCESS_LEVEL_STANDARD))
    }

    @Test fun `🔴 the refusal names the access level, so the DROP line is readable`() {
        val reason = SettingsPageGate.refusal(sports, FeatureVisibilityPreferences.ACCESS_LEVEL_BETA)
        assertTrue("reason: $reason", reason?.contains("beta") == true)
    }

    @Test fun `alpha opens the Sports page`() {
        assertNull(SettingsPageGate.refusal(sports, FeatureVisibilityPreferences.ACCESS_LEVEL_ALPHA))
    }

    @Test fun `CONTROL - a page this gate does not own is never refused`() {
        assertNull("display is not an alpha page", SettingsPageGate.refusal("display", ""))
    }
}
