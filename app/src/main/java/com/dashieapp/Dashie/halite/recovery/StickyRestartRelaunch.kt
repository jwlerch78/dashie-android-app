package com.dashieapp.Dashie.halite.recovery

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.dashieapp.Dashie.MainActivity
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.edition.brandName
import com.dashieapp.Dashie.halite.diagnostics.BackgroundLaunchExemption
import com.dashieapp.Dashie.halite.diagnostics.ExitReasonAnalyzer
import com.dashieapp.Dashie.halite.diagnostics.ForegroundLaunchCheck
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.preferences.PerformancePreferences

/**
 * Bring MainActivity back after the process was killed, from a START_STICKY service restart (board BW1 (a)+(b),
 * 2026-10-11; `.reference/threads/BW-STRUCTURE-process-death-recovery.md`).
 *
 * WHY ONE PLACE, TWO CALLERS. This logic lived in `DashieApiService` only, and that service runs only when a
 * consumer needs it (REST API, RTSP, camera motion-wake: `ApiServiceConsumers.needed`). A normal household has
 * none, so after a kill nothing tried to reopen Dashie (measured on the Fire, 2026-10-11: only the keep-alive
 * service restarted, launcher left in front, with "Display over other apps" GRANTED). `DashieKeepAliveService`
 * is started for every device and Android restarts it after a kill too, so it now calls this as well. Moved,
 * not copied (seam rule): both services call [onStickyRestart].
 *
 * ONE KILL, ONE DECISION. Both services can restart after the same kill (the API service ~1 s, keep-alive
 * ~1-11 s). The first to arrive decides; a different source arriving within [HANDLED_WINDOW_MS] logs INFO
 * `already-handled` instead of a second launch or a second DROP. A relaunch is still rate-limited by the
 * original [COOLDOWN_MS] (a genuine repeat kill inside it stays `DROP: … cooldown`).
 *
 * THE GUARD IS "DISPLAY OVER OTHER APPS" ONLY: our POLICY, from one measurement, not a platform fact in general.
 * (b) briefly used `BackgroundLaunchExemption.isExempt` (overlay OR Home app; deleted 2026-10-11, replaced by
 * [BackgroundLaunchExemption.mayLaunchFromBackground]). On the Samsung SM-X200, Android 14,
 * 2026-10-11 12:20 (board BW1 arm ④), Dashie HELD the Home role with the overlay off, and the relaunch from the
 * restarted service was refused: `Background activity launch blocked … (BAL_BLOCK)`, then our check logged
 * `OOM_RELAUNCH_BLOCKED homeApp=true`. So the Home half bought a refused start instead of a clean skip.
 * Android 10-13 and Fire OS are UNMEASURED, and the deliberate Fire OS reading was dropped (John 10-11: setting a
 * Home app there needs adb, "not practical for the average family"). The skip line carries `homeApp=` (via describe)
 * as data, so field `not-exempt … homeApp=true` DROPs are the evidence for whether Home is ever worth re-adding. For a
 * device without the overlay permission, the real repair is getting it granted, not a different exemption.
 */
object StickyRestartRelaunch {

    private const val TAG = "StickyRelaunch"
    const val COOLDOWN_MS = 60_000L
    const val HANDLED_WINDOW_MS = 30_000L
    private const val PREFS = "dashie_service_prefs"                 // the pre-move file; keeps the cooldown history
    private const val PREF_LAST_RELAUNCH = "last_oom_relaunch_time"  // the pre-move key, unchanged
    private const val PREF_LAST_HANDLED_AT = "sticky_restart_handled_at"
    private const val PREF_LAST_HANDLED_BY = "sticky_restart_handled_by"
    private const val PREF_LAST_HANDLED_WHAT = "sticky_restart_handled_what"

    sealed class Decision {
        object Relaunch : Decision() { override fun toString() = "relaunch" }
        data class Skip(val reason: String, val detail: String = "", val expected: Boolean = false) : Decision()
    }

    /** Everything [decide] reads, gathered once, so the decision itself is pure and testable. */
    data class Inputs(
        val source: String,
        val nowMs: Long,
        val activityAlive: Boolean,
        val benignExit: String?,            // non-null = a benign previous exit, described
        val autoReloadOnCrash: Boolean,
        val exempt: Boolean,
        val exemptDetail: String,
        val lastRelaunchMs: Long,
        val lastHandledMs: Long,
        val lastHandledBy: String?,
        val lastHandledWhat: String?,
    )

