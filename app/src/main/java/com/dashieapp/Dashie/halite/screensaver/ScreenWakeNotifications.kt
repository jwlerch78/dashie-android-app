package com.dashieapp.Dashie.halite.screensaver

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.dashieapp.Dashie.PermissionDenialTracker
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.permissions.PermissionRepairFlow

/**
 * Notifications are what let Dashie turn the screen back on (board D-232).
 *
 * On the Samsung SM-X200 (Android 14) the OS cancels our screen-on wake lock for an app whose
 * notifications are blocked, and after a power-button screen-off the display then stays dark for
 * EVERY wake source (motion, face, brightness, sound, "Hey Dashie", HA's screenOn). Android 13+
 * blocks notifications until the app asks, and Dashie never asked. [ScreenWakeOutcome] makes the
 * failure loud; this object is the fix.
 *
 * John, 2026-10-04: *"Yes to mic and camera and card"* —
 * - ask ALONGSIDE every microphone and camera request ([shouldAsk] / [withNotifications]; the
 *   main-screen launchers chain it in `MainPermissionDelegate.askScreenWakeNotifications`),
 * - and a Control Center repair card ([isBlockingWake], [ACTION] → [startRepair]) — the only
 *   route to tablets that ALREADY chose a wake source and will never pass a request site again.
 *
 * Android 12 and older have no runtime notification permission: everything here is a no-op there.
 */
object ScreenWakeNotifications {

    /** Control Center card action (routed by the `fix-` prefix; see `lint:cc-card-routing`). */
    const val ACTION = "fix-screen-wake-notifications"

    private const val TAG = "ScreenWakeNotif"
    private const val EXPLAIN = "Allow notifications so Dashie can turn the screen back on"

    private val permission: String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null

    private val flow: PermissionRepairFlow? = permission?.let { p ->
        PermissionRepairFlow("SCREEN", "NOTIF_REPAIR", p) { activity ->
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
        }
    }

    /** True when the OS will refuse our screen-on wake lock. */
    fun isBlocked(context: Context): Boolean =
        permission != null && !NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Should a notification prompt ride along with a mic/camera request right now? */
    fun shouldAsk(activity: Activity): Boolean {
        val p = permission ?: return false
        if (activity.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) return false
        return !PermissionDenialTracker.forActivity(activity).isPermanentlyDenied(p)
    }

    /**
     * For array-based requests (the Settings screens): [permissions] plus notifications when they
     * should ride along. Records every requested permission with the denial tracker, which these
     * fire-and-forget `requestPermissions` sites otherwise skip.
     */
    fun withNotifications(activity: Activity, permissions: Array<String>): Array<String> {
        val p = permission
        val out = if (p != null && shouldAsk(activity)) {
            explain(activity)
            permissions + p
        } else permissions
        PermissionDenialTracker.forActivity(activity).markRequested(*out)
        return out
    }

    /** One line of context: Android's own prompt says "send you notifications", not why. */
    fun explain(context: Context) {
        Toast.makeText(context, EXPLAIN, Toast.LENGTH_LONG).show()
    }

    /**
     * Card condition: Dashie turns the screen FULLY off (sleep → hardware screen-off), something is
     * set to wake it, and the OS will refuse to. Not shown for the black-overlay sleep, where the
     * display never goes off (John 2026-10-05: "only show that if we turn the screen fully off").
     */
    fun isBlockingWake(context: Context, prefs: HalitePreferences): Boolean {
        if (!prefs.sleep.hardwareScreenOff) return false
        if (!isBlocked(context)) return false
        val wakeSourceOn = WakeModes.of(prefs.screensaver.motionWakeMode).value != WakeModes.TOUCH
        return wakeSourceOn || prefs.voice.voiceEnabled   // the wake word wakes the screen too
    }

    /** The card tap. [launch] runs the main screen's notification permission launcher. */
    fun startRepair(activity: Activity, launch: ((String) -> Unit)?) {
        val f = flow
        val p = permission
        if (f == null || p == null || !isBlocked(activity)) {
            Log.i(TAG, "NOTIF_REPAIR notifications already allowed — nothing to fix")
            return
        }
        when {
            // Permission held but notifications switched off by hand: no prompt can fix that.
            f.isGranted(activity) -> f.openSettings(activity, "permission granted but notifications are switched off")
            f.isPermanentlyDenied(activity) -> f.openSettings(activity, "permanently denied — the system will not prompt again")
            launch == null -> {
                PersistentLog.warn("SCREEN", "DROP: NOTIF_REPAIR no permission launcher — opening notification settings")
                f.openSettings(activity, "no permission launcher")
            }
            else -> {
                f.markRequesting()
                explain(activity)
                launch(p)
            }
        }
    }

    /** Where the notification permission RESULT lands. @return true when it opened settings. */
    fun onResult(activity: Activity, granted: Boolean): Boolean = flow?.onResult(activity, granted) ?: false
}
