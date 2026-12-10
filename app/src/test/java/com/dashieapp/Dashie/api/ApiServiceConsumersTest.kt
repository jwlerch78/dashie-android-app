package com.dashieapp.Dashie.api

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D-038 (Lenovo M11 screensaver): whether any consumer needs the API foreground service.
 *
 * The first leg is the reporter's device exactly as his report read it (X-status s10 cont.3): motion wake
 * in camera mode, REST API off, RTSP off, and the saved camera flag FALSE. Before John's call ①, nothing
 * started the service, so no FGS camera type existed and Android 15 revoked the camera on background.
 */
class ApiServiceConsumersTest {

    @Test
    fun `🔴 the M11 - camera mode alone starts the service even with api off, rtsp off and the flag false`() {
        assertTrue(
            "mode=camera with every other consumer off must still need the service - otherwise the camera dies on background",
            ApiServiceConsumers.needed(apiEnabled = false, rtspCameraActive = false, motionWakeCameraActive = false, motionWakeMode = "camera")
        )
    }

    @Test
    fun `face mode counts the same as camera mode`() {
        assertTrue(ApiServiceConsumers.needed(false, false, false, "face"))
    }

    @Test
    fun `non-camera modes with no other consumer start nothing`() {
        listOf("disabled", "brightness", "sensor", null).forEach { mode ->
            assertFalse("mode=$mode alone must not start the service", ApiServiceConsumers.needed(false, false, false, mode))
        }
    }

    @Test
    fun `each existing consumer still starts the service on its own`() {
        assertTrue(ApiServiceConsumers.needed(true, false, false, "disabled"))
        assertTrue(ApiServiceConsumers.needed(false, true, false, "disabled"))
        assertTrue(ApiServiceConsumers.needed(false, false, true, "disabled"))
    }
}
