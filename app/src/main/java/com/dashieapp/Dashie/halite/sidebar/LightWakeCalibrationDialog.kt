package com.dashieapp.Dashie.halite.sidebar

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import android.view.MotionEvent
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.LightWakeRule
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences
import kotlin.math.roundToInt

/**
 * Calibrate the lux change that wakes the screen in Brightness Sensor mode (board D-027).
 *
 * ## Why this exists
 *
 * Atif, 2026-09-11: *"the sensor isn't currently picking up the small changes when I move in front
 * of it… Is there a way to adjust the sensitivity"* — and his own diagnosis was right. The wake
 * threshold was `lightChangeThreshold = 50f` in `MotionWakeManager`, assigned once and settable
 * from nowhere. A hand crossing a sensor moves ambient light a few lux; a flashlight moves it
 * hundreds. His video is the control that proved it was the THRESHOLD and not the sensor: with
 * Dashie owning brightness, his hand visibly changed the screen brightness while the screensaver
 * stayed up. He asked for *"a calibration slider or even a numerical input box"*.
 *
 * ## Why a graph and not a picker
 *
 * John rejected a named-step picker (2026-09-14): *"I think we need a drag and drop with
 * sensitivity rather than very high to low and we need a similar sensor reading bar graph like we
 * have with the camera sensitivity interface"*, then *"a line graph … to be consistent and reuse
 * what we have with our camera motion"*. So this reuses [MotionGraphView] rather than drawing its
 * own, and plots **`abs(lux − restingLevel)`** — the exact quantity the wake rule compares, not
 * raw lux. A graph of raw lux would look plausible and be the wrong number.
 *
 * ## Two things worth knowing before changing it
 *
 * 📌 Unlike the camera calibration this opens **in place**. That one has to `finish()` Settings and
 * broadcast to MainActivity because it needs the camera; the light sensor needs neither camera nor
 * activity, so there is no round trip to go wrong.
 *
 * ⚠️ **This control is hidden when the device has a proximity sensor**, and the reason is not
 * cosmetic: `MotionWakeManager.fallbackToSensorDetection()` picks PROXIMITY first and the user's
 * choice never enters that function, so on those devices the light path never runs and this
 * threshold is never read. Showing a slider that cannot do anything is worse than showing none.
 * Reversing proximity-first is deferred to 1.1.6, to be decided on the wake telemetry that ships
 * with this change rather than on reasoning.
 */
object LightWakeCalibrationDialog {

    private const val TAG = "LightWakeCalib"

    /**
     * The Y-axis follows the THRESHOLD rather than the setting's 1..500 range.
     *
     * 🔴 A fixed 500-lux ceiling was the first version and it was useless for the case this
     * dialog exists for. Atif's complaint is that a HAND does not register — a hand moves ambient
     * light a few lux, which on a 0..500 axis is a flat line pinned to zero. Seen on the device:
     * the trace sat on the baseline with nothing to read.
     *
     * Scaling to 4× the threshold puts the line the user is dragging at a quarter height, keeps
     * their working range legible at any setting, and re-scales as they drag. The floor of 20
     * stops the axis collapsing at very low thresholds.
     */
    private fun graphCeiling(thresholdLux: Int): Double = maxOf(thresholdLux * 4.0, 20.0)

    /** Does this device ever run the light path? See the class doc. */
    /**
     * K5: same answer, one reader. The `TYPE_LIGHT`/`TYPE_PROXIMITY` lookups moved to
     * [com.dashieapp.Dashie.halite.devicefacts.DeviceSensors], which is now the only place those two
     * sensors are read — because the Wake Mode picker needs a DIFFERENT question off the same reads
     * (`hasProximity || hasLight`, availability) and one boolean cannot serve both.
     */
    fun isAvailable(context: Context): Boolean =
        com.dashieapp.Dashie.halite.devicefacts.DeviceSensors.brightnessWakeIsCalibratable(context)

