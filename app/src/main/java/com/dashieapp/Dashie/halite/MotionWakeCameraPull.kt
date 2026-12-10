package com.dashieapp.Dashie.halite

/**
 * The GUARDED pull of motion wake's live camera state into the API service manager (D-038, Lenovo M11;
 * X's structure at X-status s10 cont.3, guard added by A s196 and approved by O).
 *
 * ── Why a pull at all ──
 * `setupMotionWake` publishes "camera in use" through a callback that reaches `DashieServiceManager` via a
 * provider. At cold start that manager is created later, in the POSTED `initializeDeferredComponents()`,
 * so the publish lands on a null provider and is lost. The manager then decides whether to start the
 * foreground service from a saved flag — false on the M11 — so the camera FGS type is never applied and
 * Android 15 revokes the camera when the app backgrounds. Pulling the state once the manager exists makes
 * arrival order stop mattering.
 *
 * ── 🔴 Why GUARDED ──
 * Before motion wake is set up the live state reads `false` (no manager ⇒ no detection mode), and the
 * receiver PERSISTS what it is told (`SleepPreferences.motionWakeCameraActive`). An unguarded pull in that
 * window would overwrite a working saved `true` with `false` — the Samsung's only start path — and
 * manufacture exactly the M11 bug. So until motion wake is set up, the pull publishes nothing; when it
 * is set up, `setupMotionWake`'s own notify reaches the (by then existing) manager.
 */
internal object MotionWakeCameraPull {

    /**
     * @param isSetUp whether motion wake's manager exists, i.e. whether [liveCameraActive] is meaningful
     * @param liveCameraActive the current camera-in-use state, read only when [isSetUp]
     * @param publish where the state goes (the callback that persists it)
     * @param onSkipped called instead of [publish] when not set up, so the skip is logged, never silent
     * @return whether anything was published
     */
    fun pull(
        isSetUp: Boolean,
        liveCameraActive: () -> Boolean,
        publish: (Boolean) -> Unit,
        onSkipped: () -> Unit = {},
    ): Boolean {
        if (!isSetUp) {
            onSkipped()
            return false
        }
        publish(liveCameraActive())
        return true
    }
}
