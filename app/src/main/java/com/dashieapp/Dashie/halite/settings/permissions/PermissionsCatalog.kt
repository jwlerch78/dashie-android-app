package com.dashieapp.Dashie.halite.settings.permissions

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import com.dashieapp.Dashie.PermissionDenialTracker
import com.dashieapp.Dashie.halite.BatteryOptimizationHelper
import com.dashieapp.Dashie.halite.DeviceAdminHelper
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.screensaver.WakeModes
import com.dashieapp.Dashie.util.DeviceInfoHelper

/**
 * Every permission Dashie depends on, what stops working without it, and how to fix it — ONE table
 * read by Advanced › Permissions (John, 2026-10-04: *"I want a permissions option in the advanced
 * menu"*, status dots like the Control Center's).
 *
 * Why it exists: setup asks for most of these ONCE and every ask is skippable, after which unrelated
 * features fail silently — "Display over other apps" alone gates the boot launch, the post-update
 * relaunch and OOM recovery (board D-237), notifications gate turning the screen back on (D-232),
 * the mic gates voice (D-227). This page is where a household sees and repairs all of it.
 *
 * A row is OPTIONAL (gray) rather than OFF (orange) when nothing on this tablet uses it — a home
 * without voice should not see a permanent microphone warning.
 */
object PermissionsCatalog {

    enum class State { ALLOWED, OFF, OPTIONAL }

    data class Row(
        val id: String,
        val name: String,
        /** What it does when allowed. */
        val purpose: String,
        /** What breaks when it is off (shown only in the OFF state). */
        val whenOff: String,
        val state: State,
    )

    private const val TAG = "Permissions"
    private const val REQUEST_CODE = 4730

