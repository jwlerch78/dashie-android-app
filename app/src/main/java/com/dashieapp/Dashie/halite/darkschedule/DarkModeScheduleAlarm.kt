package com.dashieapp.Dashie.halite.darkschedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import java.time.ZonedDateTime

/**
 * Light/Dark Mode's one alarm, armed at the next boundary and replaced on every recompute. Same shape as
 * KidLockScheduler: through the app's exact-or-inexact helper (ScreenRefreshScheduler.scheduleAlarmWithFallback)
 * when the screen controller exists, else straight to setAndAllowWhileIdle.
 */
class DarkModeScheduleAlarm(
    private val context: Context,
    /** The app's exact-or-inexact helper; returns false when it is not available yet. */
    private val schedule: (Long, PendingIntent, String) -> Boolean = { _, _, _ -> false },
) : DarkModeScheduleController.Alarm {

    private fun intent(): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_CODE,
        Intent(context, DarkModeScheduleReceiver::class.java).setAction(DarkModeScheduleReceiver.ACTION_BOUNDARY),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    override fun arm(at: ZonedDateTime?) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: run {
            PersistentLog.warn("DarkSchedule", "DROP: DARKSCHED no AlarmManager - resume/boot recompute only"); return
        }
        val pi = intent()
        if (at == null) { am.cancel(pi); return }
        val ms = at.toInstant().toEpochMilli()
        val viaHelper = try { schedule(ms, pi, "light/dark boundary") } catch (e: SecurityException) { false }
        if (!viaHelper) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
    }

    companion object { private const val REQUEST_CODE = 2702 }
}

/**
 * The boundary alarm and the two clock broadcasts: each is a recompute. Not bound (the process started for this
 * broadcast alone, nothing on screen) = logged and left to the next launch, which recomputes on boot.
 */
class DarkModeScheduleReceiver : BroadcastReceiver() {
    companion object { const val ACTION_BOUNDARY = "com.dashieapp.Dashie.halite.ACTION_DARK_SCHEDULE_BOUNDARY" }

    override fun onReceive(context: Context, intent: Intent) {
        val via = when (intent.action) {
            ACTION_BOUNDARY -> "alarm"
            Intent.ACTION_TIMEZONE_CHANGED -> "timezone"
            Intent.ACTION_TIME_CHANGED -> "time"
            else -> { PersistentLog.warn("DarkSchedule", "DROP: DARKSCHED receiver got ${intent.action}"); return }
        }
        if (DarkModeScheduleController.isBound()) { DarkModeScheduleController.recompute(via); return }
        PersistentLog.info("DarkSchedule", "DARKSCHED: $via while not running - the next launch applies it")
    }
}
