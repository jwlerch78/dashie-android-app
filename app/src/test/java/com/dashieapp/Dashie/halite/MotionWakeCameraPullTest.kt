package com.dashieapp.Dashie.halite

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-038: the guarded pull must never overwrite a working saved `true` with an early `false` (A s196, O).
 *
 * `publish` writes the REAL persisted flag (`SleepPreferences.motionWakeCameraActive`) — the same field
 * `DashieServiceManager.setMotionWakeCameraActive()` persists — so "prefs flag unchanged" is read off
 * SharedPreferences, not off a counter. What this does NOT cover: that CoreComponentInit calls the pull
 * before `startServiceIfNeeded()`, and that the device then applies the camera type. Those are the device
 * legs (X, Samsung): `refreshCameraFgsType: applying includeCamera=true`, and no `code=5` on background.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MotionWakeCameraPullTest {

    private lateinit var prefs: HalitePreferences
    private var skipped = 0

    @Before fun setup() {
        prefs = HalitePreferences(ApplicationProvider.getApplicationContext())
        skipped = 0
    }

    private fun pull(isSetUp: Boolean, live: Boolean) = MotionWakeCameraPull.pull(
        isSetUp = isSetUp,
        liveCameraActive = { live },
        publish = { active -> prefs.sleep.motionWakeCameraActive = active },
        onSkipped = { skipped++ },
    )

    @Test
    fun `🔴 motion wake not set up - nothing is published and the Samsung's saved true survives`() {
        prefs.sleep.motionWakeCameraActive = true   // the working case: its only start path
        val published = pull(isSetUp = false, live = false)
        assertFalse("an early pull must publish nothing", published)
        assertTrue(
            "the saved flag was overwritten with the early false - this manufactures the M11 bug on a working device",
            prefs.sleep.motionWakeCameraActive
        )
        assertEquals("the skip must be logged, not silent", 1, skipped)
    }

    @Test
    fun `motion wake set up in camera mode - the live true reaches the persisted flag (the M11 recovery)`() {
        prefs.sleep.motionWakeCameraActive = false   // the M11's stale flag
        assertTrue(pull(isSetUp = true, live = true))
        assertTrue(prefs.sleep.motionWakeCameraActive)
        assertEquals(0, skipped)
    }

    @Test
    fun `motion wake set up and NOT using the camera - a real false still publishes`() {
        prefs.sleep.motionWakeCameraActive = true
        assertTrue(pull(isSetUp = true, live = false))
        assertFalse("a set-up manager's false is the truth and must still get through", prefs.sleep.motionWakeCameraActive)
    }
}
