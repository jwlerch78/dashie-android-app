package com.dashieapp.Dashie

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Tells "we have never asked for this permission" apart from "the user denied it and
 * the system will never prompt again".
 *
 * `Activity.shouldShowRequestPermissionRationale()` returns **false** in both of those
 * opposite states, which is the trap behind the 2026-09-03 Fire-tablet defect: the app
 * treated a permanently denied (USER_FIXED) microphone as "not asked yet" and requested
 * it again on every resume. A permanently denied request does not show the user
 * anything — the system answers "denied" synchronously — so the app got an instant
 * denial, reacted to it, resumed, and asked again: 16 system-prompt launches and 14
 * stacked "Permissions Required" dialogs in 10 seconds, over the sign-in screen, with
 * no way out (measured on GN43T4035025014Q).
 *
 * The missing bit of information is simply *whether we ever asked*, which nothing in
 * the platform records for us. This class records it, so [isPermanentlyDenied] can be
 * trusted, and so the app's terminal move ("open app settings") happens once instead of
 * forever.
 *
 * Keep every runtime-permission request going through
 * `MainPermissionDelegate.launchPermissionRequest(...)` — a request that skips the
 * record makes this class quietly answer `false` for a permission that is, in fact,
 * permanently denied.
 */
class PermissionDenialTracker(
    private val store: Store,
    private val isGranted: (String) -> Boolean,
    private val shouldShowRationale: (String) -> Boolean
) {

    /** Persistence seam — a SharedPreferences file in production, a map in tests. */
    interface Store {
        fun wasRequested(permission: String): Boolean
        fun setRequested(permission: String)
    }

    /** Record that the system was asked for [permissions]. */
    fun markRequested(vararg permissions: String) {
        permissions.forEach { store.setRequested(it) }
    }

    /** True once this install has asked the system for [permission] at least once. */
    fun hasEverRequested(permission: String): Boolean = store.wasRequested(permission)

    /**
     * True when [permission] is denied AND the system will no longer show its prompt —
     * the ordinary "Deny" / don't-ask-again state any user reaches by declining the
     * system dialog.
     *
     * Callers must NOT re-request in this state; show the app-settings route instead.
     */
    fun isPermanentlyDenied(permission: String): Boolean {
        if (isGranted(permission)) return false
        // Never asked → rationale is false, but the system WILL show its dialog.
        if (!store.wasRequested(permission)) return false
        return !shouldShowRationale(permission)
    }

    companion object {
        const val PREFS_NAME = "dashie_permission_requests"
        private const val KEY_PREFIX = "requested_"

        /**
         * Takes a plain [Activity] rather than a ComponentActivity so callers outside
         * the activity itself can ask — HaliteVoiceController holds the activity as a
         * Context and requests the mic on its own path.
         */
        fun forActivity(activity: Activity): PermissionDenialTracker =
            PermissionDenialTracker(
                store = SharedPreferencesStore(activity),
                isGranted = {
                    ContextCompat.checkSelfPermission(activity, it) ==
                        PackageManager.PERMISSION_GRANTED
                },
                shouldShowRationale = {
                    ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
                }
            )
    }

    private class SharedPreferencesStore(context: Context) : Store {
        private val prefs =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        override fun wasRequested(permission: String): Boolean =
            prefs.getBoolean(KEY_PREFIX + permission, false)

        override fun setRequested(permission: String) {
            prefs.edit().putBoolean(KEY_PREFIX + permission, true).apply()
        }
    }
}
