package com.dashieapp.Dashie.halite.settings.schema.wiring

import android.content.Context
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.openWakeCalibrationDialog
import com.dashieapp.Dashie.halite.settings.schema.SettingsCallbackRegistry
import com.dashieapp.Dashie.halite.sidebar.LightWakeCalibrationDialog
import com.dashieapp.Dashie.halite.sidebar.SoundWakeCalibrationDialog

/**
 * The three "calibrate how this device notices you" actions, in one place.
 *
 * ## Why they moved out of SettingsCallbackWiring (board D-027, 2026-09-21)
 *
 * That file is **1891 lines** against a Wiring/Registry target of 300–500 and a max of 800 — it is
 * grandfathered in `file-size-baseline.txt` with ~0 headroom, and adding the six lines for the
 * brightness action put it over and failed `checkFileSizes`. The gate's own rule is *"shrink the
 * file instead"* of raising a budget, so the three related registrations came here rather than one
 * being wedged in beside them.
 *
 * Grouping them is the point, not a side effect: camera, face and brightness are the same kind of
 * thing, and the next calibration belongs here too.
 *
 * ⚠️ **They are not symmetric, and that asymmetry is load-bearing.** Camera and face must
 * `finish()` Settings and broadcast to MainActivity, because the calibration needs the CAMERA and
 * the camera lives there. Brightness needs neither camera nor activity, so it opens **in place** —
 * no round trip, nothing to lose between two activities. Do not "tidy" the third to match the
 * other two; it would add a failure mode to buy consistency.
 */
object WakeCalibrationWiring {

    fun register(registry: SettingsCallbackRegistry, context: Context) {
        registry.register("openMotionCalibration") {
            (context as? SettingsActivity)?.openWakeCalibrationDialog("camera")
        }

        registry.register("openFaceCalibration") {
            (context as? SettingsActivity)?.openWakeCalibrationDialog("face")
        }

        // D-027. Hidden unless the device actually runs the light path — see
        // WakeModePageSchema.isCalibratableBrightnessMode. This is the belt to that braces: if the
        // action is ever reached on a proximity device, the dialog's own isAvailable() guard and
        // its no-light-sensor DROP keep it from opening a control that cannot do anything.
        registry.register("openBrightnessCalibration") {
            val activity = context as? SettingsActivity ?: return@register
            // 🔴 REFRESH THE PAGE ON CLOSE. The row's value comes from a getter
            // (`display.brightnessWakeLuxDisplay` → "${screensaver.brightnessWakeLux} lux"), which
            // is only re-read when the fragment refreshes. Without this the row kept showing the
            // OLD number after a successful save — indistinguishable from the save failing, and
            // one of the three separate reasons "it's not saving" was true on 2026-09-22.
            LightWakeCalibrationDialog.show(activity) {
                activity.supportFragmentManager.fragments.forEach {
                    (it as? com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment)?.refresh()
                }
            }
        }

        // Voice (sound level) wake. In place, like brightness: it needs the mic, not the camera. Without
        // the mic permission the graph would sit on "listening…" forever, so ask first; the user taps
        // Calibrate again once granted.
        registry.register("openSoundCalibration") {
            val activity = context as? SettingsActivity ?: return@register
            if (androidx.core.content.ContextCompat.checkSelfPermission(activity, android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                android.util.Log.w("WakeCalibration", "DROP: sound calibration needs the mic permission — requesting")
                androidx.core.app.ActivityCompat.requestPermissions(   // D-232: notifications ride along
                    activity, com.dashieapp.Dashie.halite.screensaver.ScreenWakeNotifications.withNotifications(activity, arrayOf(android.Manifest.permission.RECORD_AUDIO)), 4712)
                return@register
            }
            SoundWakeCalibrationDialog.show(activity) {
                activity.supportFragmentManager.fragments.forEach {
                    (it as? com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment)?.refresh()
                }
            }
        }
    }
}
