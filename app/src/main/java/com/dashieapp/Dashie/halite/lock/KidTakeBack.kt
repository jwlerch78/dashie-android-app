package com.dashieapp.Dashie.halite.lock

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import com.dashieapp.Dashie.MainActivity
import com.dashieapp.Dashie.halite.diagnostics.BackgroundLaunchExemption
import com.dashieapp.Dashie.halite.diagnostics.ForegroundLaunchCheck
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * "Tablet time is over" (B2 step 4, KS): the lock starts while a kid is in another app, so Dashie takes the screen
 * back (when the parent left kidLockTakeBack on). Bringing an app forward from the background is a background
 * activity start, which Android allows with "Display over other apps" (D-237; the Home role did not help on Android 14,
 * see [BackgroundLaunchExemption.mayLaunchFromBackground]); without it the start is refused SILENTLY, so the outcome
 * is read, not assumed: ForegroundLaunchCheck logs
 * `KIDLOCK_TAKEBACK_OK` or `DROP: KIDLOCK_TAKEBACK_BLOCKED` 5 s later, and the request line names the exemption.
 *
 * Once Dashie is in front, resume recomputes and pins (KidLockController), and the page shows the take-back screen
 * from the launch extra (step 5).
 */
object KidTakeBack {
    private const val TAG = "KidLock"
    const val EXTRA = "kid_lock_takeback"

    /** When the screen was last taken back (epoch ms, 0 = never): the page shows "Tablet time is over" from it. */
    @Volatile var lastAt = 0L
        private set

    fun ifNeeded(context: Context, takeBack: Boolean, via: String) {
        if (!takeBack) {
            PersistentLog.info(TAG, "KIDLOCK: takeback off (parent setting) via=$via - locks when Dashie is next opened")
            return
        }
        if (inForeground()) return
        val app = context.applicationContext
        // The prediction only labels the log line; the start is attempted either way and its outcome read below.
        val allowed = BackgroundLaunchExemption.mayLaunchFromBackground(app)
        PersistentLog.info(TAG, "KIDLOCK: takeback requested via=$via (${if (allowed) "allowed" else "blocked(no-overlay) expected"}: ${BackgroundLaunchExemption.describe(app)})")
        try {
            lastAt = System.currentTimeMillis()
            app.startActivity(Intent(app, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA, true)
            })
        } catch (e: Exception) {
            PersistentLog.warn(TAG, "DROP: KIDLOCK takeback start threw (${e.message})")
            return
        }
        ForegroundLaunchCheck.verify(TAG, "KIDLOCK_TAKEBACK", "kid lock take-back", app) {}
    }

    private fun inForeground(): Boolean = try {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    } catch (e: Exception) {
        false
    }
}
