package com.dashieapp.Dashie.halite.kidboot

import com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Dashie Kids has one screensaver mode, `black` (KS-STRUCTURE-dashie-kids-tablet-settings.md §1, O 10-16), answered
 * at the one getter every reader goes through. The family app keeps the stored choice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsScreensaverModeTest {

    private fun prefs() = ScreensaverPreferences(RuntimeEnvironment.getApplication())

    @After fun reset() = KidsSurfaceGate.resetForTest()

    // Positive control: without it, "black" below could just be a stored value. Mutation: drop the null arm ⇒ red.
    @Test fun `the family app reads the stored mode`() {
        KidsSurfaceGate.enabled = { false }
        prefs().screensaverMode = ScreensaverPreferences.SCREENSAVER_MODE_PHOTOS
        assertEquals("photos", prefs().screensaverMode)
    }

    // Mutation: remove fixedScreensaverMode() from the getter ⇒ red.
    @Test fun `Dashie Kids reads black whatever was stored, the default included`() {
        KidsSurfaceGate.enabled = { true }
        assertEquals("black", prefs().screensaverMode)
        prefs().screensaverMode = ScreensaverPreferences.SCREENSAVER_MODE_PHOTOS
        assertEquals("black", prefs().screensaverMode)
    }
}