    fun rows(context: Context): List<Row> {
        val prefs = HalitePreferences(context)
        val wakeMode = WakeModes.of(prefs.screensaver.motionWakeMode).value
        val usesMic = prefs.voice.voiceEnabled || wakeMode == WakeModes.VOICE || prefs.camera.rtspEnabled
        val usesCamera = wakeMode == WakeModes.CAMERA || wakeMode == WakeModes.FACE || prefs.camera.rtspEnabled
        val isTv = DeviceInfoHelper.isFireTV() || DeviceInfoHelper.isTVDevice(context)
        fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        fun state(ok: Boolean, needed: Boolean = true) =
            if (ok) State.ALLOWED else if (needed) State.OFF else State.OPTIONAL

        // No "Home screen" row (removed 2026-10-11, John: "Yes"). It isn't a permission, and being the Home app helps
        // only the Home-button press: not reopening after a background kill (BW1 arm ④, Android 14), and boot/update/crash
        // reopening is the overlay row's job. Its sentence promised "it always comes back", and on a Fire it can't be set
        // without adb. BackgroundLaunchExemption.isHomeApp still reports it in log lines.
        return buildList {
            add(Row("mic", "Microphone", "Voice, “Hey Dashie” and sound wake",
                "Off: voice and sound wake cannot hear", state(granted(Manifest.permission.RECORD_AUDIO), usesMic)))
            add(Row("camera", "Camera", "Motion and face wake, camera streaming",
                "Off: motion and face wake and camera streaming cannot run", state(granted(Manifest.permission.CAMERA), usesCamera)))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Row("notifications", "Notifications", "Lets Dashie turn the screen back on",
                    "Off: the screen may not turn back on after the power button",
                    state(NotificationManagerCompat.from(context).areNotificationsEnabled())))
            }
            add(Row("overlay", "Display over other apps", "Dashie reopens after a restart, update or crash",
                "Off: Dashie won’t reopen after a restart, update or crash", state(Settings.canDrawOverlays(context))))
            if (!isTv) {
                add(Row("device_admin", "Device Admin", "“Screen off” turns the display fully off",
                    // D-276 copy fix (John 2026-10-16: "agree - have A fix that"). This said "dims", which
                    // describes a HARMLESS outcome. The real fallback is a LIT black overlay, and X
                    // measured what believing the old wording costs: ~13x battery, 2 h instead of 26,
                    // and a reporter lost a day's charge without connecting the two. Our own consent
                    // dialog (SidebarScreensaverDialogs.kt:631) already said it correctly; THIS page -
                    // the inventory someone reads BEFORE granting Device Admin - held the wrong one.
                    "Off: the screen shows a lit black overlay instead of actually turning off",
                    state(DeviceAdminHelper.isActive(context))))
            }
            // D-281 (GitHub #21 item 1, gohamstergo): on a TV there is no battery to save, so an
            // ungranted exemption is not a problem to fix. GRAY (State.OPTIONAL) rather than hidden
            // because this page is an INVENTORY — a row that silently vanishes reads as "where did
            // it go?" — and `needed = false` also drops it from the summary count (see :98-100), so
            // it stops nagging without disappearing. Copy is UNCHANGED on purpose: it must not
            // claim "this device has no battery" (see the isTv-vs-hasBattery note in
            // PerformancePageSchema).
            add(Row("battery", "Battery optimization", "Android won’t close Dashie to save battery",
                "Off: Android may close Dashie to save battery",
                state(BatteryOptimizationHelper.isExempt(context),
                    // ✅ was `!isTv`; upgraded once K4 settled. One predicate now covers TVs AND
                    // batteryless tablets like the KF2150, which `isTv` could never reach.
                    needed = com.dashieapp.Dashie.halite.devicefacts.BatteryPresence
                        .hasRealBattery(context))))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val alarms = context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() ?: true
                add(Row("exact_alarms", "Exact alarms", "Scheduled restarts and sleep times run on time",
                    "Off: scheduled restarts and sleep times can run late", state(alarms)))
            }
        }
    }

    /**
     * The Advanced row's value: "5 of 7 granted" (John 2026-10-05), counting only the rows this
     * tablet needs — an OPTIONAL row (gray, unused here) is neither granted nor missing.
     */
    fun summary(context: Context): String {
        val needed = rows(context).filter { it.state != State.OPTIONAL }
        val granted = needed.count { it.state == State.ALLOWED }
        return "$granted of ${needed.size} granted"
    }

    /** The row tap. Asks where Android can prompt; otherwise opens the right system page. */
    fun fix(activity: Activity, id: String) {
        Log.i(TAG, "PERMISSIONS fix $id")
        when (id) {
            "mic" -> request(activity, Manifest.permission.RECORD_AUDIO)
            "camera" -> request(activity, Manifest.permission.CAMERA)
            "notifications" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                    // Permission held but switched off by hand: no prompt can fix that.
                    open(activity, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
                } else request(activity, Manifest.permission.POST_NOTIFICATIONS)
            }
            "overlay" -> open(activity, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri(activity)))
            "device_admin" -> open(activity, DeviceAdminHelper.buildActivationIntent(activity))
            "battery" -> open(activity, BatteryOptimizationHelper.buildRequestExemptionIntent(activity))
            "exact_alarms" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                open(activity, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri(activity)))
            }
            else -> PersistentLog.warn("SETTINGS", "DROP: PERMISSIONS no fix for row '$id'")
        }
    }

    private fun request(activity: Activity, permission: String) {
        val tracker = PermissionDenialTracker.forActivity(activity)
        if (activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return
        if (tracker.isPermanentlyDenied(permission)) {
            // The system will not prompt again; the app's own settings page is the only way.
            open(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(activity)))
            return
        }
        tracker.markRequested(permission)
        ActivityCompat.requestPermissions(activity, arrayOf(permission), REQUEST_CODE)
    }

    private fun packageUri(context: Context): Uri = Uri.fromParts("package", context.packageName, null)

    private fun open(activity: Activity, intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            PersistentLog.warn("SETTINGS", "DROP: PERMISSIONS could not open ${intent.action}: ${e.message} — falling back to app settings")
            try {
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(activity)))
            } catch (e2: Exception) {
                PersistentLog.warn("SETTINGS", "DROP: PERMISSIONS app settings unavailable too: ${e2.message}")
            }
        }
    }
}
