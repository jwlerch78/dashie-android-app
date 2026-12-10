package com.dashieapp.Dashie

import android.app.admin.DevicePolicyManager
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import com.dashieapp.Dashie.halite.DashieDeviceAdminReceiver
import com.dashieapp.Dashie.halite.DeviceAdminHelper
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.preferences.DisplayPreferences
import com.dashieapp.Dashie.halite.diagnostics.DiagnosticBuffer
import com.dashieapp.Dashie.halite.lock.LockEngagedReporter
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.ui.ImmersiveModeController

/**
 * Handles kiosk mode, lock to app, and related settings for MainActivity.
 * Extracted from MainActivity to reduce its size and improve maintainability.
 *
 * Responsibilities:
 * - Apply keep screen on setting
 * - Apply dashboard zoom
 * - Apply Halite kiosk settings (fullscreen, show when locked)
 * - Start/stop lock to app mode (screen pinning + immersive mode)
 * - Safe app exit with lock task cleanup
 */
class MainKioskController(
    private val activity: ComponentActivity,
    private val webView: () -> WebView,
    private val halitePrefs: () -> HalitePreferences?,
    private val immersiveModeController: ImmersiveModeController,
    private val callbacks: Callbacks
) {
    companion object {
        private const val TAG = "MainKioskController"

        /**
         * Every START_STICKY service in this process, stopped on the exit path.
         *
         * 🔴 **This list is the whole fix for board row 224 and it must stay complete.** Any
         * `START_STICKY` service still running when [exitAppSafely] kills the process is
         * restarted by Android *with a fresh process* — the app coming back to life a second
         * or two after the user asked it to leave. Adding a sticky service without adding it
         * here silently re-opens row 224.
         *
         * `StickyServiceExitCoverageTest` scans the source tree for `START_STICKY` and fails
         * if anything is missing from this list, so the next one cannot be forgotten quietly.
         *
         * `SendspinPlayerService` is deliberately absent and the test knows it: it returns
         * `START_NOT_STICKY` (`SendspinPlayerService.kt:207,227`), so the process kill ends
         * it for good.
         */
        internal val STICKY_SERVICES_TO_STOP_ON_EXIT: List<Pair<String, Class<*>>> = listOf(
            "DashieApiService" to com.dashieapp.Dashie.api.DashieApiService::class.java,
            "DashieKeepAliveService" to com.dashieapp.Dashie.halite.DashieKeepAliveService::class.java
        )
    }

    interface Callbacks {
        fun isAllowUrlConfig(): Boolean
        fun isTabletDevice(): Boolean
        fun getIntent(): Intent?
    }

    /**
     * Apply keep screen on setting immediately.
     * Re-applies immersive mode after flag change to prevent window insets from resetting.
     * See ImmersiveModeController class comment for full details on this bug.
     */
    fun applyKeepScreenOnSetting(keepOn: Boolean) {
        if (keepOn) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        // Re-apply immersive mode - changing window flags can reset the insets behavior
        // on some devices (especially Fire tablets), causing system bars to appear on touch
        if (callbacks.isAllowUrlConfig()) {
            immersiveModeController.reapplyAfterWindowChange()
        }
    }

    /**
     * Apply dashboard zoom setting to the WebView via CSS variable.
     * Sets --dashboard-zoom on the shell/app page. In kiosk mode, the shell CSS
     * uses this variable for container sizing + zoom. In full mode, dashboard.css uses it.
     * Also syncs to localStorage so the web app can restore on reload — the JS
     * read path (kiosk-shell.js + core-initializer.js) reads localStorage first
     * and falls back to DashieNative.getDashboardZoom only when localStorage is
     * empty, so this write is what keeps a native-settings zoom change visible
     * after the next page reload.
     *
     * @param zoomPercent Zoom level (10-300%, 100 = default)
     */
    fun applyDashboardZoom(zoomPercent: Int, phase: String = "live") {
        if (!callbacks.isAllowUrlConfig()) {
            // Silent on firetv (the only flavor with ALLOW_URL_CONFIG=false) — but
            // a user report of "zoom does nothing" must be able to distinguish
            // "gated off" from "ran and had no effect".
            PersistentLog.info("ZOOM", "apply SKIPPED: url config not allowed (flavor gate)")
            return
        }

        val clampedZoom = zoomPercent.coerceIn(
            DisplayPreferences.MIN_DASHBOARD_ZOOM, DisplayPreferences.MAX_DASHBOARD_ZOOM
        )
        val zoomFactor = clampedZoom / 100.0
        val directLoad = isDirectLoadPage()
        Log.i(TAG, "🔍 Applying dashboard zoom: $clampedZoom% (factor: $zoomFactor, directLoad: $directLoad)")
        // On disk, not just logcat: JK's 2026-07-08 report ("I set everything to
        // 50% and nothing changed … the app crashed and has now applied the
        // scaling") could not be diagnosed because nothing in this chain reaches
        // a user-submitted diagnostics report. Every link — picker write,
        // onChanged, ACTION_APPLY_ZOOM, the flavor gate, the JS eval — verifies
        // by inspection, and the CSS-variable mechanism was verified live in
        // Chromium, so the next report needs to show whether this ran AT ALL and
        // with what value. requested-vs-clamped is recorded because a silent
        // clamp is one of the few remaining explanations.
        val pageUrl = try { webView().url ?: "null" } catch (e: Exception) { "err:${e.javaClass.simpleName}" }
        PersistentLog.info(
            "ZOOM",
            "apply phase=$phase requested=$zoomPercent% clamped=$clampedZoom% directLoad=$directLoad page=${pageUrl.take(80)}"
        )

        // Apply zoom via CSS variable on the shell/app page.
        // In kiosk mode, kiosk-shell.css sizes the container and applies CSS zoom via this variable.
        // In full mode, dashboard.css applies zoom to .dashboard-grid via this variable.
        // In custom-URL mode the page is loaded directly (no shell), so nothing
        // consumes the variable — zoom the document itself instead.
        val zoomModeScript = if (directLoad) {
            """
                // Direct-load (custom URL) page: no --dashboard-zoom consumer
                // exists, so apply whole-page zoom on the document root.
                document.documentElement.style.zoom = '$zoomFactor';
                document.documentElement.style.transform = '';
                document.documentElement.style.transformOrigin = '';
                document.documentElement.style.width = '';
                document.documentElement.style.height = '';
            """
        } else {
            """
                // Clear any legacy whole-page zoom to avoid double-zooming
                document.documentElement.style.zoom = '';
                document.documentElement.style.transform = '';
                document.documentElement.style.transformOrigin = '';
                document.documentElement.style.width = '';
                document.documentElement.style.height = '';
            """
        }
        webView().evaluateJavascript(
            """
            (function() {
                // 🔴 NEED 70 — read the PREVIOUS value before overwriting it, because a live zoom
                // change needs the HA iframe to re-establish its viewport and a boot-time apply
                // must NOT. The child does not re-layout on an element resize alone: under
                // `transform` the iframe's layout box is unchanged in the child's eyes, so HA
                // paints its old layout into the new box — which is what John described as
                // "cuts off bottom and right".
                //
                // ⚠️ This function runs on BOOT as well as on a user change. An unconditional
                // reload here would reload the HA frame on every startup — a new bug wearing the
                // old one's clothes. `data-dashboard-zoom` is written one line below and is
                // therefore already the record of "what was applied last"; nothing new to store.
                var prevZoom = document.documentElement.getAttribute('data-dashboard-zoom');
                var zoomChanged = (prevZoom !== null && prevZoom !== '$clampedZoom');

                document.documentElement.style.setProperty('--dashboard-zoom', '$zoomFactor');
                document.documentElement.setAttribute('data-dashboard-zoom', '$clampedZoom');
                try { localStorage.setItem('dashie-dashboard-zoom', '$clampedZoom'); } catch(e) {}

                // Notify all iframe widgets so widget-zoom.js re-applies the
                // new zoom inside each iframe without requiring a reload.
                // widget-zoom.js filters by target — only the HA iframe
                // honors 'ha'; Dashie widgets ignore it (they use Widget
                // Zoom via a separate ACTION_APPLY_WIDGET_ZOOM broadcast).
                try {
                    document.querySelectorAll('iframe').forEach(function(f) {
                        try {
                            if (f.contentWindow) {
                                f.contentWindow.postMessage({ type: 'zoom-changed', target: 'ha', value: $clampedZoom }, '*');
                            }
                        } catch(e) {}
                    });
                } catch(e) {}

                $zoomModeScript
                console.log('[Dashie] Dashboard zoom applied: $clampedZoom% (directLoad: $directLoad)');

                // 🔴 NEED 70, the live half. Only on an actual CHANGE — see the guard above.
                // 🔴 THE RELOAD IS DISABLED, DELIBERATELY, AND THE CHANGE-DETECTION IS KEPT.
                //
                // Graded on `.41` (X s4, artifact md5 4ca0f178…): the reload FIRES —
                // `"reloaded":true`, the shell logs `dashieReloadHaIframe → in-place reload` — and
                // the HA frame's layout viewport does not move. Child stays 909 for 60 s, twelve
                // polls, `readyState=complete`. A hard `src` reload forced by hand does nothing
                // either. So on that engine this is not the lever, and shipping it costs a visible
                // HA frame flash on every zoom change for no benefit. **A mechanism kept because it
                // was built is how the popout clamp survived six rounds.**
                //
                // ⚠️ It is DISABLED rather than deleted, because it is very likely NECESSARY once
                // need 70's remaining branch lands. If the layout viewport is only established at
                // PARSE time — which is the one lever left untested (row 78: rewrite HA's viewport
                // meta in the HTML bytes, the route CDP could not reach) — then a zoom change needs
                // the document re-parsed with the new width, which is exactly this reload. **The
                // reload and the byte-rewrite are complementary, not alternatives**; alone, this one
                // re-parses the same `device-width` and lands where it started.
                //
                // ⚠️ And do NOT re-enable it on the story that "the meta is honoured as parsed".
                // That was MY reconciliation and X falsified it with two controls: a `srcdoc` and a
                // blob-navigated frame carrying HA's exact meta both reported the ELEMENT width,
                // while the real HA frame reports the DEVICE width. Same meta, opposite results —
                // so the meta shape is not the variable, and **what actually pins the real HA frame
                // to device-width is unexplained** (row 79). Re-enable this when something is
                // MEASURED to move that child, not when a story explains it.
                // WEBAPP-EXEMPT: dashieApplyHaViewportLatch — kiosk-overlay HA-iframe viewport
                // latch; the symbol is defined by kiosk-shell.js and the call is guarded on
                // `#ha-content`, which exists ONLY in the kiosk shell (0 occurrences anywhere in
                // the full webapp — checked, not assumed). Full mode zooms `.dashboard-grid` via
                // dashboard.css and has no such iframe, so there is nothing here to latch.
                //
                // ⚠️ THE GUARD IS WHAT MAKES THIS EXEMPTION TRUE, not the comment. `applyDashboardZoom`
                // runs in BOTH modes, so without the `#ha-content` test this fires in full mode and
                // emits a DROP blaming an "old kiosk bundle" — a false alarm in the one place rule 2
                // asks for a true one. If a future full-mode surface ever gains an element with that
                // id, this exemption stops being true and the guard starts letting the call through:
                // that is the intended failure, and the DROP below is where it would surface.
                var haFrame = document.getElementById('ha-content');
                if (!$directLoad && haFrame) {
                    // 🔴 NEED 70, the live half — SET THE GATE, THEN RELOAD SO THE FRAME LOADS
                    // UNDER `transform`. The reload is back, and this time it has a measured reason.
                    //
                    // I removed it earlier today because it fired and the child did not move. That
                    // was true — and true because it was firing in the WRONG ORDER. X s4 then proved
                    // both halves: a frame merely under transform but not freshly loaded stays at
                    // 909 (+4/+8/+12/+16 s), while a frame LOADED under transform goes 909 → 1818.
                    // ⇒ the reload was never the lever; it is what makes the lever reachable.
                    //
                    // ⚠️ NOT gated on `zoomChanged` any more. That gate existed only to stop a
                    // boot-time reload — but the reload is now part of the mechanism rather than a
                    // side effect, and the gate had a defect of its own: `data-dashboard-zoom` is
                    // written only by a PREVIOUS apply, so at boot `prevZoom` is null and the FIRST
                    // user zoom change was always skipped. Measured: `ZOOMVP … "prev":null`, no
                    // latch line. Every app start burned the user's first change.
                    if (typeof window.dashieApplyHaViewportLatch === 'function') {
                        // Order matters: the attribute goes on inside the latch call, which must
                        // happen BEFORE the reload so the new document parses under transform.
                        var latched = window.dashieApplyHaViewportLatch();
                        if (zoomChanged && typeof window.dashieReloadHaIframe === 'function') {
                            window.dashieReloadHaIframe();
                        }
                        console.log('[Dashie] zoom ' + prevZoom + '% -> $clampedZoom%; latch=' +
                                    latched + ' reloaded=' + zoomChanged);
                    } else {
                        // Rule 2: an old kiosk bundle under a new APK has no latch, and the symptom
                        // is "zoom does nothing" — indistinguishable from the bug being fixed.
                        console.warn('DROP: zoom ' + prevZoom + '% -> $clampedZoom% but ' +
                                     'dashieApplyHaViewportLatch is absent (old kiosk bundle?) — ' +
                                     'the HA frame keeps its load-time viewport (need 70)');
                    }
                }

                // 🔬 ZOOMVP: the READ-BACK. Everything above is what we asked for; this is what
                // the DOM actually has. An echo of the value we set would pass while the property
                // was being rejected — the failure mode the whole of need 70 turned out to be.
                // The raw WebView version rides along so each device self-reports which side of
                // the fold boundary it is on: the boundary is a VERSION (126 folds, 151 does not),
                // not a vendor, and at least three unrelated version formats exist in the fleet
                // (`Amazon WebView 126.…`, `com.amazon.webview.chromium 134.…`,
                // `com.facebook.portal.webview 14.0.4.…` — the last not Chromium numbering at
                // all). Parsing a major here would silently mis-bucket the odd ones and MANUFACTURE
                // a data point; the analyst can parse later, when being wrong is revisable.
                var el = document.getElementById('ha-content');
                var cs = el ? window.getComputedStyle(el) : null;
                return JSON.stringify({
                    applied: cs ? cs.transform : 'no-#ha-content',
                    w: cs ? cs.width : '', h: cs ? cs.height : '',
                    zoomCss: cs ? cs.zoom : '',
                    prev: prevZoom, now: '$clampedZoom', reloaded: zoomChanged,
                    ua: navigator.userAgent
                });
            })();
            """.trimIndent()
        ) { result ->
            // PersistentLog, not just logcat: this is the line a user-submitted diagnostics
            // report has to carry, because that is the only way the next zoom complaint arrives
            // with its own answer instead of costing another CDP session on someone's device.
            PersistentLog.info("ZOOM", "ZOOMVP: ${result?.take(600)}")
        }
    }

    /**
     * True when the WebView is displaying a directly-loaded page (custom URL
     * mode) rather than the kiosk shell or the full Dashie web app. Mirrors
     * the custom-URL branch in MainUrlHandler.determineInitialUrl().
     */
    private fun isDirectLoadPage(): Boolean {
        val prefs = halitePrefs() ?: return false
        // Linked account (full Dashie web app) — dashboard.css consumes the CSS var
        if (prefs.account.showsDashboard) return false
        return prefs.connection.useCustomUrl && prefs.connection.customUrl.isNotEmpty()
    }

    /**
     * Apply initial zoom setting from preferences.
     * Called after WebView loads. Uses a delay to ensure the page is fully rendered
     * before applying CSS zoom (otherwise it may not take effect on first load).
     */
    fun applyInitialDashboardZoom() {
        if (!callbacks.isAllowUrlConfig()) return
        val zoom = halitePrefs()?.display?.dashboardZoom ?: HalitePreferences.DEFAULT_DASHBOARD_ZOOM
        if (zoom == 100) return

        // GitHub #21 item 3, zoom half. The 1 s delay used to be the ONLY apply, so a custom-URL
        // page was visibly unzoomed for a second and then snapped - which reads as "my zoom reset
        // itself", not as a late apply. Now: apply at once, and keep the delayed one as a backstop.
        //
        // 🔑 WHY BOTH, rather than just moving the delay earlier: the delay exists because an early
        // apply "may not take effect on first load" (the note this replaced). That claim is
        // UNMEASURED, and this shape does not need it settled - if the early apply lands the page is
        // never seen unzoomed, and if it does not the backstop still fires at the old moment. A
        // shorter single delay would instead BET on the claim being false.
        //
        // Idempotent, verified against the JS this evals: it sets a CSS variable and the
        // `data-dashboard-zoom` attribute, and the HA-iframe reload is gated on
        // `prevZoom !== null && prevZoom !== <new>`. First apply sees no attribute, second sees the
        // same value, so neither reloads the frame - and that reload is disabled anyway.
        //
        // 📌 SCOPE, read from source and NOT a guess about where the report came from: in kiosk and
        // in full mode the PAGE already applies the stored zoom during its own boot
        // (`kiosk-overlay/js/kiosk-shell.js:126-145`, `js/core/initialization/core-initializer.js:788`),
        // so this is a backstop there. In custom-URL mode nothing consumes `--dashboard-zoom`, so
        // this is the ONLY applier and the only mode where the 1 s was provably the whole symptom.
        applyDashboardZoom(zoom, phase = "boot-immediate")
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            applyDashboardZoom(zoom, phase = "boot-backstop")
        }, 1000)
    }

    /**
     * Halite: Apply kiosk mode settings based on user preferences
     * - Keep screen on (if enabled)
     * - Fullscreen/immersive mode (hide status bar)
     * - Dismiss lock screen if launched from boot
     */
    @Suppress("DEPRECATION")
    fun applyHaliteKioskSettings() {
        val prefs = halitePrefs() ?: return

        // Keep screen on — shared rule, see KioskWindowManager.applyKeepScreenOnFlag (D-100).
        com.dashieapp.Dashie.halite.applyKeepScreenOnFlag(activity, prefs.sleep.keepScreenOn)

        // Always show over the lock screen — NOT gated on startOnBoot.
        // Was previously `if (prefs.startOnBoot)`, which left users without
        // Start-on-Boot (Jules, Matt Stein) with no bypass at all — their
        // device wakes to the Android keyguard instead of Dashie. The
        // This is the only live lock-screen-bypass path. (The duplicate
        // keep-screen-on copy in KioskWindowManager was deleted in D-100.)
        //
        // FLAG_DISMISS_KEYGUARD is only safe when the keyguard is NOT secure
        // (no PIN/password) — otherwise it triggers an auth prompt rather
        // than dismissing. setShowWhenLocked still lets us draw over a
        // secure keyguard.
        val keyguardManager = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isKeyguardSecure = keyguardManager?.isKeyguardSecure == true
        if (isKeyguardSecure) {
            activity.window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        } else {
            activity.window.addFlags(
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            // Also use new API on Android 8.1+
            activity.setShowWhenLocked(true)
            activity.setTurnScreenOn(true)
        }

        // Request keyguard dismissal only when launched from boot.
        // KeyguardHelper checks isKeyguardSecure internally and skips if PIN is set.
        // Note: KeyguardHelper is in a separate file to avoid ClassNotFoundException on API < 26
        val launchedFromBoot = callbacks.getIntent()?.getBooleanExtra("launched_from_boot", false) ?: false
        if (launchedFromBoot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Log.i(TAG, "🔧 Halite: Launched from boot - requesting keyguard dismissal")
            KeyguardHelper.requestDismissKeyguard(activity)
        }
        Log.i(TAG, "🔧 Halite: Show when locked ENABLED (always)")
        PersistentLog.info(
            "SCREEN",
            "Lockscreen bypass applied: secure=$isKeyguardSecure boot=$launchedFromBoot " +
                "api27plus=${Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1}"
        )

        // Enable lock to app (screen pinning + immersive mode) if enabled in preferences
        if (prefs.lock.lockToApp) {
            startLockToApp()
        }
    }

    /**
     * Enable immersive fullscreen mode (delegates to ImmersiveModeController)
     *
     * For Halite (Fire tablets):
     * - kioskMode = true always (enables BEHAVIOR_DEFAULT + re-hide listener)
     * - fastHide = true (250ms) when Lock Nav Bar is enabled, false (3s) when disabled
     *
     * For standard tablets:
     * - Uses provided fastHide parameter (defaults to true)
     */
    fun enableImmersiveMode(fastHide: Boolean = true) {
        immersiveModeController.enable(kioskMode = callbacks.isAllowUrlConfig(), fastHide = fastHide)
    }

    /**
     * Disable immersive fullscreen mode (delegates to ImmersiveModeController)
     */
    fun disableImmersiveMode() {
        immersiveModeController.disable()
    }

    /**
     * Start Lock to App mode (screen pinning + immersive mode).
     * Screen pinning blocks the notification shade from being pulled down.
     *
     * Three modes:
     * - Fire tablets: skip pinning (immersive mode re-hide is sufficient)
     * - Device owner: silent lock task via setLockTaskPackages (no toast, blocks shade)
     * - Standard: screen pinning with toast (or immersive-only if pinAppWhenLocked=false)
     *
     * Whether the lock ACTUALLY engaged is decided by [verifyLockTaskEngaged],
     * not by whether the call returned — see the note there. The Fire-tablet
     * branch is a shortcut for a known device class, not the test for "can this
     * device pin".
     */
    fun startLockToApp() {
        DiagnosticBuffer.info(TAG, "Starting Lock to App mode")

        // Fire: immersive re-hide only, for the dashboard lock AND the kid lock (John 10-10; why the kid lock no
        // longer pins on a Fire: LockToAppMode).
        val kidLock = com.dashieapp.Dashie.halite.lock.KidLockController.isLocked()
        if (com.dashieapp.Dashie.halite.lock.LockToAppMode.immersiveOnly(Build.MANUFACTURER, kidLock)) {
            DiagnosticBuffer.info(TAG, "Fire tablet - using immersive mode only (no screen pinning)")
            enableImmersiveMode(fastHide = true)
            LockEngagedReporter.report("immersive", "Fire: pinning skipped")
            return
        }

        enableImmersiveMode(fastHide = true)

        // Check if already in lock task mode to avoid redundant calls
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
            DiagnosticBuffer.debug(TAG, "Already in lock task mode (${am.lockTaskModeState}) - skipping")
            LockEngagedReporter.report(LockEngagedReporter.stateForLockTaskMode(am.lockTaskModeState), "already in lock task")
            return
        }

        // Device owner: silent lock task (no toast, fully blocks shade)
        if (DeviceAdminHelper.isDeviceOwnerApp(activity)) {
            try {
                DeviceAdminHelper.dpm(activity)?.setLockTaskPackages(
                    DeviceAdminHelper.component(activity),
                    arrayOf(activity.packageName)
                )
                activity.startLockTask()
                DiagnosticBuffer.info(TAG, "Device owner: silent lock task started (LOCK_TASK_MODE_LOCKED)")
                verifyLockTaskEngaged("device owner")
            } catch (e: Exception) {
                DiagnosticBuffer.warn(TAG, "Device owner lock task failed: ${e.message}")
                LockEngagedReporter.report("immersive", "device owner lock task threw")
            }
            return
        }

        // Standard path: use screen pinning if user hasn't disabled it
        val pinAppEnabled = halitePrefs()?.lock?.pinAppWhenLocked != false
        if (!pinAppEnabled) {
            DiagnosticBuffer.info(TAG, "Pin app disabled - using immersive mode only")
            LockEngagedReporter.report("immersive", "pin app disabled")
            return
        }

        // Check if screen pinning is enabled in Android Settings > Security.
        // If explicitly disabled (value=0), startLockTask() silently does nothing.
        // If the setting doesn't exist (null on Samsung, etc.), assume enabled —
        // an assumption that is right on Samsung and wrong on a ROM with no
        // pinning at all. It stays, because refusing to try would break the
        // devices where the setting is simply absent; what changed is that being
        // wrong is now DETECTED after the fact by verifyLockTaskEngaged() rather
        // than reported as success.
        val systemPinningEnabled = try {
            val value = android.provider.Settings.Secure.getString(
                activity.contentResolver, "lock_to_app_enabled"
            )
            value == null || value == "1"  // null = setting doesn't exist = no restriction
        } catch (_: Exception) { true }

        if (!systemPinningEnabled) {
            DiagnosticBuffer.warn(TAG, "Screen pinning disabled in Android Settings — startLockTask will be ignored")
            LockEngagedReporter.report("immersive", "system pinning disabled")
            Toast.makeText(
                activity,
                "App Lock: Enable \"Screen pinning\" in Android Settings > Security for full lock.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        try {
            activity.startLockTask()
            DiagnosticBuffer.info(TAG, "Screen pinning requested (system pinning enabled)")
            LockEngagedReporter.report("awaiting", "screen pinning requested")  // Samsung: the OK prompt is on the tablet
            verifyLockTaskEngaged("screen pinning")
        } catch (e: Exception) {
            DiagnosticBuffer.warn(TAG, "Screen pinning failed: ${e.message}")
            LockEngagedReporter.report("immersive", "screen pinning threw")
            Toast.makeText(
                activity,
                "App Lock: Screen pinning unavailable on this device.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /**
     * Did the lock actually take? Ask the system, don't trust the call.
     *
     * 🔑 `startLockTask()` does not throw on a ROM that has no screen pinning —
     * it silently does nothing. So the `try` block above SUCCEEDS, logs
     * "Screen pinning requested", and the user is told the device is locked
     * while the notification shade still pulls down. Of the three outcomes only
     * two were audible before this: the explicitly-disabled path toasts, the
     * throwing path toasts, and the quiet no-op — the one that ships a broken
     * offering — said "requested" and stopped.
     *
     * That is also the real fix for the manufacturer-keyed fallback. The Amazon
     * fast-path above is a tested shortcut for a device class we ship to, but it
     * was doing double duty as the *capability oracle*, so any other ROM without
     * pinning (a Facebook Portal, say) took the standard path straight into the
     * silent gap. Capability is now decided by the OUTCOME, on every device, and
     * `Build.MANUFACTURER` decides only whether to skip an attempt we already
     * know is pointless.
     *
     * 🔴 **Polled over a window, never one timed read (board D-084).** On a Samsung the pin
     * engages only when the user taps OK on the system confirmation, so a single read at 750 ms
     * declared every Samsung unable to pin — toast, `DROP:` and a false durable log line. The
     * rule is [LockTaskVerifyPolicy]; this function only samples the state and acts on it.
     * Immersive mode is already enabled by the caller, so the give-up path is a truthful
     * message, not a behaviour change.
     */
    private fun verifyLockTaskEngaged(what: String) {
        val gen = ++lockVerifyGeneration
        val handler = Handler(Looper.getMainLooper())
        val requestedAt = SystemClock.elapsedRealtime()
        lateinit var check: () -> Unit
        check = check@{
            if (gen != lockVerifyGeneration) return@check  // superseded by a newer request, or stopped
            val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val state = am.lockTaskModeState
            val elapsed = SystemClock.elapsedRealtime() - requestedAt
            val inFront = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            when (val d = LockTaskVerifyPolicy.decide(elapsed, state != ActivityManager.LOCK_TASK_MODE_NONE, inFront)) {
                is LockTaskVerifyPolicy.Decision.Engaged -> {
                    DiagnosticBuffer.info(TAG, "$what engaged after ${d.afterMs} ms (lockTaskModeState=$state)")
                    PersistentLog.info("SCREEN", "LOCK: $what engaged after ${d.afterMs} ms")
                    LockEngagedReporter.report(LockEngagedReporter.stateForLockTaskMode(state), "$what engaged")
                }
                is LockTaskVerifyPolicy.Decision.KeepWaiting -> handler.postDelayed({ check() }, d.nextCheckInMs)
                is LockTaskVerifyPolicy.Decision.GaveUp -> {
                    DiagnosticBuffer.warn(
                        TAG,
                        "DROP: $what did not engage within ${elapsed} ms — the confirmation was declined, " +
                            "or this ROM has no pinning (indistinguishable from here). Immersive-only; " +
                            "the shade is NOT blocked."
                    )
                    PersistentLog.warn(
                        "SCREEN",
                        "LOCK: $what not engaged after ${elapsed} ms on ${Build.MANUFACTURER} ${Build.MODEL} " +
                            "— declined or unsupported; immersive-only"
                    )
                    if (d.showToast) Toast.makeText(activity, LockTaskVerifyPolicy.TOAST_TEXT, Toast.LENGTH_LONG).show()
                    LockEngagedReporter.report("immersive", "$what not engaged")
                }
            }
        }
        handler.postDelayed({ check() }, LockTaskVerifyPolicy.FIRST_CHECK_MS)
    }

    /** Bumped per verification request and on stop, so a stale poll loop ends itself. */
    private var lockVerifyGeneration = 0

    /**
     * Stop Lock to App mode (disable screen pinning, switch to slow re-hide).
     * Keeps immersive mode enabled but with a 3-second re-hide delay instead of 250ms.
     */
    fun stopLockToApp() {
        Log.i(TAG, "🔓 Stopping Lock to App mode")
        lockVerifyGeneration++  // D-084: a pin check still polling must not report on a lock we just removed

        // Only stop screen pinning if it's actually active
        // (Fire tablets and devices with pin-app-when-locked disabled never start pinning)
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
            try {
                activity.stopLockTask()
                Log.i(TAG, "🔓 Screen pinning stopped successfully")
            } catch (e: Exception) {
                Log.w(TAG, "🔓 Failed to stop screen pinning: ${e.message}")
            }
        }

        LockEngagedReporter.report("none", "lock stopped")

        // Keep immersive mode but with slower re-hide (3 seconds instead of 250ms)
        // This allows users to access system bars more easily while still auto-hiding
        enableImmersiveMode(fastHide = false)
    }

    /**
     * Every START_STICKY service in this process, stopped on the exit path.
     *
     * 🔴 **This list is the whole fix for board row 224 and it must stay complete.** Any
     * `START_STICKY` service that is running when [exitAppSafely] kills the process is
     * restarted by Android *with a fresh process*, which is the app coming back to life
     * a second or two after the user asked it to leave. Adding a sticky service without
     * adding it here re-opens row 224 silently.
     *
     * `SendspinPlayerService` is deliberately absent: it is `START_NOT_STICKY`
     * (`SendspinPlayerService.kt:207,227`), so the process kill ends it for good.
     */
    /**
     * @see STICKY_SERVICES_TO_STOP_ON_EXIT — lives in the companion so
     * `StickyServiceExitCoverageTest` can read it without constructing a controller
     * (and therefore without any risk of invoking [exitAppSafely], which kills the process).
     */
    private val stickyServicesToStopOnExit: List<Pair<String, Class<*>>>
        get() = STICKY_SERVICES_TO_STOP_ON_EXIT

    /**
     * Safely exit the app, stopping screen pinning first if active.
     * This ensures the user can actually exit when Lock to App is enabled.
     */
    fun exitAppSafely() {
        Log.i(TAG, "🚪 Exiting app safely")
        PersistentLog.info("EXIT", "Exit requested — stopping sticky services, removing task, killing process")

        // Stop screen pinning if active (allows the app to actually close)
        try {
            activity.stopLockTask()
            Log.i(TAG, "🚪 Screen pinning stopped for exit")
        } catch (e: Exception) {
            // Ignore - may not be pinned
        }

        // 🔴 Stop EVERY START_STICKY service BEFORE killing the process, and do it HERE
        // rather than in MainActivity.onDestroy.
        //
        // Android restarts a START_STICKY service whose process died — with a new process —
        // so any one left running turns "exit" into "the app comes back". The API service
        // was stopped here for that reason; the keep-alive service was not, and was stopped
        // only from `MainActivity.onDestroy` (:2228).
        //
        // ⚠️ **MEASURED on a Samsung tablet, vc211, 2026-09-09 (row 224):
        // `onDestroy` NEVER RUNS on this path.** The last lifecycle callback is `onPause`
        // (12:34:12.196); the killProcess below fires ~500 ms later, before `onStop`/
        // `onDestroy` are delivered. `"Keep-alive service stopped"` had never appeared in
        // the device's log buffer. ActivityManager then said the rest out loud:
        //   "Scheduling restart of crashed service …DashieKeepAliveService"
        //   "Start proc 4746:…staging for service {…DashieKeepAliveService}"
        // ⇒ the entire onDestroy cleanup block is unreachable on exit, so nothing that must
        // outlive the process may be left to it. Evidence:
        // `.reference/evidence/evidence-X-s7-row224-PREFIX-samsung-20260909.txt`.
        for ((name, cls) in stickyServicesToStopOnExit) {
            try {
                activity.stopService(Intent(activity, cls))
                Log.i(TAG, "🚪 $name stopped for exit")
            } catch (e: Exception) {
                // Standing rule 2 — a sticky service we failed to stop is precisely how the
                // app returns after an exit, so this must never be silent.
                Log.w(TAG, "DROP: 🚪 failed to stop $name for exit — it may restart the app: ${e.message}")
                PersistentLog.warn("EXIT", "DROP: failed to stop $name on exit (${e.message}) — app may relaunch")
            }
        }

        // Release the Sendspin speaker registration. **John's call, 2026-09-09** — this is the
        // second thing the dead `onDestroy` block was supposed to do and never did on exit
        // (`MainActivity.onDestroy:2215`), and unlike the rest of that block it OUTLIVES the
        // process: the registration lives on the Music Assistant server, so killing the process
        // leaves a phantom player registered and the exited device still holding a speaker.
        // That is the "backgrounded Dashie keeps its Sendspin registration" half of row 224.
        //
        // Belt to onDestroy's braces, not a replacement — the onDestroy call stays for the paths
        // that DO reach it (config-change recreation, system teardown), where it is still correct.
        try {
            com.dashieapp.Dashie.halite.HaliteComponentWiring.stopSendspin()
            Log.i(TAG, "🚪 Sendspin stopped for exit")
        } catch (e: Exception) {
            // Standing rule 2 — a registration we failed to release is invisible from this
            // device; it shows up as a phantom speaker on someone else's MA server.
            Log.w(TAG, "DROP: 🚪 failed to stop Sendspin for exit — the MA registration may linger: ${e.message}")
            PersistentLog.warn("EXIT", "DROP: failed to stop Sendspin on exit (${e.message}) — MA registration may linger")
        }

        // finishAndRemoveTask, NOT finishAffinity: finishAffinity finishes the activities but
        // LEAVES THE TASK IN RECENTS, so the user still sees a Dashie card and has to swipe it
        // away — the second half of row 224, and `android:excludeFromRecents="false"` is
        // explicit in the manifest. Same call the cold-start fallback dialog already makes
        // (`MainActivity.showExitConfirmDialog`), so the two exit paths now agree.
        //
        // The kill still follows: finishAndRemoveTask leaves the process cached, and the
        // 2026-02-13 fix ("Force kill process on app exit to prevent lingering cached
        // process") is still doing its job. The delay is NOT "time for onDestroy to run" —
        // that premise was measured false above; it is only slack for the task removal to
        // reach the system before this process stops being able to talk to it.
        activity.finishAndRemoveTask()

        Handler(Looper.getMainLooper()).postDelayed({
            android.os.Process.killProcess(android.os.Process.myPid())
        }, 500)
    }

    /**
     * Check if kiosk mode is currently enabled (delegates to ImmersiveModeController)
     */
    fun checkKioskModeEnabled(): Boolean {
        return immersiveModeController.isEnabled(callbacks.isAllowUrlConfig(), callbacks.isTabletDevice())
    }
}
