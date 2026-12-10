package com.dashieapp.Dashie

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log
import com.dashieapp.Dashie.halite.HalitePreferences

/**
 * Handles device boot and wake events to auto-launch Dashie.
 *
 * - BOOT_COMPLETED: Launches after device cold boot (controlled by startOnBoot preference)
 * - USER_PRESENT: Launches when device wakes from sleep (controlled by launchOnWake preference)
 *
 * Note: SCREEN_ON handling is done dynamically in DashieApiService since it cannot
 * be registered in the manifest on newer Android versions.
 *
 * This provides the same functionality as the "Launch on Boot" app from ITVlab.
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "DashieBootReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        // D-237: PersistentLog is otherwise initialised only by MainActivity's startup. A process started
        // for this boot broadcast has no Activity (and on Android 10+ may never get one), so every PersistentLog
        // line here fell back to logcat — which a Fire's chatty filter drops. init() is idempotent.
        com.dashieapp.Dashie.halite.diagnostics.PersistentLog.init(context)
        val prefs = HalitePreferences(context)

        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON" -> {
                // Bluetooth for HA (Smart Home P9) resumes on its own, whether or not the app's screen launches:
                // startOnBoot defaults OFF, and without this a reboot silently ended the scanner until someone opened
                // the app (measured on the Samsung, 10-04). sync() is a no-op unless the family turned it on.
                com.dashieapp.Dashie.halite.bluetooth.HaBleScannerService.sync(context)
                if (prefs.sleep.startOnBoot) {
                    Log.i(TAG, "📱 Boot completed (${intent.action}) - launching Dashie")
                    launchService(context)
                } else {
                    Log.i(TAG, "📱 Boot completed - NOT launching (startOnBoot disabled)")
                }
            }

            Intent.ACTION_USER_PRESENT -> {
                if (prefs.sleep.launchOnWake) {
                    Log.i(TAG, "👁️ Device wake detected - launching Dashie")
                    launchService(context)
                } else {
                    Log.d(TAG, "👁️ Device wake detected - NOT launching (launchOnWake disabled)")
                }
            }
        }
    }

    private fun launchService(context: Context) {
        // Direct activity launch from BOOT_COMPLETED/USER_PRESENT.
        // ⚠️ CORRECTED 2026-10-04 (board D-237): these broadcasts do NOT exempt a background activity
        // start. The old comment said they did, and that belief is why start-on-boot silently failed
        // on Android 10+: measured BAL-refused on a Samsung (14) and a Fire (11). What does exempt it is
        // "Display over other apps" (SYSTEM_ALERT_WINDOW) — proven on the Fire: same device, same build,
        // refused without it, launched with it — or Dashie being the default Home app.
        // Android 15+ restricts shortService FGS from BOOT_COMPLETED, so a FGS fallback
        // isn't viable on modern OS versions anyway.
        launchActivityDirect(context)
    }

    /**
     * Direct activity launch. On Android 10+ it opens Dashie only when Dashie holds "Display over other
     * apps" or is the Home app (see launchService); otherwise the system refuses it WITHOUT throwing, so
     * the outcome is checked 5 s later (BOOT_LAUNCH_OK / DROP: BOOT_LAUNCH_BLOCKED).
     */
    @Suppress("DEPRECATION")
    private fun launchActivityDirect(context: Context) {
        // Hold the broadcast open until BOTH outcome checks have read their answers: D-232's 1 s
        // screen-on check and D-237's 5 s did-Dashie-come-up check. Two releases, one finish().
        val pending = goAsync()
        val outstanding = java.util.concurrent.atomic.AtomicInteger(2)
        val release = { if (outstanding.decrementAndGet() == 0) pending.finish() }
        com.dashieapp.Dashie.halite.screensaver.ScreenWakeOutcome.observe(context, "boot launch") { release() }
        var verifying = false
        try {
            // Wake up the screen
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val wakeLock = powerManager.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or
                PowerManager.ON_AFTER_RELEASE,
                "DashieLite:BootReceiverWakeLock"
            )
            wakeLock.acquire(10000)

            // Create the launch intent
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("launched_from_boot", true)
            }

            context.startActivity(launchIntent)
            // D-237: startActivity does not throw when Android 14 refuses a background start, so this
            // line records the REQUEST. The outcome is BOOT_LAUNCH_OK / DROP: BOOT_LAUNCH_BLOCKED below.
            Log.i(TAG, "Direct activity launch requested")
            com.dashieapp.Dashie.halite.diagnostics.ForegroundLaunchCheck.verify(TAG, "BOOT_LAUNCH", "boot launch", context) { release() }
            verifying = true

            // Release wake lock after a moment
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (wakeLock.isHeld) {
                    wakeLock.release()
                }
            }, 5000)
        } catch (e: Exception) {
            Log.e(TAG, "Direct activity launch failed: ${e.message}")
        } finally {
            if (!verifying) release()   // no outcome check scheduled — don't hold the broadcast for it
        }
    }
}
