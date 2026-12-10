package com.dashieapp.Dashie.api

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.dashieapp.Dashie.halite.apps.AppLaunchController
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The HTTP API's single door to launching another app (`?cmd=startApplication&package=…`).
 *
 * ## Why this exists
 *
 * Before 2026-09-08 there were **five** third-party launch sites, two of them near-identical
 * copies inside `DashieServiceManager` and `DashieApiServiceManager`. Both were a bare
 * `getLaunchIntentForPackage` + `startActivity` with **no lock-task stop**, so the command was
 * silently blocked whenever the device was screen-pinned — which is most of the kiosk fleet.
 * Nothing logged; the caller got `false` and no reason.
 *
 * Both managers are instantiated (`MainServiceManager.kt:100` and throughout) and both assign
 * `startApplicationCallback`, so which copy answered a given request was not determinable from
 * source. Rather than establish which one was live — a measurement nobody had made — both now
 * route here, so correctness does not depend on the answer.
 *
 * ## Threading — the trap
 *
 * [AppLaunchController.openApp] must run on the main thread (it stops lock task, shows a Toast
 * and adds a floating view), but the HTTP server answers on a worker and the callback contract
 * is a **synchronous `Boolean`**. So we post and wait, bounded — a launch that cannot reach the
 * main thread within [MAIN_THREAD_TIMEOUT_SEC] returns `false` loudly rather than a silent 200.
 */
object AppLaunchBridge {

    private const val TAG = "AppLaunchBridge"

    /**
     * Bounded so a wedged main thread cannot hold an HTTP worker forever. Generous relative to a
     * launch, which is a few milliseconds once it reaches the looper.
     */
    private const val MAIN_THREAD_TIMEOUT_SEC = 5L

    /**
     * `?cmd=startApplication&returnButton=…` — John, 2026-09-18 (rides with board D-083).
     *
     * Public API, so the contract is fixed and pinned by `ReturnButtonParamTest`: **absent means
     * shown** (every existing caller and every HA config written before this is unchanged), the
     * usual true/false spellings are accepted case-insensitively, and anything else returns
     * `null`, which the handler turns into a 400 naming the value. A typo that quietly defaulted
     * to "shown" is the support question nobody can answer from outside the device.
     */
    fun parseReturnButton(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
        null -> true
        "true", "1", "yes", "on" -> true
        "false", "0", "no", "off" -> false
        else -> null
    }

    /**
     * Launch [packageName], returning whether it actually started.
     *
     * [callerTag] is the calling manager's log tag, so a field log still says which service
     * answered — the one piece of information that collapsing the two copies would otherwise
     * have lost.
     */
    fun startApplication(
        context: Context,
        callerTag: String,
        packageName: String,
        showReturnButton: Boolean = true,
    ): Boolean {
        if (packageName.isBlank()) {
            Log.w(callerTag, "DROP: startApplication called with an empty package")
            return false
        }

        val controller = AppLaunchController.instance
        if (controller == null) {
            // Wiring runs unconditionally (HaliteComponentWiring:47 → VoiceComponentWiring:466)
            // but not instantly, so an HTTP request early in boot can arrive first. Launch
            // anyway — degrading to the pre-2026-09-08 behaviour is strictly better than
            // failing — but say so, because the launch will be blocked if we are pinned.
            Log.w(
                callerTag,
                "DROP: AppLaunchController not wired yet — launching $packageName without " +
                    "lock-task stop or a return button"
            )
            return AppLaunchController.launchPackage(context, packageName, "").ok
        }

        // Already on the main thread (a direct in-process caller): posting and awaiting our own
        // looper would deadlock until the timeout, so call straight through.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return controller.openApp(query = "", knownPackage = packageName, showReturnButton = showReturnButton).ok
        }

        var result: AppLaunchController.LaunchResult? = null
        val done = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                result = controller.openApp(query = "", knownPackage = packageName, showReturnButton = showReturnButton)
            } catch (e: Exception) {
                Log.e(callerTag, "DROP: app launch threw on the main thread", e)
            } finally {
                done.countDown()
            }
        }

        if (!done.await(MAIN_THREAD_TIMEOUT_SEC, TimeUnit.SECONDS)) {
            Log.w(callerTag, "DROP: launch of $packageName timed out waiting for the main thread")
            return false
        }

        val outcome = result
        if (outcome == null || !outcome.ok) {
            Log.w(callerTag, "DROP: launch of $packageName failed — ${outcome?.message ?: "no result"}")
            return false
        }
        Log.i(callerTag, "Started application: $packageName")
        return true
    }
}
