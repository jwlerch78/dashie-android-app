package com.dashieapp.Dashie.halite.devicefacts

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSensor

/**
 * K5: the Brightness wake mode must be offered when it can WORK, and the calibration section only
 * when it can be CALIBRATED — two different questions off the same two sensor reads.
 *
 * 🔑 THE WHOLE POINT IS THE CELL WHERE THEY DISAGREE: **light + proximity**, where the mode must be
 * OFFERED and calibration HIDDEN. Filtering the picker with the calibratability predicate — which is
 * what "share the existing predicate" produces if you share the boolean — would hide a wake mode
 * that works perfectly on such a device.
 *
 * ⚠️ NO ATTACHED DEVICE HAS A PROXIMITY SENSOR (O measured: Fire HD 10 = accelerometer + light;
 * Kingtop = 8 sensors, neither light nor proximity). So the two proximity rows below are the ONLY
 * coverage that cell will have, and they are Robolectric, not a device. That is stated rather than
 * inferred from the other arms.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceSensorsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val sm get() = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private fun addLight() = shadowOf(sm).addSensor(ShadowSensor.newInstance(Sensor.TYPE_LIGHT))
    private fun addProximity() = shadowOf(sm).addSensor(ShadowSensor.newInstance(Sensor.TYPE_PROXIMITY))

    /** The Kingtop: neither sensor. The mode is unusable, so it must not be offered. */
    @Test
    fun `neither sensor - mode NOT available and NOT calibratable`() {
        assertFalse("no sensors at all ⇒ brightness wake cannot work",
            DeviceSensors.brightnessWakeCanWork(context))
        assertFalse(DeviceSensors.brightnessWakeIsCalibratable(context))
    }

    /**
     * 🔴 THE POSITIVE CONTROL — the Fire HD 10's shape (light, no proximity). Without this,
     * hardwiring either predicate to `false` would pass every suppression leg and ship a wake mode
     * that is never offered to anyone.
     */
    @Test
    fun `CONTROL light only - mode IS available AND calibratable`() {
        addLight()
        assertTrue("light alone must make the mode available — if this fails the picker hides a " +
            "working mode on every device", DeviceSensors.brightnessWakeCanWork(context))
        assertTrue("light without proximity is the calibratable case",
            DeviceSensors.brightnessWakeIsCalibratable(context))
    }

    /**
     * 🔑 THE DISAGREEMENT CELL, and the reason the two predicates are separate. No bench device can
     * produce this, so this test is its only coverage.
     */
    @Test
    fun `light AND proximity - mode IS available but NOT calibratable`() {
        addLight()
        addProximity()
        assertTrue("proximity wins in MotionWakeManager, but the mode still WORKS ⇒ keep offering it",
            DeviceSensors.brightnessWakeCanWork(context))
        assertFalse("with proximity present the light path never runs, so there is nothing to " +
            "calibrate — this is why the picker must NOT use the calibratable predicate",
            DeviceSensors.brightnessWakeIsCalibratable(context))
    }

    /** Proximity alone: MotionWakeManager's preferred sensor, so the mode works. */
    @Test
    fun `proximity only - mode IS available, not calibratable`() {
        addProximity()
        assertTrue("proximity is MotionWakeManager's FIRST choice, so the mode works without light",
            DeviceSensors.brightnessWakeCanWork(context))
        assertFalse(DeviceSensors.brightnessWakeIsCalibratable(context))
    }

    /**
     * 🔴 THE GATE THE REMAINING MIRROR OWES. `brightnessWakeCanWork` HAND-MIRRORS
     * `MotionWakeManager.fallbackToSensorDetection()`: proximity first, light as fallback, disabled
     * when neither. That duplication is REAL and cannot be removed — the manager stores the
     * `Sensor` OBJECTS and reads `proximitySensor!!.maximumRange`, so it cannot consume booleans.
     *
     * ⚠️ Not a `JS_KOTLIN_CONTRACTS` row: that registry is for CROSS-BOUNDARY (JS↔Kotlin) contracts
     * and this is Kotlin↔Kotlin. Same triage as the `kid_permissions` TS↔SQL defaults — real
     * duplication, wrong registry, **so it owes a GATE instead**, and this is it.
     *
     * If someone changes the manager to require light only, or to stop falling back, the picker
     * would keep offering a mode that no longer works — which is exactly the bug K5 fixed, arriving
     * from the other side.
     *
     * ⚠️ THE COUPLING IS TO THE SENSOR-FALLBACK BRANCH, NOT TO THE MANAGER'S MODE. `DetectionMode`
     * has six values and CAMERA/FACE are chosen earlier (`:200`, `:203`), so a device with no light
     * and no proximity sensor can still be in CAMERA. This gate says nothing about that.
     *
     * 🔴 AND ITS KNOWN BLIND SPOT, stated because a green here must not imply more: an added
     * CONDITION that changes the outcome **without removing either sensor literal** passes this.
     * O measured that this is the LIKELY shape — four of today's changes (D-281, K4, K5, and the
     * pending kid-menu gating) each added or changed a capability condition while leaving the
     * literals in place. ⇒ **the durable fix is to ELIMINATE the mirror, not gate it better**:
     * extract the pure decision as `MotionWakeManager.selectSensorMode(hasProximity, hasLight)`
     * (`DetectionMode` is already a public nested enum, so no new type and no new test seam) and
     * have the schema DERIVE from it. Deferred past 1.1.9 deliberately — it refactors a shared
     * product file during a cut window — and owed in RESUME-A.
     */
    @Test
    fun `GATE MotionWakeManager still selects proximity-then-light, which brightnessWakeCanWork mirrors`() {
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/halite/MotionWakeManager.kt")
        assertTrue("MotionWakeManager.kt not found — this gate's subject moved", src.isFile())
        val all = src.readText()
        val start = all.indexOf("private fun fallbackToSensorDetection()")
        assertTrue("fallbackToSensorDetection() not found — the mirror's other side moved", start >= 0)
        var depth = 0
        var i = all.indexOf('{', start)
        val open = i
        while (i < all.length) {
            if (all[i] == '{') depth++
            if (all[i] == '}') { depth--; if (depth == 0) break }
            i++
        }
        val body = all.substring(open, i + 1)
            .replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            .replace(Regex("(?m)^\\s*//.*$"), "")

        // CONTROL: the slice reached the real selector, or every assertion below is vacuous.
        // Deliberately keyed on things whose ABSENCE means "wrong slice" rather than "regression",
        // so a real regression below cannot be misreported as a broken test.
        val prox = body.indexOf("TYPE_PROXIMITY")
        assertTrue("slice lacks TYPE_PROXIMITY — wrong function sliced, treat this run as VOID",
            prox >= 0)
        assertTrue("slice lacks DetectionMode — wrong function sliced, treat this run as VOID",
            body.contains("DetectionMode"))

        // 🔴 THE REGRESSION LEG, with its own message. Removing the light fallback is the exact
        // scenario that would leave the picker offering Brightness on a light-only device while
        // the manager answers NONE — a visible menu entry that silently does nothing.
        val light = body.indexOf("TYPE_LIGHT")
        assertTrue("THE LIGHT FALLBACK IS GONE from fallbackToSensorDetection. " +
            "`DeviceSensors.brightnessWakeCanWork` still says `hasProximity || hasLight`, so the " +
            "Wake Mode picker would keep offering Brightness on a light-only device where it now " +
            "does nothing. Update BOTH or neither.", light >= 0)

        assertTrue("proximity must still be tried BEFORE light; brightnessWakeCanWork's " +
            "`hasProximity || hasLight` mirrors that order", prox < light)
        assertTrue("there must still be a give-up path when NEITHER sensor exists — that is the " +
            "case the picker now filters on", body.contains("DetectionMode.NONE"))
    }

    /**
     * The seam itself: the dialog's own predicate must now give the same answer as the shared one,
     * or the move created the divergence it was meant to remove.
     */
    @Test
    fun `the calibration dialog's predicate agrees with the shared one`() {
        addLight()
        assertTrue(
            com.dashieapp.Dashie.halite.sidebar.LightWakeCalibrationDialog.isAvailable(context) ==
                DeviceSensors.brightnessWakeIsCalibratable(context))
    }
}