    fun show(activity: Activity, onDismiss: () -> Unit = {}) {
        val prefs = ScreensaverPreferences(activity)
        val sensorManager = activity.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (lightSensor == null) {
            Log.w(TAG, "DROP: no light sensor — calibration cannot be shown on this device")
            onDismiss()
            return
        }

        val view = activity.layoutInflater.inflate(R.layout.dialog_light_wake_picker, null)
        val graph = view.findViewById<MotionGraphView>(R.id.lightGraph)
        val bar = view.findViewById<SeekBar>(R.id.lightThresholdBar)
        val valueText = view.findViewById<TextView>(R.id.lightThresholdValue)

        var threshold = prefs.brightnessWakeLux

        fun render() {
            threshold = threshold.coerceIn(1, 500)
            graph.setScale(graphCeiling(threshold)) { "${it.roundToInt()} lux" }
            graph.setThresholdValue(threshold.toDouble())
            valueText.text = "$threshold lux"
            if (bar.progress != threshold - 1) bar.progress = threshold - 1
        }
        render()

        // ── the three ways to set the same number ────────────────────────────────────────────
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) { threshold = progress + 1; render() }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        view.findViewById<Button>(R.id.lightThresholdMinus).setOnClickListener { threshold -= 1; render() }
        view.findViewById<Button>(R.id.lightThresholdPlus).setOnClickListener { threshold += 1; render() }
        // Drag the line itself. valueAtY lives on the graph so this cannot drift from the y
        // mapping onDraw uses — the line lands where the finger is.
        graph.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    threshold = graph.valueAtY(event.y).roundToInt(); render()
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                else -> { v.performClick(); true }
            }
        }

        // ── the live feed ────────────────────────────────────────────────────────────────────
        // 🔴 The whole rule — resting level, delta, AND the re-anchor — comes from ONE
        // LightWakeRule.Tracker, the same type MotionWakeManager drives. An earlier version shared
        // only delta()/wakes() and kept its own `restingLux`, assigned once and never re-anchored;
        // that is the flat trace parked just under the threshold John reported on 2026-09-22. The
        // tracker's threshold argument must be the LIVE slider value, not the stored one, so the
        // graph re-anchors on the crossing the user is currently choosing.
        val tracker = LightWakeRule.Tracker()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val r = tracker.observe(event.values[0], threshold.toFloat()) ?: return
                graph.addDataPoint(r.delta.toDouble())
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sensorManager.registerListener(listener, lightSensor, SensorManager.SENSOR_DELAY_UI)

        val dialog = AlertDialog.Builder(activity).setView(view).setCancelable(true).create()

        // Chrome matched to the camera calibration dialog (John, 2026-09-22): the layout carries
        // dialog_background, so the window itself must be transparent or the theme paints a second
        // card behind it, and FLAG_DIM_BEHIND is what darkens the dashboard while this is up.
        // Same two lines as DialogPickers' motion-wake dialog — see dialog_motion_wake_picker.xml.
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes?.apply { dimAmount = 0.5f }
        }

        // 🔴 ONE UNREGISTER, ON DISMISS. Every exit — Done, Cancel, BACK, tap-outside — ends in
        // dismiss, so the sensor cannot be left streaming by a path someone forgets to wire.
        // Registering a sensor and leaking the listener is how a calibration screen turns into a
        // background battery drain nobody attributes to it.
        dialog.setOnDismissListener {
            sensorManager.unregisterListener(listener)
            Log.i(TAG, "Light calibration closed — sensor listener unregistered")
            onDismiss()
        }

        view.findViewById<Button>(R.id.lightCalibCancel).setOnClickListener {
            Log.i(TAG, "Brightness calibration CANCELLED — threshold left at ${prefs.brightnessWakeLux} lux")
            dialog.dismiss()
        }
        view.findViewById<Button>(R.id.lightCalibDone).setOnClickListener {
            prefs.brightnessWakeLux = threshold
            // Read it BACK rather than logging what we meant to write: the setter clamps to 1..500,
            // and a log of the intended value cannot tell a save that worked from one that did not.
            Log.i(TAG, "Brightness wake threshold SAVED — requested $threshold, stored ${prefs.brightnessWakeLux} lux")
            dialog.dismiss()
        }

        dialog.show()
    }
}
