package com.dashieapp.Dashie.halite.screensaver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * K5 follow-up (X found it at source, 2026-10-16): a sensorless device whose stored wake mode is
 * already `brightness` rendered the Wake Mode chooser with NOTHING checked, because the schema
 * hides that row and the stored value was reported unvalidated.
 *
 * 🔑 **The first leg here FAILS against the pre-fix behavior** (which reported the stored value
 * verbatim), so it is a regression test and not a restatement of the implementation.
 *
 * ⚠️ What these legs CANNOT see: whether `DeviceSensors.brightnessWakeCanWork` answers correctly
 * on real hardware, and whether the chooser actually renders a checkmark. The capability arrives
 * as a Boolean precisely so this file cannot accidentally assert against the host's sensors —
 * `DeviceSensorsTest` owns the predicate, and the rendering needs a device.
 */
class WakeModeAvailabilityTest {

    @Test
    fun `brightness on a device with neither sensor is reported as touch`() {
        assertEquals(
            WakeModes.TOUCH,
            WakeModeAvailability.effective(WakeModes.BRIGHTNESS, brightnessCanWork = false)
        )
    }

    @Test
    fun `brightness is kept on a device that has a sensor`() {
        // The positive control. If this ever goes red the fix has become a blanket disable and
        // every brightness-wake user has silently lost the feature — the costlier direction.
        assertEquals(
            WakeModes.BRIGHTNESS,
            WakeModeAvailability.effective(WakeModes.BRIGHTNESS, brightnessCanWork = true)
        )
    }

    @Test
    fun `every other mode is untouched by an absent brightness sensor`() {
        // Camera, Face and Voice do not use the light or proximity sensor, so a sensorless device
        // must keep them. A fix that gated on "any sensor missing" would break these.
        for (mode in listOf(WakeModes.CAMERA, WakeModes.FACE, WakeModes.VOICE, WakeModes.TOUCH)) {
            assertEquals(mode, WakeModeAvailability.effective(mode, brightnessCanWork = false))
            assertEquals(mode, WakeModeAvailability.effective(mode, brightnessCanWork = true))
        }
    }

    @Test
    fun `an unknown mode is reported verbatim rather than rewritten`() {
        // Availability is not validation. Silently mapping an unrecognised value to TOUCH would
        // hide a real drift bug (a mode added to one surface and not another) behind a working UI.
        assertEquals("some-future-mode", WakeModeAvailability.effective("some-future-mode", false))
    }

    @Test
    fun `isDowngraded agrees with effective, and is false whenever nothing changed`() {
        // The log line is driven by isDowngraded, so a disagreement between the two would either
        // silence the DROP or emit it on every healthy read.
        assertTrue(WakeModeAvailability.isDowngraded(WakeModes.BRIGHTNESS, false))
        assertFalse(WakeModeAvailability.isDowngraded(WakeModes.BRIGHTNESS, true))
        assertFalse(WakeModeAvailability.isDowngraded(WakeModes.CAMERA, false))
        assertFalse(WakeModeAvailability.isDowngraded(WakeModes.TOUCH, false))
    }

    @Test
    fun `touch and disabled are the same value, so the downgrade target is reachable`() {
        // Asserts this test's own premise: WakeModes.TOUCH is an alias of MOTION_WAKE_DISABLED.
        // If they ever diverge, the downgrade would point at a mode the chooser does not list and
        // the page would be just as blank as before the fix — the bug wearing a new hat.
        assertEquals(ScreensaverPreferences.MOTION_WAKE_DISABLED, WakeModes.TOUCH)
        assertTrue(WakeModes.ALL.any { it.value == WakeModes.TOUCH })
    }
}
