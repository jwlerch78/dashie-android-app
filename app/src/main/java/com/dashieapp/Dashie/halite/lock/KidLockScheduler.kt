package com.dashieapp.Dashie.halite.lock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import java.time.ZonedDateTime

/**
 * The kid lock's one alarm (B2, KS): armed at [KidLockState.Verdict.next] and replaced on every recompute. It goes
 * through the app's exact-or-inexact helper (ScreenRefreshScheduler.scheduleAlarmWithFallback) when the screen
 * controller exists, else straight to setAndAllowWhileIdle. Either way the alarm is an optimisation: recompute on
 * resume and boot is what guarantees the state (KidLockController).
 */
class KidLockScheduler(
    private val context: Context,
    /** The app's exact-or-inexact helper; returns false when it is not available yet. */
    private val schedule: (Long, PendingIntent, String) -> Boolean = { _, _, _ -> false },
) : KidLockController.Alarm {

    private fun intent(): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_CODE,
        Intent(context, KidLockReceiver::class.java).setAction(KidLockReceiver.ACTION_BOUNDARY),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    override fun arm(at: ZonedDateTime?) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: run {
            PersistentLog.warn("KidLock", "DROP: KIDLOCK no AlarmManager - resume/boot recompute only"); return
        }
        val pi = intent()
        if (at == null) { am.cancel(pi); return }
        val ms = at.toInstant().toEpochMilli()
        val viaHelper = try { schedule(ms, pi, "kid lock boundary") } catch (e: SecurityException) { false }
        if (!viaHelper) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
    }

    companion object { private const val REQUEST_CODE = 2701 }
}

/**
 * The boundary alarm and the two clock broadcasts (O condition 5): each is a recompute. Not bound (the app process
 * started for this broadcast alone) = logged and left to the next launch, which recomputes on boot.
 */
class KidLockReceiver : BroadcastReceiver() {
    companion object { const val ACTION_BOUNDARY = "com.dashieapp.Dashie.halite.ACTION_KID_LOCK_BOUNDARY" }

    override fun onReceive(context: Context, intent: Intent) {
        val via = when (intent.action) {
            ACTION_BOUNDARY -> "alarm"
            Intent.ACTION_TIMEZONE_CHANGED -> "timezone"
            Intent.ACTION_TIME_CHANGED -> "time"
            else -> { PersistentLog.warn("KidLock", "DROP: KIDLOCK receiver got ${intent.action}"); return }
        }
        if (KidLockController.isBound()) { KidLockController.recompute(via); return }
        // Dashie's process started for this broadcast alone: nothing on screen to pin. If the lock holds now, take the
        // screen back (resume then pins); the kid-tablet bit is a runtime fact, but only a kid tablet's row ever holds
        // kid lock settings, so the settings decide.
        val k = com.dashieapp.Dashie.halite.HalitePreferences(context).kidLock
        val offered = com.dashieapp.Dashie.halite.preferences.AlphaSurfaces.kidLock(
            com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences(context).accessLevel)
        val v = KidLockState.evaluate(true, offered, k.mode, k.lockAt, k.unlockAt, k.days, k.unlockedUntil, java.time.ZonedDateTime.now())
        com.dashieapp.Dashie.halite.diagnostics.PersistentLog.info("KidLock", "KIDLOCK: $via while not running -> ${if (v.locked) "locked (${v.reason})" else "unlocked"}")
        if (v.locked) KidTakeBack.ifNeeded(context, k.takeBack, via)
    }
}