    /** Pure. The guard order is the pre-move order, with the source dedupe first. */
    fun decide(i: Inputs): Decision {
        if (i.lastHandledBy != null && i.lastHandledBy != i.source && i.nowMs - i.lastHandledMs in 0 until HANDLED_WINDOW_MS) {
            return Decision.Skip("already-handled", "by ${i.lastHandledBy} ${(i.nowMs - i.lastHandledMs) / 1000}s ago: ${i.lastHandledWhat}", expected = true)
        }
        if (i.activityAlive) return Decision.Skip("activity-alive", expected = true)
        if (i.benignExit != null) return Decision.Skip("benign-exit", "exit=${i.benignExit}", expected = true)
        if (!i.autoReloadOnCrash) return Decision.Skip("auto-reload-off", "Advanced › 'Auto reload on forced shutdown' is off")
        if (!i.exempt) return Decision.Skip("not-exempt", "${i.exemptDetail}. ${BackgroundLaunchExemption.FIX_HINT}")
        if (i.nowMs - i.lastRelaunchMs < COOLDOWN_MS) {
            return Decision.Skip("cooldown", "last relaunch ${(i.nowMs - i.lastRelaunchMs) / 1000}s ago, cooldown ${COOLDOWN_MS / 1000}s")
        }
        return Decision.Relaunch
    }

    private var wakeLock: PowerManager.WakeLock? = null

    /** Called from a service's onStartCommand when its intent is null (= a START_STICKY restart after a kill). */
    fun onStickyRestart(service: Context, source: String) {
        val ctx = service.applicationContext
        // A process started for a sticky restart has no Activity, so PersistentLog is not initialised yet and every
        // line below would fall back to logcat (measured on the Fire, 2026-10-11 11:54: the keep-alive source's
        // decision lines were logcat-only). init() is idempotent; DashieApiService.onCreate does the same (D-237).
        PersistentLog.init(ctx)
        PersistentLog.warn("SERVICE", "START_STICKY restart detected (null intent) source=$source - relaunching MainActivity")
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val perfPrefs = PerformancePreferences(ctx)
        val inputs = Inputs(
            source = source,
            nowMs = System.currentTimeMillis(),
            activityAlive = MainActivity.isInstanceAlive,
            benignExit = benignExit(ctx),
            autoReloadOnCrash = perfPrefs.autoReloadOnCrash,
            exempt = BackgroundLaunchExemption.mayLaunchFromBackground(ctx),   // overlay ONLY - see the class doc (arm ④)
            exemptDetail = BackgroundLaunchExemption.describe(ctx),
            lastRelaunchMs = prefs.getLong(PREF_LAST_RELAUNCH, 0),
            lastHandledMs = prefs.getLong(PREF_LAST_HANDLED_AT, 0),
            lastHandledBy = prefs.getString(PREF_LAST_HANDLED_BY, null),
            lastHandledWhat = prefs.getString(PREF_LAST_HANDLED_WHAT, null),
        )
        val decision = decide(inputs)
        if (!(decision is Decision.Skip && decision.reason == "already-handled")) {
            prefs.edit().putLong(PREF_LAST_HANDLED_AT, inputs.nowMs).putString(PREF_LAST_HANDLED_BY, source)
                .putString(PREF_LAST_HANDLED_WHAT, if (decision is Decision.Skip) decision.reason else "relaunch").commit()
        }
        when (decision) {
            is Decision.Skip -> logSkip(decision, source)
            Decision.Relaunch -> {
                prefs.edit().putLong(PREF_LAST_RELAUNCH, inputs.nowMs).commit()
                relaunch(ctx, perfPrefs.lastWebViewUrl, source)
            }
        }
    }

    private fun logSkip(s: Decision.Skip, source: String) {
        val tail = if (s.detail.isEmpty()) "" else " (${s.detail})"
        if (s.expected) {
            Log.i(TAG, "RELAUNCH_SKIPPED reason=${s.reason} source=$source$tail")
            PersistentLog.info("SERVICE", "RELAUNCH_SKIPPED reason=${s.reason} source=$source$tail")
        } else {
            Log.w(TAG, "DROP: RELAUNCH_SKIPPED reason=${s.reason} source=$source$tail")
            PersistentLog.warn("SERVICE", "DROP: RELAUNCH_SKIPPED reason=${s.reason} source=$source$tail - the device is left off Dashie")
        }
    }

