package com.dashieapp.Dashie.halite.devicefacts

import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-281 / K4: the batteryless-model list must actually suppress the battery row.
 *
 * John, verbatim 2026-10-16: *"there is no battery. it's plugged into the wall."* The KF2150's ROM
 * fakes a complete, self-consistent gauge, so no probe can see through it — the list is the only
 * available answer, which makes the list itself the thing that must not rot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatteryPresenceTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    /**
     * 🔑 VACUITY GUARD — without this, an EMPTY array would make every "listed model is
     * suppressed" assertion below pass for the wrong reason, forever.
     */
    @Test
    fun `CONTROL the model list is non-empty and names the measured device`() {
        val listed = context.resources.getStringArray(R.array.models_without_battery)
        assertTrue("models_without_battery is EMPTY — every suppression leg below would be vacuous",
            listed.isNotEmpty())
        assertTrue("the one device actually measured (KF2150) must be in the list, else the fix " +
            "does not reach the device it was written for: ${listed.toList()}",
            listed.any { it.equals("KF2150", ignoreCase = true) })
    }

    @Test
    fun `a listed model is recognised as batteryless`() {
        assertTrue("KF2150 is listed and must match",
            BatteryPresence.knownBatterylessModel(context, "KF2150"))
    }

    @Test
    fun `the match is case-insensitive, as the resource comment promises`() {
        assertTrue("lower case must match — Build.MODEL casing varies by ROM",
            BatteryPresence.knownBatterylessModel(context, "kf2150"))
    }

    /**
     * 🔴 THE POSITIVE CONTROL. Without it, hardwiring `knownBatterylessModel` to `true` would pass
     * every other leg in this file — and would hide the battery row on EVERY device, which is the
     * costlier direction (a real battery made invisible, rather than a phantom one shown).
     */
    @Test
    fun `CONTROL an unlisted model is NOT suppressed by the list`() {
        assertFalse("a Samsung tablet with a real battery must not be caught by the list",
            BatteryPresence.knownBatterylessModel(context, "SM-X200"))
        assertFalse("an empty Build.MODEL must not match anything",
            BatteryPresence.knownBatterylessModel(context, ""))
    }

    /** End to end: a listed model gets no battery row, whatever the lying HAL says. */
    @Test
    fun `hasRealBattery is false for a listed model regardless of the HAL`() {
        org.robolectric.util.ReflectionHelpers.setStaticField(
            android.os.Build::class.java, "MODEL", "KF2150")
        assertFalse("the model list must win over every probe — that is the whole point of it",
            BatteryPresence.hasRealBattery(context))
    }
}
