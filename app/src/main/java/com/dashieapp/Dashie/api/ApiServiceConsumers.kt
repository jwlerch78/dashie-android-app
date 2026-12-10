package com.dashieapp.Dashie.api

/**
 * Whether any consumer needs the Dashie API foreground service — the one decision
 * `DashieServiceManager.startServiceIfNeeded()` makes, pulled out so it can be tested.
 *
 * Consumers: the REST API (`apiEnabled`), RTSP streaming, and motion wake using the camera — either as
 * the live/saved flag, or (D-038, John's call ①, 2026-09-13) the chosen mode itself.
 *
 * ── Why the mode counts on its own ──
 * The flag is a persisted snapshot that exists for START_STICKY restore, and it can be stale-false: the
 * Lenovo M11 had mode=camera, API off, RTSP off and flag false, so the service never started and Android
 * 15 revoked the camera on background (X-status s10 cont.3).
 * ⚠️ Starting the service is NOT the same as giving it the camera type: `refreshCameraFgsType()` still
 * applies `camera` only from the live flag. The mode makes the service exist; the guarded pull
 * ([com.dashieapp.Dashie.halite.MotionWakeCameraPull]) makes the flag true.
 * ⚠️ Cost, accepted by O pending John: a household in camera/face mode whose camera has failed or lacks
 * permission now gets the service started, and so its notification.
 */
internal object ApiServiceConsumers {

    fun needed(
        apiEnabled: Boolean,
        rtspCameraActive: Boolean,
        motionWakeCameraActive: Boolean,
        motionWakeMode: String?,
    ): Boolean = apiEnabled || rtspCameraActive || motionWakeCameraActive || isCameraMode(motionWakeMode)

    fun isCameraMode(motionWakeMode: String?): Boolean = motionWakeMode == "camera" || motionWakeMode == "face"
}