    /**
     * Don't treat benign, self-recovering kills as crashes: app-op grant changes ("<OP> changed.") force-restart the
     * app and the system restores the task itself; upgrades and user stops aren't crashes. Genuine reaps (Fire OS
     * "excessive cpu" / "empty", REASON_LOW_MEMORY) and a runtime-permission revoke don't match and still recover.
     */
    private fun benignExit(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val exit = ExitReasonAnalyzer.analyzePreviousExit(ctx, 0)
        val benign = when (exit) {
            is ExitReasonAnalyzer.ExitAnalysis.AppUpgrade,
            is ExitReasonAnalyzer.ExitAnalysis.UserStopped -> true
            is ExitReasonAnalyzer.ExitAnalysis.Other -> exit.description.endsWith(" changed.")
            else -> false
        }
        return if (benign) exit.toString() else null
    }

    /** Wake the screen (a foreground service may), then start the activity; read the outcome after. */
    private fun relaunch(ctx: Context, savedUrl: String, source: String) {
        Log.i(TAG, "relaunch: waking screen and relaunching MainActivity (source=$source)")
        val main = Handler(Looper.getMainLooper())
        main.postDelayed({
            try {
                com.dashieapp.Dashie.halite.screensaver.ScreenWakeOutcome.observe(ctx, "OOM relaunch")  // D-232
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock?.let { if (it.isHeld) it.release() }
                @Suppress("DEPRECATION")
                wakeLock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "DashieLite:OomRecoveryWake"
                ).also { it.acquire(10_000) }
            } catch (e: Exception) {
                Log.e(TAG, "relaunch: failed to wake screen: ${e.message}")
            }
            main.postDelayed({
                // The system / the other service may have restored the activity during the delays.
                if (MainActivity.isInstanceAlive) {
                    PersistentLog.info("SERVICE", "OOM recovery aborted - MainActivity came back during delay (source=$source)")
                    return@postDelayed
                }
                try {
                    ctx.startActivity(launchIntent(ctx, savedUrl))
                    PersistentLog.info("SERVICE", "OOM_RELAUNCH requested: startActivity called (source=$source)")
                    // startActivity does not throw when a background start is refused: read the OUTCOME.
                    ForegroundLaunchCheck.verify(TAG, "OOM_RELAUNCH", "OOM relaunch", ctx) {}
                } catch (e: Exception) {
                    PersistentLog.warn("SERVICE", "DROP: OOM_RELAUNCH_FAILED startActivity threw (${e.message}) - trying the notification (source=$source)")
                    postRecoveryNotification(ctx, savedUrl)
                }
            }, 500)
        }, 2000)
    }

    private fun launchIntent(ctx: Context, savedUrl: String) = Intent(ctx, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        putExtra("from_oom_recovery", true)
        if (savedUrl.isNotEmpty()) putExtra("oom_recovery_url", savedUrl)
    }

    /** Heads-up notification the user can tap (setFullScreenIntent was dropped with USE_FULL_SCREEN_INTENT for Play). */
    private fun postRecoveryNotification(ctx: Context, savedUrl: String) {
        val pending = PendingIntent.getActivity(
            ctx, System.currentTimeMillis().toInt(), launchIntent(ctx, savedUrl),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val channelId = "dashie_foreground_channel"
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(channelId, "App Recovery", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Used to recover ${ctx.brandName()} after system kill"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
        }
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(ctx, channelId)
                .setContentTitle(ctx.brandName()).setContentText("Recovering dashboard...")
                .setSmallIcon(R.drawable.ic_launcher_foreground).setContentIntent(pending).setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(ctx)
                .setContentTitle(ctx.brandName()).setContentText("Recovering dashboard...")
                .setSmallIcon(R.drawable.ic_launcher_foreground).setContentIntent(pending).setAutoCancel(true)
                .setPriority(Notification.PRIORITY_HIGH).build()
        }
        val id = 9998  // different from DashieApiService.bringToForeground's 9999
        nm.notify(id, notification)
        Log.i(TAG, "recovery: heads-up notification posted")
        Handler(Looper.getMainLooper()).postDelayed({ nm.cancel(id) }, 5000)
    }
}
