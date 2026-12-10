package com.dashieapp.Dashie.halite

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSensor
import android.app.Activity

/**
 * RTSP must only evict a detector that actually uses the CAMERA.
 *
 * 🔴 **THE BUG THIS PINS (measured 2026-09-22).** `enableRtspMotionMode()` disabled the manager
 * unconditionally, so starting the RTSP server also killed BRIGHTNESS-sensor wake — a mode that
 * never touches the camera and cannot contend with it. On the Samsung: with RTSP on, the light
 * listener registered and unregistered 3.55 s later and never came back; with RTSP off it was
 * still a live sensor client at +45 s. One device, one artifact, one variable.
 *
 * ⚠️ **It read as a different bug for a day.** The 3.6-second unregister looked like "the screen
 * never dimmed, so the sensor was released" — a plausible story that fits the same trace. The
 * controlled comparison is what separated them; the log alone could not.
 *
 * 📌 `HaliteScreenController.setupMotionWake` guards this correctly and says so in a comment —
 * *"brightness mode genuinely wants the light sensor and is intentionally left alone"*. That
 * comment is TRUE of the function it sits in and FALSE of the system, because three other call
 * sites reach `enableRtspMotionMode()` directly. A guard at one of four call sites is not a guard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RtspMotionHandoffTest {

    private fun managerWith(vararg sensorTypes: Int): MotionWakeManager {
        val activity: Activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val sm = activity.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sensorTypes.forEach { shadowOf(sm).addSensor(ShadowSensor.newInstance(it)) }
        // No lifecycleOwner + no camera detection ⇒ the sensor fallback decides the mode, which is
        // the configuration a "Brightness Sensor" user is in.
        return MotionWakeManager(
            context = activity,
            lifecycleOwner = null,
            useCameraDetection = false,
            onMotionDetected = {}
        )
    }

    @Test
    fun `RTSP does NOT disable brightness-sensor wake`() {
        val m = managerWith(Sensor.TYPE_LIGHT)
        assertEquals(
            "precondition: a light-only device with no camera detection lands in LIGHT",
            MotionWakeManager.DetectionMode.LIGHT, m.getDetectionMode()
        )

        m.enableRtspMotionMode()

        assertEquals(
            "RTSP owns the CAMERA. A light-sensor wake does not contend with it, so the handoff " +
                "must decline — this is the whole defect: starting the RTSP server silently ended " +
                "motion wake for every Brightness Sensor user.",
            MotionWakeManager.DetectionMode.LIGHT, m.getDetectionMode()
        )
        assertTrue("and the manager stays available", m.isAvailable())
    }

    @Test
    fun `RTSP does NOT disable proximity wake either`() {
        val m = managerWith(Sensor.TYPE_PROXIMITY)
        assertEquals(MotionWakeManager.DetectionMode.PROXIMITY, m.getDetectionMode())
        m.enableRtspMotionMode()
        assertEquals(
            "same reasoning as LIGHT — proximity is not a camera",
            MotionWakeManager.DetectionMode.PROXIMITY, m.getDetectionMode()
        )
    }

    @Test
    fun `a device with no detector at all is unaffected`() {
        val m = managerWith()
        assertEquals(MotionWakeManager.DetectionMode.NONE, m.getDetectionMode())
        m.enableRtspMotionMode()
        assertEquals(MotionWakeManager.DetectionMode.NONE, m.getDetectionMode())
    }
}
