package com.dashieapp.Dashie.halite.permissions

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import com.dashieapp.Dashie.PermissionDenialTracker
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * The "tap to fix" half of a Control Center permission repair card — shared by the microphone
 * card (D-227) and the screen-wake notifications card (D-232) rather than copied into each.
 *
 * ## Deciding prompt vs. system settings — by OUTCOME, not by guessing
 * `shouldShowRequestPermissionRationale()` is false both for "never asked" and for "permanently
 * denied". [PermissionDenialTracker] records whether we ever asked, so a known permanent denial
 * goes straight to settings ([isPermanentlyDenied]). Anything else requests the permission; if the
 * denial comes back faster than a person could have read a prompt ([INSTANT_DENIAL_MS]), no prompt
 * was shown, and [onResult] opens settings then. A user who visibly taps "Don't allow" is NOT sent
 * to settings — that was their answer.
 *
 * @param logTag PersistentLog tag; @param marker grep-able prefix for every line (e.g. `MIC_REPAIR`).
 * @param settingsIntent the system page where this permission is switched on.
 */
class PermissionRepairFlow(
    private val logTag: String,
    private val marker: String,
    val permission: String,
    private val settingsIntent: (Activity) -> Intent,
) {
    @Volatile private var requestedAtMs = 0L

    fun isGranted(activity: Activity): Boolean =
        activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun isPermanentlyDenied(activity: Activity): Boolean =
        PermissionDenialTracker.forActivity(activity).isPermanentlyDenied(permission)

    /** Call immediately before launching the request whose result will reach [onResult]. */
    fun markRequesting() {
        requestedAtMs = SystemClock.elapsedRealtime()
        Log.i(logTag, "$marker requesting $permission")
    }

    /**
     * Where the permission RESULT lands. A no-op for a request this flow did not start.
     * @return true when it sent the user to settings (the caller should not stack another prompt).
     */
    fun onResult(activity: Activity, granted: Boolean): Boolean {
        val askedAt = requestedAtMs
        requestedAtMs = 0L
        if (askedAt == 0L) return false   // not a repair request
        val elapsed = SystemClock.elapsedRealtime() - askedAt
        return when {
            granted -> { Log.i(logTag, "$marker granted after ${elapsed}ms"); false }
            elapsed < INSTANT_DENIAL_MS -> { openSettings(activity, "denied in ${elapsed}ms with no visible prompt"); true }
            else -> { Log.i(logTag, "$marker user declined the prompt (${elapsed}ms) — not sending them to settings"); false }
        }
    }

    fun openSettings(activity: Activity, why: String) {
        PersistentLog.warn(logTag, "$marker opening settings: $why")
        try {
            activity.startActivity(settingsIntent(activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            PersistentLog.warn(logTag, "DROP: $marker could not open settings: ${e.message}")
        }
    }

    private companion object {
        const val INSTANT_DENIAL_MS = 500L
    }
}
