package com.dashieapp.Dashie.halite.diagnostics

import android.app.ActivityManager
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Did an Activity launch from a BroadcastReceiver actually bring Dashie up? Observability only —
 * it changes no launch.
 *
 * `startActivity` from a receiver does NOT throw when Android 14's background-activity-start rules
 * refuse it: it returns and nothing opens. So a "launch succeeded" line written after the call
 * records the REQUEST, not the outcome. Seen twice on the Samsung SM-X200 (Android 14):
 * - the post-update relaunch (`ApkInstallResultReceiver`, 2026-10-03) — BAL_BLOCK in the system log;
 * - the start-on-boot launch (`BootReceiver`, board D-237, 2026-10-04, HC) — "Direct activity
 *   launch succeeded" with no Dashie ActivityRecord and no ActivityTaskManager START.
 * One check, shared by both receivers, rather than a copy in each.
 *
 * After [CHECK_MS] it reads this process's own importance: FOREGROUND means our activity came up;
 * anything else (e.g. FOREGROUND_SERVICE from the keep-alive service alone) means it did not.
 * Logs `<marker>_OK` or `DROP: <marker>_BLOCKED`.
 */
object ForegroundLaunchCheck {

    const val CHECK_MS = 5_000L

    /**
     * @param marker grep-able prefix, e.g. `RELAUNCH` or `BOOT_LAUNCH`.
     * @param what human description for the log line.
     * @param onDone always called once, after the read — a receiver passes its `goAsync()` finish.
     */
    fun verify(tag: String, marker: String, what: String, context: android.content.Context? = null, onDone: () -> Unit) {
        val app = context?.applicationContext   // read 5 s later: never hold a receiver's own context
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                val info = ActivityManager.RunningAppProcessInfo()
                ActivityManager.getMyMemoryState(info)
                if (info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
                    Log.i(tag, "${marker}_OK: Dashie is in the foreground after the $what")
                    PersistentLog.info("LAUNCH", "${marker}_OK: Dashie is in the foreground after the $what")
                } else {
                    // Both inputs, not just the overlay: a blocked start on a device that holds the
                    // Home role reads `homeApp=true` here, which is the field evidence for whether the
                    // Home role is ever a working exemption (BackgroundLaunchExemption.mayLaunchFromBackground).
                    val exempt = app?.let { BackgroundLaunchExemption.describe(it) } ?: "no-context"
                    PersistentLog.warn("LAUNCH", "DROP: ${marker}_BLOCKED — Dashie is not in the foreground " +
                        "${CHECK_MS}ms after the $what (importance=${info.importance}, $exempt); " +
                        "the start was likely refused (look for 'Background activity launch blocked' / BAL in the " +
                        "system log) — the device is left off Dashie. ${BackgroundLaunchExemption.FIX_HINT} (D-237)")
                }
            } catch (e: Exception) {
                PersistentLog.warn("LAUNCH", "DROP: ${marker}_CHECK_FAILED — ${e.message}")
            } finally {
                onDone()
            }
        }, CHECK_MS)
    }
}
