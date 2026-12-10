package com.dashieapp.Dashie.halite.sidebar

import android.app.Activity
import android.app.AlertDialog
import android.util.Log
import android.view.MotionEvent
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences
import com.dashieapp.Dashie.halite.screensaver.SoundWakeMonitor
import kotlin.math.roundToInt

/**
 * Calibrate how loud sound must get (dB above the room's own floor) to wake the screen in
 * Voice (sound level) mode. Same screen as [LightWakeCalibrationDialog] — same layout, same
 * [MotionGraphView], same drag-the-line / slider / ± controls — so the two calibrations look and
 * behave alike (John, 2026-09-14: reuse the camera-motion graph rather than invent a new control).
 *
 * The graph plots exactly what [SoundWakeMonitor] compares — level above the floor — fed by the
 * live monitor itself, not a second copy of the rule. Opening it starts the monitor (and the mic,
 * if voice is off) even when Voice is not the chosen mode yet, so a user can calibrate before
 * committing; closing it hands the mic back. Opens in place, like the light calibration: no camera,
 * no activity round trip.
 */
object SoundWakeCalibrationDialog {

    private const val TAG = "SoundWakeCalib"
    private const val MIN_DB = 3
    private const val MAX_DB = 40

    /**
     * Axis follows the threshold (see LightWakeCalibrationDialog.graphCeiling), but never below 50 dB:
     * normal speech at ~1 m read +42 dB on the Samsung (2026-10-03), and at the 15 dB default a 2.5×
     * ceiling (37) clipped it flat — the user could not see how far above the line their voice was.
     */
    private fun graphCeiling(thresholdDb: Int): Double = maxOf(thresholdDb * 2.5, 50.0)

    fun show(activity: Activity, onDismiss: () -> Unit = {}) {
        val monitor = SoundWakeMonitor.instance
        if (monitor == null) {
            Log.w(TAG, "DROP: no SoundWakeMonitor — calibration cannot be shown")
            onDismiss()
            return
        }
        val prefs = ScreensaverPreferences(activity)

        val view = activity.layoutInflater.inflate(R.layout.dialog_light_wake_picker, null)
        view.findViewById<TextView>(R.id.lightCalibTitle).text = "Voice Wake Sensitivity"
        view.findViewById<TextView>(R.id.lightCalibHint).text =
            "Talk from where people usually stand. The line shows how far sound rises above the " +
                "room's background; the screen wakes when it stays above the threshold."
        val graph = view.findViewById<MotionGraphView>(R.id.lightGraph)
        val bar = view.findViewById<SeekBar>(R.id.lightThresholdBar)
        val valueText = view.findViewById<TextView>(R.id.lightThresholdValue)
        bar.max = MAX_DB - MIN_DB

        var threshold = prefs.soundWakeDb
        var wouldWake = false
        var settling = true

        fun render() {
            threshold = threshold.coerceIn(MIN_DB, MAX_DB)
            monitor.setCalibrationThreshold(threshold)
            graph.setScale(graphCeiling(threshold)) { "${it.roundToInt()} dB" }
            graph.setThresholdValue(threshold.toDouble())
            valueText.text = when {
                settling -> "$threshold dB · listening to the room…"
                wouldWake -> "$threshold dB · would wake now"
                else -> "$threshold dB"
            }
            if (bar.progress != threshold - MIN_DB) bar.progress = threshold - MIN_DB
        }
        render()

        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) { threshold = progress + MIN_DB; render() }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        view.findViewById<Button>(R.id.lightThresholdMinus).setOnClickListener { threshold -= 1; render() }
        view.findViewById<Button>(R.id.lightThresholdPlus).setOnClickListener { threshold += 1; render() }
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

        // Live feed from the monitor's own thread → UI thread.
        monitor.beginCalibration { level, wake ->
            activity.runOnUiThread {
                val changed = settling != (level == null) || wouldWake != wake
                settling = level == null
                wouldWake = wake
                if (level != null) graph.addDataPoint(level.coerceAtLeast(0.0))
                if (changed) render()
            }
        }

        val dialog = AlertDialog.Builder(activity).setView(view).setCancelable(true).create()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes?.apply { dimAmount = 0.5f }
        }

        // ONE release, on dismiss: every exit (Save, Cancel, BACK, tap-outside) ends here, so the
        // mic cannot be left running by a path someone forgot to wire.
        dialog.setOnDismissListener {
            monitor.endCalibration()
            Log.i(TAG, "Sound calibration closed — monitor back to the chosen mode")
            onDismiss()
        }
        view.findViewById<Button>(R.id.lightCalibCancel).setOnClickListener {
            Log.i(TAG, "Sound calibration CANCELLED — threshold left at ${prefs.soundWakeDb} dB")
            dialog.dismiss()
        }
        view.findViewById<Button>(R.id.lightCalibDone).setOnClickListener {
            prefs.soundWakeDb = threshold
            Log.i(TAG, "Sound wake threshold SAVED — requested $threshold, stored ${prefs.soundWakeDb} dB")
            dialog.dismiss()
        }
        dialog.show()
    }
}
