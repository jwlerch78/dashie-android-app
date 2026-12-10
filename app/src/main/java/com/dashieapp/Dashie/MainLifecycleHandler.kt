package com.dashieapp.Dashie

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.DailyRefreshReceiver
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.util.DeviceInfoHelper

/**
 * Handles lifecycle method bodies and app control operations for MainActivity.
 *
 * Extracted from MainActivity to reduce its size. MainActivity keeps thin overrides
 * that call super + delegate to this handler.
 *
 * @param activity The activity context
 * @param coordinator The coordinator holding component references
 * @param callbacks Callbacks for accessing components not on the coordinator
 */
class MainLifecycleHandler(
    private val activity: ComponentActivity,
    private val coordinator: MainActivityCoordinator,
    private val callbacks: Callbacks
) {
    companion object {
        private const val TAG = "DashieAuth"
    }

    interface Callbacks {
        fun getKioskController(): MainKioskController?
        fun getVoiceSetup(): MainVoiceSetup?
        fun getMemoryManager(): MainMemoryManager?
        fun getServiceManager(): MainServiceManager?
        fun getUrlHandler(): MainUrlHandler
        fun getDarkModeHandler(): MainDarkModeHandler?
        fun isTabletDevice(): Boolean
    }

    // Convenience accessors from coordinator
    private val halitePrefs get() = coordinator.halitePrefs
    private val webView get() = coordinator.webView
    private val haliteScreenController get() = coordinator.haliteScreenController
    private val dialogHost get() = coordinator.dialogHost
    private val haliteVoiceController get() = coordinator.haliteVoiceController
    private val permissionDelegate get() = coordinator.permissionDelegate

    // ============================================================
    // Lifecycle Methods
    // ============================================================

    /**
     * onResume body - handles URL checks, immersive mode, voice resume,
     * keyboard management, and permission validation.
     */
    fun onResume() {
        // Kid lock (B2): every resume re-reads the clock and settings, in EVERY build (not under ALLOW_URL_CONFIG).
        // This is what makes a lost boundary alarm harmless (O condition 1).
        com.dashieapp.Dashie.halite.lock.KidLockController.recompute("resume")
        // Light/Dark Mode: bound on the first resume (the dark-mode handler and screen controller exist by then), then
        // a recompute on every one, which is what makes a lost boundary alarm harmless.
        bindDarkScheduleIfNeeded()
        com.dashieapp.Dashie.halite.darkschedule.DarkModeScheduleController.recompute("resume")
        // A4: report "Display over other apps" on EVERY resume (the first is the boot; returning from the system
        // overlay page is one too). Unconditional - never gated on the lock mode (OverlayPermissionReporter).
        com.dashieapp.Dashie.halite.lock.OverlayPermissionReporter.check(activity, "resume")
        // Voice wake: the mic permission may have just been granted (the prompt pauses us). This is the
        // resume that RUNS — HaliteComponentRegistry.onResume() has no caller (found 2026-10-03).
        com.dashieapp.Dashie.halite.screensaver.SoundWakeMonitor.instance?.refresh("resume")
        if (BuildConfig.ALLOW_URL_CONFIG) {
            // Capture keyguard state at resume so we can diagnose
            // lockscreen-on-wake reports (Matt Stein 2026-05-04). Three
            // patterns to look for in this log:
            //   keyguardLocked=true → Dashie came up over the keyguard ✓
            //   keyguardLocked=false + secure=true → Android dismissed
            //     keyguard before our resume; setShowWhenLocked not
            //     honored (OEM-specific quirk, possibly Samsung)
            //   secure=false → no PIN, no keyguard to bypass
            val keyguardState = try {
                val km = activity.getSystemService(android.content.Context.KEYGUARD_SERVICE)
                    as? android.app.KeyguardManager
                if (km == null) "(no KeyguardManager)"
                else "locked=${km.isKeyguardLocked} secure=${km.isKeyguardSecure}"
            } catch (e: Throwable) {
                "(lookup failed: ${e.javaClass.simpleName})"
            }
            PersistentLog.info("LIFECYCLE", "onResume() keyguard=$keyguardState")
            // If we just came back from a pause, log which app(s) had foreground during the gap.
            // Used to confirm Fire TV idle-management activities (e.g. Still Watching) as
            // focus-stealers during overnight idle. Returns the package name of a known
            // Fire TV idle-killer if one was detected, else null.
            val idleKiller = com.dashieapp.Dashie.halite.diagnostics.CrashDiagnosticsCollector
                .logFocusStealersForPriorPause(activity.applicationContext)
            if (idleKiller != null) {
                halitePrefs?.let { prefs ->
                    com.dashieapp.Dashie.halite.diagnostics.FireTvIdleKillDialog
                        .showIfApplicable(activity as androidx.activity.ComponentActivity, prefs, idleKiller)
                }
            }
        }

        // Hide keyboard on resume to prevent it from appearing unexpectedly
        if (BuildConfig.ALLOW_URL_CONFIG) {
            val softInputFlags = android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            activity.window.setSoftInputMode(softInputFlags)

            val isTouchDevice = !DeviceInfoHelper.isFireTV() && !DeviceInfoHelper.isTVDevice(activity)
            if (isTouchDevice) {
                webView.clearFocus()
                activity.findViewById<android.view.View>(android.R.id.content)?.requestFocus()
            }
            hideKeyboard()
        }

        // Restart screensaver timer (was paused in onPause to prevent background triggering)
        if (BuildConfig.ALLOW_URL_CONFIG) {
            haliteScreenController?.onActivityResumed()
        }

        // Re-apply lock to app / immersive mode
        if (BuildConfig.ALLOW_URL_CONFIG) {
            if (halitePrefs?.lock?.lockToApp == true) {
                callbacks.getKioskController()?.startLockToApp()
            } else {
                callbacks.getKioskController()?.enableImmersiveMode(fastHide = false)
            }
        } else if (callbacks.isTabletDevice()) {
            callbacks.getKioskController()?.enableImmersiveMode(fastHide = true)
        }

        // For Halite: Check if URL changed while we were away
        if (BuildConfig.ALLOW_URL_CONFIG && halitePrefs != null) {
            // Check if returning from hardware Screen Off mode
            val returningFromScreenOff = haliteScreenController?.screenDimmer?.isScreenOff() == true
            if (returningFromScreenOff) {
                Log.i(TAG, "🔆 onResume: Returning from hardware Screen Off - waking screen")
                haliteScreenController?.screenDimmer?.screenOn()
            }

            haliteScreenController?.clearWakeFlags()

            // Check if returning from an external app screensaver
            val returningFromExternalApp = haliteScreenController?.isExternalAppActive() == true
            if (returningFromExternalApp) {
                Log.i(TAG, "🖼️ Returning from external app screensaver - waking screen")
                haliteScreenController?.onReturnFromExternalApp()
                val isTouchDevice = !DeviceInfoHelper.isFireTV() && !DeviceInfoHelper.isTVDevice(activity)
                if (isTouchDevice) {
                    webView.clearFocus()
                    activity.findViewById<android.view.View>(android.R.id.content)?.requestFocus()
                }
                hideKeyboard()
            }

            // Only check URL changes if NOT returning from external app AND NOT handling a URL intent
            // Skip URL check entirely when Dashie account is linked (WebView is on dashieapp.com, not HA)
            if (!returningFromExternalApp && !callbacks.getUrlHandler().isHandlingUrlIntent()
                && (halitePrefs?.account?.isLinked != true || halitePrefs?.account?.forceKioskMode == true)) {
                // The configured dashboard is HA by default — but on a custom-URL kiosk
                // the dashboard IS the custom URL (determineInitialUrl() loads it directly
                // into the WebView, no shell). Comparing that page against haUrl made every
                // onResume-after-load yank the kiosk back to Home Assistant.
                val conn = halitePrefs!!.connection
                val isCustomUrlKiosk = conn.isCustomUrlKiosk
                val currentUrl = if (isCustomUrlKiosk) conn.customUrl else conn.haUrl
                val webViewUrl = webView.url ?: ""

                val prefsBaseUrl = currentUrl.substringBefore("?").trimEnd('/')
                val webViewBaseUrl = webViewUrl.substringBefore("?").trimEnd('/')

                val webViewIsSubpath = webViewBaseUrl.startsWith("$prefsBaseUrl/")
                val isDashieLitePage = webViewBaseUrl.contains("/dashie-lite.html")
                val isKioskShellPage = webViewBaseUrl.contains("/kiosk-shell.html")

                Log.d(TAG, "🔧 URL check: prefs='$prefsBaseUrl' vs webView='$webViewBaseUrl' (isSubpath=$webViewIsSubpath, isDashieLite=$isDashieLitePage, isKioskShell=$isKioskShellPage, isCustomUrlKiosk=$isCustomUrlKiosk)")

                val isOnAuthPage = webViewUrl.contains("/auth/") || webViewUrl.contains("/login")
                if (webViewBaseUrl.isNotEmpty() &&
                    prefsBaseUrl != webViewBaseUrl &&
                    !webViewIsSubpath &&
                    !isDashieLitePage &&
                    !isKioskShellPage &&
                    currentUrl.isNotEmpty() &&
                    currentUrl != HalitePreferences.DEFAULT_HA_URL &&
                    !isOnAuthPage) {
                    Log.i(TAG, "🔧 Halite: URL changed from $webViewUrl to $currentUrl, reloading")
                    webView.loadUrl(currentUrl)
                }
            }

            checkHaliteVoiceOnResume()
            dialogHost?.continuePermissionSetupIfNeeded()
            permissionDelegate.continueOnboardingPermissionsIfNeeded()
            callbacks.getServiceManager()?.validateApiPermissionsOnResume()
            permissionDelegate.checkBatteryOptimizationOnStartup()
        }
    }

    /**
     * onWindowFocusChanged body - handles immersive mode reapplication,
     * system dialog dismissal for kiosk mode, and keyboard management.
     */
    fun onWindowFocusChanged(hasFocus: Boolean) {
        // Capture keyguard state on every focus change. Unlike onResume, this
        // fires when the Android keyguard appears OVER a setShowWhenLocked
        // activity (no onPause/onResume in that case) — so it's the only
        // reliable hook for the lockscreen-on-wake reports (Jules / Matt Stein).
        // Read: hasFocus=false + keyguard locked=true → keyguard covered us
        // (the bypass didn't hold); hasFocus=true → we're back on top.
        if (BuildConfig.ALLOW_URL_CONFIG) {
            val keyguardState = try {
                val km = activity.getSystemService(android.content.Context.KEYGUARD_SERVICE)
                    as? android.app.KeyguardManager
                if (km == null) "(no KeyguardManager)"
                else "locked=${km.isKeyguardLocked} secure=${km.isKeyguardSecure}"
            } catch (e: Throwable) {
                "(lookup failed: ${e.javaClass.simpleName})"
            }
            val showWhenLocked = try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                    val flag = activity.window.attributes.flags and
                        android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    "flagShowWhenLocked=${flag != 0}"
                } else "flagShowWhenLocked=n/a"
            } catch (e: Throwable) { "flagShowWhenLocked=(err)" }
            PersistentLog.info("SCREEN",
                "onWindowFocusChanged hasFocus=$hasFocus keyguard=$keyguardState $showWhenLocked")
        }

        // When Lock to App is enabled and we lose focus, dismiss system dialogs
        if (!hasFocus && BuildConfig.ALLOW_URL_CONFIG && halitePrefs?.lock?.lockToApp == true) {
            try {
                @Suppress("DEPRECATION")
                activity.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
                Log.d(TAG, "🔒 Dismissed system dialog (power menu blocked)")
            } catch (e: Exception) {
                Log.w(TAG, "🔒 Failed to dismiss system dialog: ${e.message}")
            }
        }

        val isKbShowing = isKeyboardShowing()
        if (BuildConfig.ALLOW_URL_CONFIG) {
            Log.d("FocusDebug", "onWindowFocusChanged: hasFocus=$hasFocus, keyboard=$isKbShowing")
        }

        // ROW 206 — ONE re-apply, reachable from BOTH focus-gain paths.
        //
        // Previously this lived only in the `!isKbShowing` branch below, so a focus return with
        // the keyboard showing SILENTLY skipped it and immersive mode was never restored — the
        // window kept whatever state the departing activity left it in until the app restarted.
        // The keyboard branch hid the keyboard and then also did not re-apply, so that path ended
        // with the keyboard gone AND immersive un-restored.
        //
        // ⚠️ PRE-EXISTING SILENT SKIP — identical in `release/v1.0.17` at these same line numbers,
        // so this is NOT PROVEN to be row 206's cause (six branch-diff negatives say the immersive
        // path has not changed at all). It is a real rule-2 silent drop and a plausible
        // contributor, given John's sequence began with a keyboard sign-in. Fixed on its own
        // merits; do not read this commit as "206 fixed".
        fun reapplyImmersive(reason: String) {
            if (BuildConfig.ALLOW_URL_CONFIG) {
                val useFastHide = halitePrefs?.lock?.lockToApp == true
                Log.d("FocusDebug", "Re-applying immersive mode (fastHide=$useFastHide, $reason)")
                callbacks.getKioskController()?.enableImmersiveMode(fastHide = useFastHide)
            } else if (callbacks.isTabletDevice()) {
                callbacks.getKioskController()?.enableImmersiveMode(fastHide = true)
            }
        }

        // If gaining focus and keyboard is unexpectedly showing, hide it
        if (hasFocus && isKbShowing) {
            val isTouchDevice = BuildConfig.ALLOW_URL_CONFIG &&
                !DeviceInfoHelper.isFireTV() && !DeviceInfoHelper.isTVDevice(activity)
            if (isTouchDevice) {
                webView.clearFocus()
                activity.findViewById<android.view.View>(android.R.id.content)?.requestFocus()
            }
            Log.w(
                "FocusDebug",
                "DROP: immersive re-apply DEFERRED on focus gain — the keyboard is showing. " +
                    "Until 2026-09-07 this path skipped the re-apply entirely and immersive was " +
                    "never restored; it now re-applies after the keyboard hide below (row 206)"
            )
            Handler(Looper.getMainLooper()).postDelayed({
                hideKeyboard()
                // The whole point of the fix: the deferred path ends with immersive restored.
                reapplyImmersive("deferred, after keyboard hide")
            }, 100)
        }

        if (hasFocus && !isKbShowing) {
            reapplyImmersive("focus gain")
        }
    }

    fun onPause() {
        com.dashieapp.Dashie.halite.diagnostics.CrashDiagnosticsCollector.persistLifecycleEvent(
            activity.applicationContext, "onPause"
        )
        // Mark the start of this pause window so the next onResume can attribute it.
        com.dashieapp.Dashie.halite.diagnostics.CrashDiagnosticsCollector.recordPauseStart(
            activity.applicationContext
        )
        if (BuildConfig.ALLOW_URL_CONFIG) {
            PersistentLog.info("LIFECYCLE", "onPause()")
            val stackTrace = Thread.currentThread().stackTrace
                .drop(2)
                .take(8)
                .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }
            PersistentLog.info("LIFECYCLE", "onPause stack: $stackTrace")

            // Pause screensaver timer so it doesn't trigger while app is in background
            haliteScreenController?.onActivityPaused()
        }
    }

    fun onStop() {
        if (BuildConfig.ALLOW_URL_CONFIG) {
            PersistentLog.info("LIFECYCLE", "onStop()")
            com.dashieapp.Dashie.halite.diagnostics.CrashDiagnosticsCollector.persistLifecycleEvent(
                activity.applicationContext, "onStop"
            )
        }
    }

    /**
     * Light/Dark Mode's controller, bound once. The handler is read through the callbacks on every flip, never held:
     * MainWebViewRecreation builds a new MainDarkModeHandler with each new WebView.
     */
    private fun bindDarkScheduleIfNeeded() {
        val c = com.dashieapp.Dashie.halite.darkschedule.DarkModeScheduleController
        val ctx = activity.applicationContext
        val owner = "MainActivity@" + Integer.toHexString(System.identityHashCode(activity))
        // Both sinks belong to THIS activity. Re-pointed on every resume (attach), never left on the first activity:
        // after a crash-recovery recreate, a sink captured at bind talked to a destroyed WebView (DarkModeScheduleController.attach).
        val apply = com.dashieapp.Dashie.halite.darkschedule.DarkModeScheduleController.Apply { dark, source ->
            if (activity.isDestroyed || activity.isFinishing) {
                com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn("DarkSchedule",
                    "DROP: DARKSCHED $source not sent - $owner is finishing/destroyed; retried when the next activity resumes")
                false
            } else callbacks.getDarkModeHandler()?.let { it.setDarkMode(dark, source); true } ?: false
        }
        val alarm = com.dashieapp.Dashie.halite.darkschedule.DarkModeScheduleAlarm(ctx) { t, pi, name ->
            haliteScreenController?.refreshScheduler?.let { it.scheduleAlarmWithFallback(t, pi, name); true } ?: false
        }
        if (c.isBound()) { c.attach(apply, alarm, owner); return }
        c.bind(
            prefs = com.dashieapp.Dashie.halite.preferences.DarkModeSchedulePreferences(ctx),
            isDark = { com.dashieapp.Dashie.devicecontrols.DarkModeManager.getStoredPreference(ctx) ?: false },
            apply = apply,
            alarm = alarm,
        )
        c.attach(apply, alarm, owner)
    }

    /**
     * onConfigurationChanged body - handles dark/light mode changes.
     */
    fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        val nightModeFlags = newConfig.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val isNowDark = nightModeFlags == android.content.res.Configuration.UI_MODE_NIGHT_YES
        Log.i(TAG, "🌓 onConfigurationChanged: uiMode night = $isNowDark")

        // Legacy sidebar theme refresh removed
        callbacks.getDarkModeHandler()?.notifyColorSchemeChanged(isNowDark)
    }

    // ============================================================
    // App Control Operations
    // ============================================================

    /**
     * Perform full app restart (kills process).
     * Uses AlarmManager to schedule restart after process exit.
     *
     * 🔴 **Declines to kill a process it cannot bring back (#11, `ThatTallGuy21`, Android 16).**
     * The relaunch below is an AlarmManager `PendingIntent` that starts an Activity AFTER
     * [Runtime.exit], i.e. a BACKGROUND activity start. Android 10+ refuses that unless the app is
     * exempt, and the refusal is SILENT — so this method used to log "Restart scheduled", exit, and
     * leave the device sitting on the launcher with Dashie gone. He reported exactly that: *"Restart
     * App returned me to the Android home screen"*, and nothing came back.
     *
     * The outcome cannot be checked the way [ForegroundLaunchCheck] checks a receiver's launch,
     * because after `exit(0)` there is no process left to do the checking. So the check has to be a
     * PRE-flight, and the repair has to be chosen before the kill.
     *
     * ⚠️ Gated on **API 29+** deliberately: background activity starts were permitted before
     * Android 10, so on API 23–28 (Fire OS 7, Android 9) the old path works with no exemption and
     * must keep working. Without that gate this "fix" would downgrade every restart on those boxes.
     */
    fun performRestartApp() {
        Log.i(TAG, "🔄 performRestartApp() - restarting app...")
        activity.runOnUiThread {
            val exemption = com.dashieapp.Dashie.halite.diagnostics.BackgroundLaunchExemption
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                !exemption.mayLaunchFromBackground(activity)
            ) {
                val msg = "DROP: RESTART_DOWNGRADED — a full restart would not come back on this " +
                    "device (${exemption.describe(activity)}), so the process was NOT killed; " +
                    "recreated the activity instead. ${exemption.FIX_HINT}"
                Log.w(TAG, msg)
                PersistentLog.warn("LAUNCH", msg)
                performSoftRestartApp()
                return@runOnUiThread
            }
            try {
                callbacks.getVoiceSetup()?.shutdown()

                val intent = activity.packageManager.getLaunchIntentForPackage(activity.packageName)
                intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

                val pendingIntent = android.app.PendingIntent.getActivity(
                    activity,
                    0,
                    intent,
                    android.app.PendingIntent.FLAG_CANCEL_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )

                val alarmManager = activity.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
                val triggerTime = System.currentTimeMillis() + 500

                val canUseExactAlarm = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    alarmManager.canScheduleExactAlarms()
                } else {
                    true
                }

                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                    if (canUseExactAlarm) {
                        alarmManager.setExactAndAllowWhileIdle(
                            android.app.AlarmManager.RTC_WAKEUP,
                            triggerTime,
                            pendingIntent
                        )
                        Log.i(TAG, "✅ Restart scheduled (exact, Doze-compatible), exiting process...")
                    } else {
                        alarmManager.setAndAllowWhileIdle(
                            android.app.AlarmManager.RTC_WAKEUP,
                            triggerTime,
                            pendingIntent
                        )
                        Log.i(TAG, "✅ Restart scheduled (inexact - exact alarm permission not granted), exiting process...")
                    }
                } else {
                    alarmManager.setExact(
                        android.app.AlarmManager.RTC_WAKEUP,
                        triggerTime,
                        pendingIntent
                    )
                    Log.i(TAG, "✅ Restart scheduled (exact), exiting process...")
                }
                // The three lines above record that the alarm was SCHEDULED, not that the
                // relaunch happened — nothing here can observe that, which is why the exemption is
                // pre-flighted above rather than verified after.
                activity.finishAffinity()
                Runtime.getRuntime().exit(0)
            } catch (e: Exception) {
                Log.e(TAG, "Error restarting app: ${e.message}", e)
            }
        }
    }

    /**
     * Reboot the entire device.
     * Tries device owner API first (no root needed), falls back to PowerManager (needs root).
     *
     * 🔴 **Returns the failure, and that return value is the whole of issue #6** (stranger-filed
     * off the Reddit post, 2026-09-06). `?cmd=rebootDevice` answered `{"status":"OK"}` on every
     * device: the work is posted to the UI thread, so the HTTP handler's `try/catch` had already
     * returned by the time anything was attempted, and the `SecurityException` was caught *here*
     * and turned into a Toast. A Toast is not an answer to an HTTP request — nobody is looking at
     * the tablet. **Home Assistant's reboot button reported success while nothing happened.**
     *
     * @return `null` when a reboot was actually initiated, otherwise the reason it was not, for
     *   the caller to put in the response. The Toast stays for whoever IS at the device.
     *
     * ⚠️ The latch is bounded and that bound is deliberate: on the success path the process is
     * being killed, so nothing reads the answer anyway; the wait only has to be long enough to
     * hear a *failure*, which is immediate. Called from the UI thread, `runOnUiThread` runs
     * inline and the latch is already open.
     */
    fun performRebootDevice(): String? {
        Log.i(TAG, "🔄 performRebootDevice() - rebooting device...")
        val outcome = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val done = java.util.concurrent.CountDownLatch(1)
        activity.runOnUiThread {
            try {
                rebootOnUiThread(outcome)
            } finally {
                done.countDown()
            }
        }
        if (!done.await(3, java.util.concurrent.TimeUnit.SECONDS)) {
            // Not a success: we genuinely do not know, and saying OK is what got us here.
            val msg = "reboot outcome unknown — the UI thread did not answer within 3s"
            Log.w(TAG, "DROP: rebootDevice — $msg")
            return msg
        }
        return outcome.get()
    }

    private fun rebootOnUiThread(outcome: java.util.concurrent.atomic.AtomicReference<String?>) {
        run {
            // Try device owner reboot first (API 24+, no root needed)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                try {
                    if (com.dashieapp.Dashie.halite.DeviceAdminHelper.isDeviceOwnerApp(activity)) {
                        Log.i(TAG, "🔄 Using device owner reboot")
                        com.dashieapp.Dashie.halite.DeviceAdminHelper.dpm(activity)?.reboot(
                            com.dashieapp.Dashie.halite.DeviceAdminHelper.component(activity)
                        )
                        return
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "🔄 Device owner reboot failed: ${e.message}")
                }
            }

            // Fall back to PowerManager.reboot (requires root/system app)
            try {
                val powerManager = activity.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                powerManager.reboot(null)
                Log.i(TAG, "✅ Device reboot initiated...")
            } catch (e: SecurityException) {
                val msg = "requires device owner setup or root"
                Log.e(TAG, "DROP: rebootDevice — $msg", e)
                outcome.set(msg)
                Toast.makeText(activity, "Reboot failed: $msg", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                Log.e(TAG, "DROP: rebootDevice — $msg", e)
                outcome.set(msg)
                Toast.makeText(activity, "Reboot failed: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Perform soft restart (recreates activity without killing process).
     */
    fun performSoftRestartApp() {
        Log.i(TAG, "🔄 performSoftRestartApp() - recreating activity...")
        activity.runOnUiThread {
            try {
                callbacks.getVoiceSetup()?.shutdown()
                activity.recreate()
                Log.i(TAG, "✅ Activity recreated")
            } catch (e: Exception) {
                Log.e(TAG, "Error soft restarting app: ${e.message}", e)
            }
        }
    }

    // ============================================================
    // Helper Methods
    // ============================================================

    /**
     * Handle daily refresh intent triggered by AlarmManager.
     */
    fun handleDailyRefreshIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(DailyRefreshReceiver.EXTRA_TRIGGER_DAILY_REFRESH, false) == true) {
            Log.i(TAG, "📅 Daily refresh intent received - triggering refresh")
            PersistentLog.info("REFRESH", "Intent received - triggering refresh")

            intent.removeExtra(DailyRefreshReceiver.EXTRA_TRIGGER_DAILY_REFRESH)

            Handler(Looper.getMainLooper()).postDelayed({
                com.dashieapp.Dashie.halite.diagnostics.MemoryMonitor.onMemoryPressureCallback?.invoke("scheduled", 0)
                haliteScreenController?.startDailyRefreshScheduler()
            }, 1000)
        }
    }

    /**
     * Check if voice should be initialized on resume.
     * Handles the case where user grants microphone permission externally.
     */
    private fun checkHaliteVoiceOnResume() {
        if (halitePrefs?.voice?.voiceEnabled != true) return
        if (haliteVoiceController?.isInitialized() == true) return

        if (permissionDelegate.hasMicrophonePermission()) {
            Log.i(TAG, "🎤 Voice permission granted externally - initializing voice on resume")
            haliteVoiceController?.checkPermissionAndInit()
        } else {
            // Standing rule 2 (D-227): this used to be a Log.d, so a tablet with voice ON and the mic
            // denied looked healthy in every diagnostic. Not re-prompted here (it would nag on every
            // wake); the Control Center card shows the state and its tap is the repair.
            com.dashieapp.Dashie.halite.diagnostics.PersistentLog.warn("VOICE",
                "DROP: voice enabled but RECORD_AUDIO not granted — voice cannot hear; repair via the Voice & AI card")
            if (DeviceInfoHelper.isFireTV()) {
                permissionDelegate.showMicrophonePermissionInstructions()
            }
        }
    }

    /**
     * Hide the soft keyboard.
     */
    fun hideKeyboard() {
        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        activity.currentFocus?.let {
            imm.hideSoftInputFromWindow(it.windowToken, 0)
        }
        imm.hideSoftInputFromWindow(webView.windowToken, 0)
    }

    /**
     * Check if the soft keyboard is currently showing.
     */
    fun isKeyboardShowing(): Boolean {
        val rootView = activity.window.decorView.rootView
        val rect = android.graphics.Rect()
        rootView.getWindowVisibleDisplayFrame(rect)
        val screenHeight = rootView.height
        val keypadHeight = screenHeight - rect.bottom
        return keypadHeight > screenHeight * 0.15
    }
}
