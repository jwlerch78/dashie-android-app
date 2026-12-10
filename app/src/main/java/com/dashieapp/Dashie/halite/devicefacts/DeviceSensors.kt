package com.dashieapp.Dashie.halite.devicefacts

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.util.Log

/**
 * Which motion-ish sensors does this device physically have? (K5)
 *
 * 🔴 THE ONE PLACE THESE TWO SENSORS ARE READ. Before this, `TYPE_LIGHT` / `TYPE_PROXIMITY` were
 * looked up in two places that answered DIFFERENT questions, and a third was about to be added:
 *   • `LightWakeCalibrationDialog.isAvailable:74-79` — `hasLight && !hasProximity`
 *   • `MotionWakeManager:265-282`                   — proximity FIRST, light FALLBACK, NONE if neither
 *
 * 🔑 AND THE TWO QUESTIONS ARE GENUINELY DIFFERENT, which is why this exposes the READS and not one
 * boolean. A single flag cannot serve both:
 *   • **CALIBRATABILITY** = `hasLight && !hasProximity`. Proximity wins in `MotionWakeManager`, so a
 *     device with BOTH never runs the light path and has nothing to calibrate.
 *   • **AVAILABILITY**    = `hasProximity || hasLight`. Brightness wake works off EITHER.
 * ⚠️ They disagree on exactly one device shape — **light + proximity** — where the wake mode must be
 * OFFERED and the calibration section must be HIDDEN. Filtering the wake mode with the
 * *calibratability* predicate would hide a mode that works perfectly there. That is the regression
 * this file exists to prevent, and it is not hypothetical: it is what "share the existing
 * predicate" produces if you share the boolean instead of the reads.
 *
 * ⚠️ NO SIDE EFFECTS, DELIBERATELY. A Settings schema asks these while rendering a page. Nothing
 * here constructs `LightSensorBrightnessController` or registers a listener — `getDefaultSensor` is
 * a pure lookup. A visibility question must not touch power management.
 *
 * 🔑 FAIL-CLOSED IS JUSTIFIED HERE ON ITS OWN EVIDENCE — do NOT read the hedge in
 * [BatteryPresence] across. That file is agnostic because the battery HAL FORGES values. **The
 * sensor enumeration provably works**: HW measured the Kingtop listing **8 sensors correctly**
 * (accelerometer, gravity, linear-accel, game-rot-vector, geomag-rot-vector, wake-gesture,
 * device-orientation, uncalibrated-accel) while omitting LIGHT and PROXIMITY, and the Fire HD 10
 * listing LIGHT. So an absent sensor here is a **real negative**, not an unreadable one — HW
 * produced that control without being asked, and it is the whole difference between this predicate
 * and the battery one. Two predicates in one package with opposite epistemic standing is fine as
 * long as each says why.
 */
object DeviceSensors {
    private const val TAG = "DeviceSensors"

    fun hasLight(context: Context): Boolean = has(context, Sensor.TYPE_LIGHT, "light")

    fun hasProximity(context: Context): Boolean = has(context, Sensor.TYPE_PROXIMITY, "proximity")

    /**
     * Can the Brightness wake mode function at all? Mirrors the decision inside
     * `MotionWakeManager.fallbackToSensorDetection()`: proximity first, light as fallback,
     * `DetectionMode.NONE` when neither exists.
     *
     * ⚠️ SCOPED TO THAT BRANCH, NOT TO THE MANAGER — an earlier version of this comment read as
     * though it described the manager's mode overall, which is wrong and is a misreading someone
     * would act on (O caught it). `DetectionMode` has **six** values, and **CAMERA and FACE are
     * chosen EARLIER** (`MotionWakeManager:200`, `:203`), before this branch is reached. So
     * "`NONE` when neither sensor exists" is true **of the sensor-fallback branch** and false of
     * the manager, which can be in CAMERA, FACE or RTSP with no light or proximity sensor at all.
     * ⇒ nothing here answers "what mode is the manager in"; do not wire anything to it as if it did.
     */
    fun brightnessWakeCanWork(context: Context): Boolean =
        hasProximity(context) || hasLight(context)

    /**
     * Can the user CALIBRATE the brightness threshold? Only with a light sensor and NO proximity
     * sensor, because proximity wins and the light path never runs otherwise. Deliberately a
     * different question from [brightnessWakeCanWork]; see the class doc.
     */
    fun brightnessWakeIsCalibratable(context: Context): Boolean =
        hasLight(context) && !hasProximity(context)

    private fun has(context: Context, type: Int, name: String): Boolean {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (sm == null) {
            // Not "no sensor" — "cannot tell". Fail closed, but say which it was, because the two
            // produce the same UI and only this line distinguishes them afterwards.
            Log.w(TAG, "DROP: SENSOR_CHECK no SensorManager — treating $name as absent")
            return false
        }
        return sm.getDefaultSensor(type) != null
    }
}
