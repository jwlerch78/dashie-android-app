package com.dashieapp.Dashie.halite.wiring

import android.util.Log
import android.webkit.WebView
import com.dashieapp.Dashie.halite.HaliteComponentRegistry
import com.dashieapp.Dashie.halite.registry.*
import com.dashieapp.Dashie.halite.lock.DeviceLockPolicy
import com.dashieapp.Dashie.halite.lock.LockEngagedReporter
import com.dashieapp.Dashie.halite.lock.OverlayPermissionReporter

/**
 * Wires NativeDialogHost callbacks for exit, voice, screensaver, and motion wake.
 * Extracted from HaliteComponentWiring.
 */
object DialogHostWiring {
    private const val TAG = "DialogHostWiring"

    fun wireDialogHostCallbacks(registry: HaliteComponentRegistry, webViewProvider: () -> WebView) {
        val dialogHost = registry.dialogHost ?: return

        // Dashboard Lock / kid lock (KS 2026-10-09): one predicate, one caller of the kiosk-lock engine.
        DeviceLockPolicy.bind(
            prefs = registry.prefs,
            isKidTablet = { registry.kidTabletDeviceGate.isKidTablet },
            engine = { locked -> registry.dialogHost?.updateKioskLockState(locked) },
            kidLockActive = { com.dashieapp.Dashie.halite.lock.KidLockController.isLocked() },
        )
        // Kid lock (B2, KS): its inputs, and the alarm through the app's exact-or-inexact helper once the screen
        // controller exists. bind() recomputes ("boot"), so a lock window already running is applied at launch.
        com.dashieapp.Dashie.webview.delegates.JsBridgeKidLockDelegate.onChanged =
            { what -> com.dashieapp.Dashie.halite.lock.KidLockController.recompute("settings:$what") }
        registry.kidTabletDeviceGate.addListener { com.dashieapp.Dashie.halite.lock.KidLockController.recompute("kid-tablet-bit") }
        // The page's chip and "Tablet time is over" screen hear every recompute (detail = getKidLockState()'s JSON).
        com.dashieapp.Dashie.halite.lock.KidLockController.onStateChanged = { json ->
            val wv = webViewProvider()
            wv.post { wv.evaluateJavascript("window.dispatchEvent(new CustomEvent('kid-lock-changed', { detail: $json }));", null) }
        }
        val ctx = webViewProvider().context.applicationContext
        val kidBootPrefs = com.dashieapp.Dashie.halite.kidboot.KidBootPreferences(ctx)
        com.dashieapp.Dashie.halite.lock.KidLockController.bind(
            prefs = registry.prefs,
            isKidTablet = {
                val gate = registry.kidTabletDeviceGate
                com.dashieapp.Dashie.halite.lock.KidLockController.kidTabletNow(gate.answered, gate.isKidTablet, kidBootPrefs.isKidTabletDevice)
            },
            lockOffered = {
                com.dashieapp.Dashie.halite.preferences.AlphaSurfaces.kidLock(
                    com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences(ctx).accessLevel)
            },
            alarm = com.dashieapp.Dashie.halite.lock.KidLockScheduler(ctx) { t, pi, name ->
                registry.screenController?.refreshScheduler?.let { it.scheduleAlarmWithFallback(t, pi, name); true } ?: false
            },
            takeBack = { via -> com.dashieapp.Dashie.halite.lock.KidTakeBack.ifNeeded(ctx, registry.prefs.kidLock.takeBack, via) },
            syncNotifier = { registry.settingsSyncNotifier },
        )
        // What the lock actually did -> the webapp -> report_device_state (device_metadata.reported).
        // dashieReportDeviceState is installed by js/data/services/device-state-reporter.js, in the webapp AND the kiosk
        // shell bundle. A report reaches the server only from a REGISTERED device; before that (and in a kiosk with no
        // registration) the page holds it and logs `REPORT: held`, and the phone shows "no report yet", never "Locked"
        // (absent != negative, contract 195). Page not loaded yet: the MISSING branch below.
        // The overlay permission report (A4) rides the same entry point; the page accepts either key.
        fun toPage(marker: String, getter: String): (String) -> Unit = { json ->
            val wv = webViewProvider()
            wv.post {
                wv.evaluateJavascript(
                    "if(window.dashieReportDeviceState){dashieReportDeviceState($json);'OK'}else{'MISSING'}"
                ) { result ->
                    if (result?.contains("MISSING") == true) {
                        Log.w(TAG, "DROP: $marker dashieReportDeviceState not on this page yet; the page re-sends $getter() after registering")
                    }
                }
            }
        }
        LockEngagedReporter.sink = toPage("LOCKREPORT", "getLockEngaged")
        OverlayPermissionReporter.sink = toPage("OVERLAYREPORT", "getOverlayPermission")

        dialogHost.onExitApp = { registry.onExitApp?.invoke() }
        dialogHost.onLogout = { registry.onLogout?.invoke() }
        dialogHost.onRestartApp = { registry.onRestartApp?.invoke() }

        dialogHost.onVoiceEnabledChanged = { enabled ->
            registry.voiceController?.let { voice ->
                if (enabled) {
                    voice.checkPermissionAndInit()
                } else {
                    voice.disable()
                }
            }
        }

        dialogHost.onScreensaverSettingsChanged = { timeout, mode ->
            registry.screenController?.updateScreensaverSettings(timeout, mode)
        }

        dialogHost.onMotionWakeModeChanged = { mode ->
            Log.i(TAG, "Motion wake mode changed to: $mode")
            registry.screenController?.refreshMotionWake()
            val threshold = if (mode == "face") 1.5 else (registry.prefs.screensaver.cameraWakeThresholdDouble ?: 5.0)
            Log.i(TAG, "Updating RTSP motion threshold to: $threshold%")
            registry.dashieServiceManager?.setRtspMotionThreshold(threshold)
            if (mode == "face" && registry.isRtspServerRunning()) {
                registry.screenController?.enableRtspMotionMode()
                registry.wireRtspFaceFrameCallback()
            } else {
                registry.clearRtspFaceFrameCallback()
            }
        }

        dialogHost.onLockToAppChanged = { enabled ->
            Log.i(TAG, "🔒 Lock to app = $enabled (from NativeDialogHost)")
            if (enabled) {
                registry.onStartLockToApp?.invoke()
            } else {
                registry.onStopLockToApp?.invoke()
            }
        }

        dialogHost.onAutoBrightnessChanged = { enabled, min, max, curve ->
            registry.lightSensorController?.setEnabled(enabled)
            registry.lightSensorController?.setMinMax(min, max)
            registry.lightSensorController?.setCurve(curve)
        }

        // Wire SettingsCallbacks for motion wake preview dialog (camera preview, motion graph, face detection)
        dialogHost.setSettingsCallbacks(object : com.dashieapp.Dashie.halite.sidebar.SettingsCallbacks {
            override fun getCameraPreviewFrame(): ByteArray? = registry.getCameraPreviewFrame()
            override fun getCurrentMotionScore(): Double = registry.getCurrentMotionScore()
            override fun enableMotionGraphMode() { registry.enableMotionGraphMode() }
            override fun disableMotionGraphMode() { registry.disableMotionGraphMode() }
            override fun setFaceTestCallback(callback: ((Int) -> Unit)?) { registry.setFaceTestCallback(callback) }
            override fun updateFaceDistance(percent: Float) { registry.updateFaceDistance(percent) }
            override fun isRtspServerRunning(): Boolean = registry.isRtspServerRunning()
            override fun getRtspClientCount(): Int = registry.getRtspClientCount()
            override fun isRtspV2Running(): Boolean = registry.isRtspV2Running()
            override fun startRtspForDebugging(): Boolean = registry.startRtspForDebugging()
            override fun stopRtspForDebugging() { registry.stopRtspForDebugging() }
            override fun hasCameraPermission(): Boolean = registry.hasCameraPermission?.invoke() ?: false
            override fun requestCameraPermission(onResult: (granted: Boolean) -> Unit) {
                registry.requestCameraPermission?.invoke(onResult) ?: onResult(false)
            }
            override fun hasMicrophonePermission(): Boolean = registry.hasMicrophonePermission?.invoke() ?: false
        })
    }
}
