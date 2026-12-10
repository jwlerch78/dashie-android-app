package com.dashieapp.Dashie.halite.sidebar

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSensor
import android.widget.Button
import com.dashieapp.Dashie.R

/**
 * Board D-027 — the brightness wake threshold and its calibration dialog.
 *
 * Atif's report, and his own diagnosis was right: *"the sensor isn't currently picking up the small
 * changes when I move in front of it"*, while a flashlight woke it every time. The threshold was
 * `lightChangeThreshold = 50f` in MotionWakeManager — assigned once, settable from nowhere.
 *
 * These legs cover the three things that would go wrong QUIETLY:
 *  · the default must be 5 lux, and a value the user already chose must still beat it;
 *  · the live sensor feed must be released, because a leak looks exactly like nothing;
 *  · the control must be hidden where it cannot work (proximity-first — see the dialog's doc).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LightWakeCalibrationDialogTest {

    private lateinit var activity: Activity
    private lateinit var prefs: ScreensaverPreferences

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).create().get()
        prefs = ScreensaverPreferences(activity)
    }

    private fun sensorManager(): SensorManager =
        activity.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private fun addSensor(type: Int) {
        shadowOf(sensorManager()).addSensor(ShadowSensor.newInstance(type))
    }

    /** Robolectric tracks listeners, not per-sensor registrations — one feed is all this dialog opens. */
    private fun feedIsOpen(): Boolean = shadowOf(sensorManager()).listeners.isNotEmpty()

    // ── the upgrader ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `the default is 3 lux — the shipped 50 was the defect, not the baseline`() {
        // ⚠️ THIS LEG WAS INVERTED ON PURPOSE (2026-09-22). It used to assert 50 and call it
        // "what every shipped device runs", i.e. it defended the bug: 50 lux is the value Atif's
        // hand could never cross. So "an upgrade must not move" was asserting "stay broken".
        //
        // 50 → 5 → 3. The first step had a MEASURABLE rationale (at 50 the feature could not fire
        // at all). The second is John's tuning judgement from his own room, 2026-09-23: *"i think
        // default should also go down to 3 lux"*, alongside *"i'm testing it and it seems to
        // work"*. Do not go looking for the measurement behind 3 — there isn't one, and there
        // shouldn't be: "does it notice me walking past" varies by room, sensor and mounting, and
        // he is the only person who can judge it.
        //
        // Still not 1: 1 lux is the sensor's noise floor and false-wakes over a day (he tried it).
        assertEquals(
            "3 lux is below the scale of a person's shadow, deliberately. 50 is the scale of a " +
                "flashlight, which is why a flashlight woke Atif's panel and his hand never did. " +
                "If false wakes get reported, 5 is the tested step back up.",
            3, prefs.brightnessWakeLux
        )
    }

    @Test
    fun `a value the user already chose still beats the new default`() {
        // The other half of changing a default: an upgrader who had already tuned this must not
        // be re-tuned by us. Only an install that never set it gets the 5.
        prefs.brightnessWakeLux = 80
        assertEquals(
            "a stored threshold is the user's decision and outranks any default we ship",
            80, prefs.brightnessWakeLux
        )
    }

    @Test
    fun `the stored value round-trips and clamps to a usable range`() {
        prefs.brightnessWakeLux = 12
        assertEquals(12, prefs.brightnessWakeLux)
        prefs.brightnessWakeLux = 0      // below a cheap sensor's noise floor
        assertEquals(1, prefs.brightnessWakeLux)
        prefs.brightnessWakeLux = 9999   // past here only direct light crosses it
        assertEquals(500, prefs.brightnessWakeLux)
    }

    // ── where the control may appear ─────────────────────────────────────────────────────────

    @Test
    fun `THE PROXIMITY TRAP — unavailable when the device has a proximity sensor`() {
        addSensor(Sensor.TYPE_LIGHT)
        addSensor(Sensor.TYPE_PROXIMITY)
        assertFalse(
            "fallbackToSensorDetection() picks PROXIMITY first and the user's mode choice never " +
                "enters it, so the light path never runs here and this threshold is never read",
            LightWakeCalibrationDialog.isAvailable(activity)
        )
    }

    @Test
    fun `🔒 CONTROL — available on a light-only device (Atif's Onn)`() {
        addSensor(Sensor.TYPE_LIGHT)
        assertTrue(
            "without this leg the one above passes equally on a build where isAvailable always " +
                "returns false, which would hide the feature from everyone",
            LightWakeCalibrationDialog.isAvailable(activity)
        )
    }

    @Test
    fun `unavailable with no light sensor at all`() {
        addSensor(Sensor.TYPE_PROXIMITY)
        assertFalse(LightWakeCalibrationDialog.isAvailable(activity))
    }

    // ── saving ───────────────────────────────────────────────────────────────────────────────
    //
    // 🔴 John, 2026-09-22: *"i'm updating the value for the lux threshold and it's not saving when
    // i close the modal."* Confirmed on the device — `brightness_wake_lux` was absent from
    // `dashie_lite_prefs.xml` entirely, so nothing had ever been written. THREE separate causes
    // could each produce that sentence, and these legs pin the two that live here:
    //   1. the primary button said "Done" in borderless style — read as "close", not "commit";
    //   2. the Settings row shows a getter that is only re-read on fragment refresh, so even a
    //      correct save left the OLD number on screen (fixed in WakeCalibrationWiring);
    //   3. MotionWakeManager captured the threshold at construction, so a saved value changed
    //      nothing until rebuild (fixed there, pinned by the getter leg below).

    @Test
    fun `Save writes the threshold to preferences`() {
        addSensor(Sensor.TYPE_LIGHT)
        prefs.brightnessWakeLux = 5
        LightWakeCalibrationDialog.show(activity)
        shadowOf(Looper.getMainLooper()).idle()

        // Driven with the +/- buttons, not the SeekBar: Robolectric's setProgress() does not
        // deliver fromUser=true, so a SeekBar-driven leg silently leaves the value untouched and
        // then "passes" against a save that wrote the ORIGINAL number. It measured its own driver.
        val dialog = ShadowDialog.getLatestDialog()
        val plus = dialog.findViewById<Button>(R.id.lightThresholdPlus)
        repeat(7) { plus.performClick() }   // 5 + 7 = 12 lux
        dialog.findViewById<Button>(R.id.lightCalibDone).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            "the whole point of the dialog: the number the user picked must survive it",
            12, prefs.brightnessWakeLux
        )
    }

    @Test
    fun `🔒 Cancel does NOT write — the control that stops Save passing trivially`() {
        addSensor(Sensor.TYPE_LIGHT)
        prefs.brightnessWakeLux = 5
        LightWakeCalibrationDialog.show(activity)
        shadowOf(Looper.getMainLooper()).idle()

        val dialog = ShadowDialog.getLatestDialog()
        val plus = dialog.findViewById<Button>(R.id.lightThresholdPlus)
        repeat(7) { plus.performClick() }
        dialog.findViewById<Button>(R.id.lightCalibCancel).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            "without this leg, a dialog that wrote on EVERY exit would pass the Save leg too",
            5, prefs.brightnessWakeLux
        )
    }

    @Test
    fun `🔒 the wake path reads the threshold LIVE, not once at construction`() {
        // Behavioural legs above cannot see this: the save is correct and the running manager
        // still compares against the old number, which is "it isn't saving" from where the user
        // stands. Anchored to the declaration, so re-capturing it fails here.
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/halite/MotionWakeManager.kt").readText()
        assertTrue(
            "MotionWakeManager must expose lightChangeThreshold as a GETTER. A `val … = prefs…` " +
                "captures the value at construction and the calibration dialog's save then has no " +
                "effect until the manager is rebuilt.",
            Regex("""private val lightChangeThreshold: Float\s*\n\s*get\(\)""").containsMatchIn(src)
        )
    }

    // ── the leak ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun `the live sensor feed is released when the dialog closes`() {
        addSensor(Sensor.TYPE_LIGHT)
        LightWakeCalibrationDialog.show(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(
            "the dialog must actually be streaming — if it never registered, the assertion below " +
                "would pass on a dialog that does nothing at all",
            feedIsOpen()
        )

        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("the dialog should have been shown", dialog)
        dialog.dismiss()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(
            "a calibration screen that leaves the light sensor registered becomes a background " +
                "drain nobody attributes to it",
            feedIsOpen()
        )
    }
}
