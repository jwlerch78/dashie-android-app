package com.dashieapp.Dashie.webview.bridge

import android.content.Context
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.devicecontrols.DeviceControlsCoordinator
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.rtsp.RtspPlayerManager
import com.dashieapp.Dashie.voice.VoiceAssistantCoordinator
import com.dashieapp.Dashie.webview.delegates.JsBridgeDeviceDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeHaDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeAuthStateDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeLayoutDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeReauthDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeMusicDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgePerformanceDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeSettingsDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeSettingsDataDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeTimerDelegate
import com.dashieapp.Dashie.webview.delegates.JsBridgeVoiceDelegate
import com.dashieapp.Dashie.webview.DashieJSBridge
import com.dashieapp.Dashie.webview.DashieJSBridge.*

/**
 * Device: app lifecycle, device type/version, cache, permissions, exact alarms, diagnostic toast, kiosk/immersive, dark mode, volume, brightness, timezone, Wi-Fi.
 *
 * One link of the `DashieNative` surface chain — see [DashieJSBridgeBase] for why the bridge is a chain
 * and the rule that keeps it reachable. Methods only; state lives in the base.
 */
abstract class BridgeDeviceSurface(
    context: Context,
    webView: WebView,
    voiceAssistant: () -> VoiceAssistantCoordinator?,
    deviceControls: DeviceControlsCoordinator,
    halitePrefs: () -> HalitePreferences?,
    callbacks: DashieJSBridge.Callbacks,
    rtspPlayerManager: () -> RtspPlayerManager?
) : BridgeVoiceSurface(context, webView, voiceAssistant, deviceControls, halitePrefs, callbacks, rtspPlayerManager) {

    // ============================================
    // App Lifecycle Methods (delegated to deviceDelegate)
    // ============================================

    @JavascriptInterface
    fun exitApp() = deviceDelegate.exitApp()

    @JavascriptInterface
    fun showExitConfirmation() = deviceDelegate.showExitConfirmation()
    @JavascriptInterface
    fun showSignInCloseConfirmation() = deviceDelegate.showSignInCloseConfirmation()

    @JavascriptInterface
    fun signIn() = settingsDelegate.onDashieSignIn("")

    /**
     * Open Dashie sign-in flow with an explicit mode hint.
     * mode = "create" → /login?mode=create (sets create-account UI hints)
     * mode = "signin" → /login?mode=signin (default sign-in expectation)
     * mode = "" → /login (no mode; legacy path)
     */
    @JavascriptInterface
    fun signIn(mode: String) = settingsDelegate.onDashieSignIn(mode)

    @JavascriptInterface
    fun signOut() = settingsDelegate.onDashieSignOut()

    /**
     * Login-page hook: user clicked "Connect to Home Assistant".
     * Sets a one-shot pref flag and triggers the existing sign-out flow.
     * Kiosk-overlay onboarding consumes the flag on its next init.
     */
    @JavascriptInterface
    fun requestHaSetup() = settingsDelegate.requestHaSetup()

    @JavascriptInterface
    fun getPendingHaSetup(): Boolean = settingsDelegate.getPendingHaSetup()

    @JavascriptInterface
    fun clearPendingHaSetup() = settingsDelegate.clearPendingHaSetup()

    /**
     * Set the per-device home_assistant.enabled flag from JS. Used post-
     * OAuth when the user signed up via create-account mode so the
     * fresh-install default of true doesn't leave HA UI visible for
     * non-HA users.
     */
    @JavascriptInterface
    fun setHaEnabled(enabled: Boolean) = settingsDelegate.setHaEnabled(enabled)

    /**
     * Set display.layoutMode ("widgets" | "single_panel") from JS.
     * Used by the welcome-wizard Display Mode picker on tablets.
     */
    @JavascriptInterface
    fun setLayoutMode(mode: String) = settingsDelegate.setLayoutMode(mode)

    /**
     * D.70 — set `display.permissionPromptDeclined` from JS. Called when
     * the user picks "Skip for Now" on the welcome wizard's device-
     * permissions step (or the kiosk onboarding equivalent). Without
     * this, the next onResume triggers
     * MainServiceManager.validateApiPermissionsOnResume →
     * checkAndRequestApiPermissions on HA-enabled tablets and re-
     * prompts, ignoring the user's "later" choice.
     */
    @JavascriptInterface
    fun setPermissionPromptDeclined(declined: Boolean) =
        settingsDelegate.setPermissionPromptDeclined(declined)

    /**
     * Wipe per-user Kotlin SharedPrefs after a server-side account delete.
     * Called from the JS delete-account flow.
     */
    @JavascriptInterface
    fun clearAccountDataLocal() = settingsDelegate.clearAccountDataLocal()

    /**
     * Signal from JS that the delete-account flow has finished. Triggers
     * Kotlin-side cleanup (dismiss overlays, hide sidebar, kiosk viewport)
     * and shows an AlertDialog confirmation. Only called by the Kotlin-
     * driven Settings → Danger Zone path (skipConfirmation=true).
     */
    @JavascriptInterface
    fun onAccountDeleted() = settingsDelegate.onAccountDeleted()

    /**
     * Account-delete progress + result dialogs rendered native-side so
     * they layer above the Control Center overlay (web modals can't).
     */
    @JavascriptInterface
    fun showAccountDeleteProgress() = settingsDelegate.showAccountDeleteProgress()

    @JavascriptInterface
    fun dismissAccountDeleteProgress() = settingsDelegate.dismissAccountDeleteProgress()

    @JavascriptInterface
    fun showAccountDeleteResult(success: Boolean, message: String) =
        settingsDelegate.showAccountDeleteResult(success, message)

    // ============================================
    // Device Type & Version Info (delegated to deviceDelegate)
    // ============================================

    @JavascriptInterface
    fun getDeviceType(): String = deviceDelegate.getDeviceType()

    /** Physical-to-CSS pixel ratio (Android display density). See
     *  JsBridgeDeviceDelegate.getDisplayDensity for rationale. */
    @JavascriptInterface
    fun getDisplayDensity(): Float = deviceDelegate.getDisplayDensity()

    /**
     * Orientation-lock setting: "auto" | "landscape" | "portrait". Only
     * honored in widgets layout mode. Default "auto" if prefs unavailable.
     */
    @JavascriptInterface
    fun getOrientationLock(): String =
        halitePrefs()?.display?.orientationLock
            ?: com.dashieapp.Dashie.halite.preferences.DisplayPreferences.ORIENTATION_LOCK_AUTO

    /**
     * Cloud → Kotlin push of `display.orientationLock`. Invoked by
     * pushDeviceSettingsToNative on every applyDeviceSettings. Triggers
     * an ACTION_ORIENTATION_LOCK_CHANGED broadcast so OrientationController
     * picks up the new value live (no app restart).
     */
    @JavascriptInterface
    fun setOrientationLock(value: String) {
        val prefs = halitePrefs() ?: return
        val normalized = when (value) {
            "auto",
            "landscape", "landscape_reverse",
            "portrait", "portrait_reverse" -> value
            else -> "auto"
        }
        if (prefs.display.orientationLock == normalized) return
        prefs.display.orientationLock = normalized
        context.sendBroadcast(
            android.content.Intent("com.dashieapp.Dashie.ACTION_ORIENTATION_LOCK_CHANGED")
                .apply { setPackage(context.packageName) }
        )
    }

    /**
     * Effective current screen orientation: "landscape" | "portrait".
     * Reflects what the WebView is currently rendered in, not what the
     * user set as the lock (those can differ during a rotation animation,
     * or when the lock pref is "auto" and the sensor flipped the device).
     */
    @JavascriptInterface
    fun getCurrentOrientation(): String {
        val cfg = context.resources.configuration
        return if (cfg.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT)
            "portrait" else "landscape"
    }

    @JavascriptInterface
    fun getAppVersion(): String = deviceDelegate.getAppVersion()

    @JavascriptInterface
    fun getAppVersionInfo(): String = deviceDelegate.getAppVersionInfo()

    /** Distribution channel — JS hides the App Reviewer Access link when "sideload". */
    @JavascriptInterface
    fun getBuildChannel(): String = deviceDelegate.getBuildChannel()

    /** Widevine DRM capability JSON — "will Netflix HD work here?" (L1 vs L3). */
    @JavascriptInterface
    fun getDrmInfo(): String = deviceDelegate.getDrmInfo()

    @JavascriptInterface
    fun isDebugBuild(): Boolean = BuildConfig.DEBUG

    @JavascriptInterface
    fun isForceKioskMode(): Boolean = halitePrefs()?.account?.forceKioskMode ?: false

    @JavascriptInterface
    fun setForceKioskMode(enabled: Boolean) {
        val prefs = halitePrefs()
        if (prefs == null) {
            Log.e(TAG, "❌ setForceKioskMode: halitePrefs is null!")
            return
        }
        com.dashieapp.Dashie.halite.preferences.KioskModeWriter.set(prefs.display, prefs.account, enabled, "JS setForceKioskMode") // D-017
        val verified = prefs.account.forceKioskMode
        Log.i(TAG, "🔄 setForceKioskMode($enabled) — verified read-back: $verified")
        webView.post { callbacks.onForceKioskModeChanged(enabled) }
    }

    // ============================================
    // Cache & Restart Methods (delegated to deviceDelegate)
    // ============================================

    @JavascriptInterface
    fun clearCache() = deviceDelegate.clearCache()

    @JavascriptInterface
    fun restartApp() = deviceDelegate.restartApp()

    @JavascriptInterface
    fun softRestartApp() = deviceDelegate.softRestartApp()

    // ============================================
    // Device Info & Permissions (delegated to deviceDelegate)
    // ============================================

    @JavascriptInterface
    fun getDeviceInfo(): String = deviceDelegate.getDeviceInfo()

    /** Which EDITION this build is ("dashie" / "chickadee") — `JS_KOTLIN_CONTRACTS #64`.
     *  The kiosk-overlay bundle is shared by every flavor, so it asks at runtime. */
    @JavascriptInterface
    fun getEdition(): String = deviceDelegate.getEdition()

    /** True only in the dedicated Dashie Kids app — `JS_KOTLIN_CONTRACTS #227`. Absent on older APKs ⇒ the JS reads false. */
    @JavascriptInterface
    fun isKidsApp(): Boolean = deviceDelegate.isKidsApp()

    /** This build's HA integration API prefix ("/api/dashie" / "/api/chickadee") —
     *  `JS_KOTLIN_CONTRACTS #63`, `ApiPaths.HA` verbatim. The overlay reads the ONE derivation
     *  rather than keeping a second edition→prefix table of its own. */
    @JavascriptInterface
    fun getHaApiPrefix(): String = deviceDelegate.getHaApiPrefix()

    /**
     * The Supabase project this APK targets, from the BUILD FLAVOR — not from the page's
     * hostname. A kiosk's page is served by the user's HA box, so hostname-sniffing
     * (auth-config.js) would send a staging/local kiosk to the PRODUCTION database.
     * See JsBridgeDeviceDelegate.getSupabaseConfig(). Kiosk Real Login, Phase 2.
     */
    @JavascriptInterface
    fun getSupabaseConfig(): String = deviceDelegate.getSupabaseConfig()

    @JavascriptInterface
    fun setDeviceName(name: String) = deviceDelegate.setDeviceName(name)

    @JavascriptInterface
    fun getDeviceFriendlyName(): String = deviceDelegate.getDeviceFriendlyName()

    @JavascriptInterface
    fun hasMicrophonePermission(): Boolean = deviceDelegate.hasMicrophonePermission()

    @JavascriptInterface
    fun requestMicrophonePermission() = deviceDelegate.requestMicrophonePermission()

    // ============================================
    // Exact Alarm Permission (Android 12+) - delegated to deviceDelegate
    // ============================================

    @JavascriptInterface
    fun canScheduleExactAlarms(): Boolean = deviceDelegate.canScheduleExactAlarms()

    @JavascriptInterface
    fun needsExactAlarmPermission(): Boolean = deviceDelegate.needsExactAlarmPermission()

    @JavascriptInterface
    fun setUseExactAlarms(enabled: Boolean): Boolean = deviceDelegate.setUseExactAlarms(enabled)

    // ============================================
    // Diagnostic Toast Control (delegated to deviceDelegate)
    // ============================================

    @JavascriptInterface
    fun enableDiagnosticToasts() = deviceDelegate.enableDiagnosticToasts()

    @JavascriptInterface
    fun disableDiagnosticToasts() = deviceDelegate.disableDiagnosticToasts()

    @JavascriptInterface
    fun isDiagnosticToastsEnabled(): Boolean = deviceDelegate.isDiagnosticToastsEnabled()

    // ============================================
    // Kiosk Mode / Immersive Mode (delegated to deviceDelegate)
    // ============================================

    @JavascriptInterface
    fun isKioskModeEnabled(): Boolean = deviceDelegate.isKioskModeActive()

    // ============================================
    // Dark Mode Control (delegated to deviceDelegate)
    // ============================================

    @JavascriptInterface
    fun setDarkMode(isDark: Boolean) = deviceDelegate.setDarkMode(isDark)

    // ============================================
    // Volume Control (delegated to DeviceControlsCoordinator)
    // ============================================

    @JavascriptInterface fun getVolume(): Int = deviceControls.getVolume()
    @JavascriptInterface fun setVolume(level: Int) = deviceControls.setVolume(level)
    @JavascriptInterface fun volumeUp(amount: Int): Int = deviceControls.volumeUp(amount)
    @JavascriptInterface fun volumeDown(amount: Int): Int = deviceControls.volumeDown(amount)
    @JavascriptInterface fun isMuted(): Boolean = deviceControls.isMuted()
    @JavascriptInterface fun mute() = deviceControls.mute()
    @JavascriptInterface fun unmute() = deviceControls.unmute()
    @JavascriptInterface fun toggleMute(): Boolean = deviceControls.toggleMute()
    @JavascriptInterface fun getVolumeInfo(): String = deviceControls.getVolumeInfo()

    /** The kid's Brightness & volume screen (My stuff tile; John 10-15; contracts row 217). */
    private val kidControlsDelegate by lazy { com.dashieapp.Dashie.webview.delegates.JsBridgeKidControlsDelegate(context, deviceControls) }
    @JavascriptInterface fun openKidControls() = kidControlsDelegate.openKidControls()

    // ============================================
    // Brightness Control (delegated to DeviceControlsCoordinator)
    // ============================================

    @JavascriptInterface fun getBrightness(): Int = deviceControls.getBrightness()
    @JavascriptInterface fun setBrightness(level: Int) = deviceControls.setBrightness(level)
    @JavascriptInterface fun brightnessUp(): Int = deviceControls.brightnessUp()
    @JavascriptInterface fun brightnessDown(): Int = deviceControls.brightnessDown()
    @JavascriptInterface fun canWriteSettings(): Boolean = deviceControls.canWriteSettings()
    @JavascriptInterface fun requestWriteSettingsPermission() = deviceControls.requestWriteSettingsPermission()

    // Auto-brightness (delegated to deviceDelegate)
    @JavascriptInterface
    fun getBrightnessInfo(): String = deviceDelegate.getBrightnessInfo()

    @JavascriptInterface
    fun setAutoBrightness(enabled: Boolean) = deviceDelegate.setAutoBrightness(enabled)

    @JavascriptInterface
    fun getAutoBrightnessSettings(): String = deviceDelegate.getAutoBrightnessSettings()

    @JavascriptInterface
    fun setAutoBrightnessSettings(min: Int, max: Int, curve: String) = deviceDelegate.setAutoBrightnessSettings(min, max, curve)

    @JavascriptInterface
    fun openAutoBrightnessSettings() = deviceDelegate.openAutoBrightnessSettings()

    // ============================================
    // Settings & Timezone (delegated to DeviceControlsCoordinator)
    // ============================================

    @JavascriptInterface fun getDeviceTimezone(): String = deviceControls.getDeviceTimezone()
    @JavascriptInterface fun openSystemSettings() = deviceControls.openSystemSettings()
    @JavascriptInterface fun openDateTimeSettings() = deviceControls.openDateTimeSettings()
    @JavascriptInterface fun openLocationSettings() = deviceControls.openLocationSettings()
    @JavascriptInterface fun isLocationEnabled(): Boolean = deviceControls.isLocationEnabled()
    @JavascriptInterface fun openAppSettings() = deviceControls.openAppSettings()
    @JavascriptInterface fun hasLocationPermission(): Boolean = deviceControls.hasLocationPermission()

    // ============================================
    // WiFi/Connectivity (delegated to DeviceControlsCoordinator)
    // ============================================

    @JavascriptInterface fun isConnectedToInternet(): Boolean = deviceControls.isConnectedToInternet()
    @JavascriptInterface fun getWifiStatus(): String = deviceControls.getWifiStatus()
    @JavascriptInterface fun openWifiSettings() = deviceControls.openWifiSettings()

    @JavascriptInterface
    fun openWifiSetup() = deviceDelegate.openWifiSetup()

    // ============================================
    // System Dark Mode Control (delegated to DeviceControlsCoordinator)
    // Uses Settings.Secure.ui_night_mode to control device-wide dark mode
    // Requires WRITE_SECURE_SETTINGS permission granted via ADB
    // ============================================

    /**
     * Check if system-wide dark mode is enabled
     */
    @JavascriptInterface
    fun isSystemDarkMode(): Boolean = deviceControls.isSystemDarkMode()

    /**
     * Set system-wide dark mode.
     * This changes the device's dark mode setting, which affects prefers-color-scheme
     * for all WebView content including iframes.
     * @param enabled true for dark mode, false for light mode
     * @return true if successful, false if permission denied
     */
    @JavascriptInterface
    fun setSystemDarkMode(enabled: Boolean): Boolean {
        Log.i(TAG, "🌓 setSystemDarkMode($enabled) called from JavaScript")
        // DarkModeManager writes Settings.Secure and calls AppCompatDelegate.setDefaultNightMode().
        // Since uiMode is in configChanges, this triggers onConfigurationChanged() on the activity,
        // which recreates the WebView with the correct prefers-color-scheme.
        return deviceControls.setSystemDarkMode(enabled)
    }

    /**
     * Toggle system-wide dark mode
     * @return the new state (true = dark, false = light)
     */
    @JavascriptInterface
    fun toggleSystemDarkMode(): Boolean = deviceControls.toggleSystemDarkMode()

    /**
     * Check if we have WRITE_SECURE_SETTINGS permission
     * If false, user needs to grant via ADB:
     * adb shell pm grant <package> android.permission.WRITE_SECURE_SETTINGS
     */
    @JavascriptInterface
    fun canWriteSecureSettings(): Boolean = deviceControls.canWriteSecureSettings()

    /**
     * Get system dark mode info as JSON string
     */
    @JavascriptInterface
    fun getSystemDarkModeInfo(): String = deviceControls.getSystemDarkModeInfo()
}
