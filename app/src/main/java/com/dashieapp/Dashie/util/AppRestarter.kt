package com.dashieapp.Dashie.util

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.dashieapp.Dashie.MainActivity
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * The one way the app restarts itself.
 *
 * ## Why this exists (board D-028)
 *
 * Tapping "Restart" in Settings crashed on a reporter's Lenovo CD-18781Y
 * (Android 8.1 / API 27):
 *
 * ```
 * java.lang.IllegalArgumentException: setTaskFromReuseOrCreateNewTask:
 *   task=… is in a different stack (1) than the parent of r=…MainActivity
 * ```
 *
 * It is **not** a missing `FLAG_ACTIVITY_NEW_TASK` — the call site already set
 * `NEW_TASK or CLEAR_TASK`. Both ingredients are in our own manifest:
 * [MainActivity] declares `<category android:name="android.intent.category.HOME"/>`
 * (`AndroidManifest.xml:195-196`, inside the activity block opening at `:169`), so
 * when Dashie is the default home app its task lives in the **home** stack, while
 * `SettingsActivity` (`:285-291`, `singleTop`, no `taskAffinity`) launches the
 * replacement into the **standard** stack. The existing task and the new record's
 * target stack disagree, and API 27 throws instead of coping.
 *
 * ⚠️ Our own kiosk guide recommends setting Dashie as the home app, so the
 * configuration that triggers this is one we tell people to use.
 *
 * ## The fallback is not invented — we already run it
 *
 * [com.dashieapp.Dashie.halite.diagnostics.CrashRecovery] restarts the app after a
 * fatal crash using a one-shot [AlarmManager] alarm, and does **not** hit this throw:
 * the alarm fires from outside any activity stack, so there is no task to reuse and
 * no stacks to disagree. This class reuses that exact shape as its fallback.
 *
 * Fast path first (instant, and correct on every device that can take it); the
 * deferred relaunch only when the direct start is refused.
 *
 * ## Loudness
 *
 * A fallback is a silent behaviour change unless it says so, so taking it emits a
 * grep-able `DROP:` WARN **and** a [PersistentLog] line — the latter because this
 * reproduces on a user's device and not on ours, and logcat is unreachable there
 * without adb (the blindness [board D-029] names).
 *
 * ## ⚠️ Verification status — READ THIS BEFORE RE-INVESTIGATING
 *
 * **This fix is UNVERIFIED against the real throw**, and was shipped knowing that
 * (John, 2026-09-17: *"Yes - ship A's crash fix"*).
 *
 * An API-27 arm64 emulator, with Dashie set as the only home app, **failed to
 * reproduce the crash in three arrangements**: Settings sharing MainActivity's task
 * in stack 0 (with and without a second launcher installed), and Settings in its
 * **own task in stack 1** with MainActivity as home in stack 0 — which is precisely
 * the *"is in a different stack (1)"* the exception names. All three restarted
 * cleanly, with zero throws.
 *
 * 🔴 **And no further emulator work can settle it.** The throw comes from
 * `ActivityStarter`, which is exactly the class OEMs patch, while the emulator runs
 * stock AOSP and the reporter's Lenovo CD-18781Y runs a vendor framework. **An AOSP
 * image cannot supply an OEM framework difference by construction.** Do not re-run
 * that route expecting a different answer.
 *
 * **What shipping this does and does not risk.** Where `startActivity` succeeds the
 * executed sequence is the same as before this class existed, so it cannot regress a
 * working device. The one real behaviour change: the catch takes **any**
 * [IllegalArgumentException] from `startActivity`, not only the cross-stack one — so
 * a different IAE that would have crashed now gets logged and recovered instead.
 * That is deliberate; matching on the exception *message* would be more brittle than
 * the thing it guards.
 */
object AppRestarter {

    private const val TAG = "AppRestarter"

    /** Matches CrashRecovery's ~2s deferral: prompt on an always-on device. */
    private const val RELAUNCH_DELAY_MS = 1500L

    /** Distinct from CrashRecovery's own request code so the two never collide. */
    private const val RELAUNCH_REQUEST_CODE = 0xD028

    /**
     * Restart the app back into [MainActivity], finishing [activity].
     *
     * @param reason short description of what asked for the restart, for the logs.
     * @param starter seam for tests only — the real caller never passes it. Production
     *   uses [Activity.startActivity]; a test injects a thrower to exercise the
     *   fallback, because the cross-stack throw cannot be provoked in Robolectric.
     */
    @JvmStatic
    @JvmOverloads
    fun restart(
        activity: Activity,
        reason: String = "",
        starter: (Intent) -> Unit = { activity.startActivity(it) }
    ) {
        val intent = Intent(activity, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startClearTask(activity, intent, reason, starter)
    }

    /**
     * The same guarded `NEW_TASK or CLEAR_TASK` launch for a destination that is NOT
     * [MainActivity], finishing [activity].
     *
     * D-028's throw is a property of the LAUNCH — a cross-stack `CLEAR_TASK` reuse — not of the
     * destination, so a site that re-enters Settings instead of the dashboard is exposed
     * identically and deserves the same fallback. The caller supplies the intent; this owns the
     * flags, the try/catch, the loudness and the deferral.
     *
     * @param intent where to go. Its flags are set here so no caller can half-set them.
     */
    @JvmStatic
    @JvmOverloads
    fun startClearTask(
        activity: Activity,
        intent: Intent,
        reason: String = "",
        starter: (Intent) -> Unit = { activity.startActivity(it) }
    ) {
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        val why = if (reason.isNotEmpty()) " ($reason)" else ""
        try {
            starter(intent)
            Log.i(TAG, "Restarting app$why")
        } catch (e: IllegalArgumentException) {
            // 🔴 D-028. The ONLY exception caught here, and deliberately so: this is the
            // cross-stack `CLEAR_TASK` refusal described in the class doc. Catching
            // Exception would also swallow real programming errors and turn this into a
            // restart that silently never happens — the failure mode is worse than the
            // crash, because a crash at least gets reported.
            Log.w(TAG, "DROP: direct restart refused$why — ${e.message}; using deferred relaunch")
            PersistentLog.warn(
                TAG,
                "direct restart refused$why (cross-stack CLEAR_TASK, D-028) — deferred relaunch scheduled"
            )
            scheduleRelaunch(activity, intent)
        }
        activity.finish()
    }

    /**
     * Schedule [MainActivity] via [AlarmManager], the way CrashRecovery does.
     * Inexact on purpose: no `SCHEDULE_EXACT_ALARM` permission needed.
     */
    private fun scheduleRelaunch(context: Context, intent: Intent) {
        val deferred = Intent(intent).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            RELAUNCH_REQUEST_CODE,
            deferred,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.set(
            AlarmManager.RTC,
            System.currentTimeMillis() + RELAUNCH_DELAY_MS,
            pendingIntent
        )
    }
}
