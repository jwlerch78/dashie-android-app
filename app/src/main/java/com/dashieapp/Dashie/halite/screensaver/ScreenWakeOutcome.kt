package com.dashieapp.Dashie.halite.screensaver

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * Did the screen actually come on? An OBSERVER for every hardware screen wake (board D-232).
 *
 * Found on the Samsung SM-X200 (Android 14), 2026-10-04: with Dashie's notifications blocked —
 * the default, since nothing asked for POST_NOTIFICATIONS — the OS cancels our
 * `ACQUIRE_CAUSES_WAKEUP` wake lock (`Screen on NOT allowed for notification blocked apps`).
 * After a POWER-BUTTON screen-off the display then stays dark, while every Dashie log line says
 * the wake succeeded. After a SLEEP-key off the Activity turn-screen-on path still woke it.
 *
 * ## Contract
 * Call [observe] at the START of a wake site, before it does anything: it reads whether the
 * screen is off NOW, and if so checks one second later whether it came on. It changes nothing.
 *
 * ⚠️ It is deliberately NOT a shared acquire helper. The five wake sites differ in flags, timeout,
 * tag and lock ownership (table on board D-233/D-234); a helper that acquired would have to
 * normalise them, changing OOM relaunch and boot launch. Those are left byte-identical.
 *
 * Sites (android `1e0196709`): ScreenHardwareController.wakeDeviceHardware (every sensor / voice /
 * wake-word wake), DashieApiService.wakeScreen / relaunchAfterOomKill / bringToForegroundInternal,
 * BootReceiver.launchActivityDirect.
 *
 * ## Outcomes (EVERY call logs exactly one line, so an absence is readable)
 * - already on when the wake began → `SCREEN_WAKE_SKIP` (logcat INFO: nothing to verify)
 * - on, notifications allowed → `SCREEN_WAKE_OK` (logcat INFO)
 * - on, notifications blocked → `SCREEN_WAKE_RECOVERED` (INFO: the user saw nothing wrong — a
 *   DROP here would teach people to ignore DROPs)
 * - dark, notifications blocked → `DROP: SCREEN_WAKE_BLOCKED`
 * - dark, notifications allowed → `DROP: SCREEN_WAKE_FAILED` — a catch-all with NO known trigger;
 *   it ships unexercised by design, so its silence is not coverage.
 *
 * ⚠️ SKIP and OK go to logcat only (they fire on every wake and would flood PersistentLog). On a
 * Fire tablet logcat's default 256K buffer + `chatty` silently drops Dashie lines (measured: 3 of
 * 24,324 survived in 7 min) — a missing SKIP there is NOT evidence the site was skipped or never
 * reached unless the buffer was raised first (`adb logcat -G 16M`; memory fire_logcat_chatty_drops).
 *
 * Lifecycle: holds only the application context and a main-looper handler, so the delayed read
 * cannot outlive or leak an Activity; it never throws (every read is null-safe and the whole
 * check is guarded).
 */
object ScreenWakeOutcome {

    private const val TAG = "ScreenWakeOutcome"

    /** Recovery measured at 29 ms on the Samsung; 1 s is ~34× headroom without reading a later state. */
    private const val CHECK_DELAY_MS = 1000L

    private val handler = Handler(Looper.getMainLooper())

    /**
     * @param source who is waking the screen (logged verbatim).
     * @param onDone always called exactly once — immediately if no check is scheduled. Lets a
     *   BroadcastReceiver hold `goAsync()` open until the read has happened.
     */
    fun observe(context: Context, source: String, onDone: (() -> Unit)? = null) {
        val app = context.applicationContext
        val wasDark = try {
            (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == false
        } catch (e: Exception) {
            false
        }
        if (!wasDark) {   // already on: nothing to verify — but say so, or "skipped" reads as "never called"
            Log.i(TAG, "SCREEN_WAKE_SKIP source=$source — screen already on")
            onDone?.invoke()
            return
        }
        handler.postDelayed({
            try {
                check(app, source)
            } catch (e: Exception) {
                PersistentLog.warn("SCREEN", "DROP: SCREEN_WAKE_CHECK_FAILED source=$source — ${e.message}")
            } finally {
                onDone?.invoke()
            }
        }, CHECK_DELAY_MS)
    }

    private fun check(app: Context, source: String) {
        val interactive = (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive
        if (interactive == null) {
            PersistentLog.warn("SCREEN", "DROP: SCREEN_WAKE_CHECK_FAILED source=$source — no PowerManager")
            return
        }
        val notificationsOn = NotificationManagerCompat.from(app).areNotificationsEnabled()
        when {
            interactive && notificationsOn -> Log.i(TAG, "SCREEN_WAKE_OK source=$source")
            interactive -> PersistentLog.info("SCREEN",
                "SCREEN_WAKE_RECOVERED source=$source — notifications are off, so the OS refuses our " +
                    "wake lock; the screen came on another way")
            !notificationsOn -> PersistentLog.warn("SCREEN",
                "DROP: SCREEN_WAKE_BLOCKED source=$source — screen still off 1 s after the wake: the OS " +
                    "cancels screen-on for an app whose notifications are blocked (D-232). Fix: allow notifications")
            else -> PersistentLog.warn("SCREEN",
                "DROP: SCREEN_WAKE_FAILED source=$source — screen still off 1 s after the wake, notifications " +
                    "allowed: cause unknown")
        }
    }
}
