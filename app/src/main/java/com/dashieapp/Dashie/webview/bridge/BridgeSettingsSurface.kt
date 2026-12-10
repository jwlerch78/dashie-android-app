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
 * Settings: general prefs, display settings, and the SETTINGS_KEY_MAP native-push setters.
 *
 * One link of the `DashieNative` surface chain — see [DashieJSBridgeBase] for why the bridge is a chain
 * and the rule that keeps it reachable. Methods only; state lives in the base.
 */
abstract class BridgeSettingsSurface(
    context: Context,
    webView: WebView,
    voiceAssistant: () -> VoiceAssistantCoordinator?,
    deviceControls: DeviceControlsCoordinator,
    halitePrefs: () -> HalitePreferences?,
    callbacks: DashieJSBridge.Callbacks,
    rtspPlayerManager: () -> RtspPlayerManager?
) : BridgeDeviceSurface(context, webView, voiceAssistant, deviceControls, halitePrefs, callbacks, rtspPlayerManager) {

    // ============================================
    // General Preferences (delegated to settingsDelegate)
    // ============================================

    @JavascriptInterface
    fun getZipCode(): String = settingsDelegate.getZipCode()

    @JavascriptInterface
    fun onDashieAuthComplete(email: String) = settingsDelegate.onDashieAuthComplete(email)

    @JavascriptInterface
    fun returnToKioskAfterSignIn(email: String) = settingsDelegate.returnToKioskAfterSignIn(email)

    @JavascriptInterface
    fun isDashieAccountLinked(): Boolean = settingsDelegate.isDashieAccountLinked()

    @JavascriptInterface
    fun getDashieAccountEmail(): String = settingsDelegate.getDashieAccountEmail()

    /** Diagnostic: JSON snapshot of Kotlin's view of device settings. Consumed
     *  by js/utils/settings-snapshot.js to diff against localStorage /
     *  settingsStore / Supabase. */
    @JavascriptInterface
    fun getAllDeviceSettings(): String = settingsDelegate.getAllDeviceSettings()

    /** Diagnostic: JS pushes the completed dump JSON back through here so
     *  Kotlin can logcat it. evaluateJavascript can't await a Promise, so
     *  the ACTION_DUMP_SETTINGS broadcast hands off via this bridge. */
    @JavascriptInterface
    fun onSettingsDump(json: String) = settingsDelegate.onSettingsDump(json)

    // ============================================
    // Display Settings (delegated to settingsDelegate)
    // ============================================

    @JavascriptInterface
    fun getDashboardZoom(): Int = settingsDelegate.getDashboardZoom()

    // BOTH widget-zoom methods were delegate-only until 2026-07-05 — the map's
    // native:/nativeGet: references silently feature-detect-skipped, so
    // widgetZoom had no cloud→Kotlin push, no equality-skip, and no display
    // readback. Caught live by the Phase 4.1 device test + tightened check I1
    // (which now requires @JavascriptInterface on THIS class).
    @JavascriptInterface
    fun getWidgetZoom(): Int = settingsDelegate.getWidgetZoom()

    @JavascriptInterface
    fun setWidgetZoom(zoom: Int) = settingsDelegate.setWidgetZoom(zoom)

    // Kotlin-canonical readback for the broadcast-synced display settings —
    // getCurrentDeviceSettings prefers these over settingsStore so the upload
    // can't clobber the cloud value with an un-hydrated default.
    @JavascriptInterface
    fun getWidgetFontSize(): Int = settingsDelegate.getWidgetFontSize()

    @JavascriptInterface
    fun getDisplaySize(): Int = settingsDelegate.getDisplaySize()

    // Console-honesty setters (audit F2/H9): user_devices edits from the web
    // Console now reach the device instead of being write-only traps.
    @JavascriptInterface
    fun setWidgetFontSize(size: Int) = settingsDelegate.setWidgetFontSize(size)

    @JavascriptInterface
    fun setDisplaySize(size: Int) = settingsDelegate.setDisplaySize(size)

    // Dashboard Lock (KS 2026-10-09). SETTINGS_KEY_MAP `dashboardLocked`: native setDashboardLocked /
    // nativeGet getDashboardLocked. The setter is an INPUT to DeviceLockPolicy, never the engine.
    @JavascriptInterface
    fun setDashboardLocked(locked: Boolean) =
        com.dashieapp.Dashie.halite.lock.DeviceLockPolicy.setDashboardLockedFromCloud(locked)

    @JavascriptInterface
    fun getDashboardLocked(): Boolean = halitePrefs()?.lock?.dashboardLocked == true

    // Kid tablet lock (B2, KS). SETTINGS_KEY_MAP display.kidLock*; days and unlockedUntil arrive nativeJson.
    private val kidLockDelegate by lazy { com.dashieapp.Dashie.webview.delegates.JsBridgeKidLockDelegate(halitePrefs) }
    @JavascriptInterface fun setKidLockMode(mode: String) = kidLockDelegate.setMode(mode)
    @JavascriptInterface fun setKidLockAt(hhmm: String) = kidLockDelegate.setLockAt(hhmm)
    @JavascriptInterface fun setKidUnlockAt(hhmm: String) = kidLockDelegate.setUnlockAt(hhmm)
    @JavascriptInterface fun setKidLockDays(json: String) = kidLockDelegate.setDays(json)
    @JavascriptInterface fun setKidLockTakeBack(on: Boolean) = kidLockDelegate.setTakeBack(on)
    @JavascriptInterface fun setKidUnlockedUntil(json: String) = kidLockDelegate.setUnlockedUntil(json)
    // Readbacks (nativeGet) so a boot push skips an unchanged value. nativeJson keys return the JSON text the setter
    // took ("" for none), which is what pushDeviceSettingsToNative compares.
    @JavascriptInterface fun getKidLockMode(): String = halitePrefs()?.kidLock?.mode ?: "never"
    @JavascriptInterface fun getKidLockAt(): String = halitePrefs()?.kidLock?.lockAt.orEmpty()
    @JavascriptInterface fun getKidUnlockAt(): String = halitePrefs()?.kidLock?.unlockAt.orEmpty()
    @JavascriptInterface fun getKidLockDays(): String = halitePrefs()?.kidLock?.daysJson.orEmpty()
    @JavascriptInterface fun getKidLockTakeBack(): Boolean = halitePrefs()?.kidLock?.takeBack ?: true
    /** The kid lock now, for the page (Exit gate, chip): {locked, reason, next, unlockedUntil}. */
    @JavascriptInterface fun getKidLockState(): String = com.dashieapp.Dashie.halite.lock.KidLockController.stateJson()
    /** After the PIN: drop the lock long enough to leave (until the next resume or 60 s). */
    @JavascriptInterface fun kidLockExitOnce() = com.dashieapp.Dashie.halite.lock.KidLockController.exitOnce()

    // Light/Dark Mode (A, 11-18). SETTINGS_KEY_MAP display.darkSchedule*; getDarkScheduleEnabled is also the JS
    // controller's owner election (present = this native scheduler owns the flips). JsBridgeDarkScheduleDelegate.
    private val darkScheduleDelegate by lazy { com.dashieapp.Dashie.webview.delegates.JsBridgeDarkScheduleDelegate(context) }
    @JavascriptInterface fun setDarkScheduleEnabled(on: Boolean) = darkScheduleDelegate.setEnabled(on)
    @JavascriptInterface fun setDarkScheduleDarkAt(hhmm: String) = darkScheduleDelegate.setDarkAt(hhmm)
    @JavascriptInterface fun setDarkScheduleLightAt(hhmm: String) = darkScheduleDelegate.setLightAt(hhmm)
    @JavascriptInterface fun getDarkScheduleEnabled(): Boolean = darkScheduleDelegate.getEnabled()
    @JavascriptInterface fun getDarkScheduleDarkAt(): String = darkScheduleDelegate.getDarkAt()
    @JavascriptInterface fun getDarkScheduleLightAt(): String = darkScheduleDelegate.getLightAt()
    @JavascriptInterface fun getKidUnlockedUntil(): String =
        halitePrefs()?.kidLock?.unlockedUntil?.takeIf { it.isNotEmpty() }?.let { org.json.JSONObject.quote(it) }.orEmpty()

    /** The latest lock report as JSON (`{lockEngaged:{state,forLocked}}`), "" if none — the page sends
     *  it to report_device_state after registering, which covers a report made before the page loaded. */
    @JavascriptInterface
    fun getLockEngaged(): String = com.dashieapp.Dashie.halite.lock.LockEngagedReporter.latest()

    /** The latest overlay permission report as JSON (`{overlayPermission:{granted}}`), "" if not checked yet (A4).
     *  The page sends it after registering, beside getLockEngaged. */
    @JavascriptInterface
    fun getOverlayPermission(): String = com.dashieapp.Dashie.halite.lock.OverlayPermissionReporter.latest()

    @JavascriptInterface
    fun getWeatherEntityId(): String = settingsDelegate.getWeatherEntityId()

    @JavascriptInterface
    fun getAutoBrightness(): Boolean = deviceDelegate.getAutoBrightness()

    @JavascriptInterface
    fun setDashboardZoom(zoom: Int) = settingsDelegate.setDashboardZoom(zoom)

    @JavascriptInterface
    fun getScreensaverDescription(): String = settingsDelegate.getScreensaverDescription()

    @JavascriptInterface
    fun getScreensaverSettings(): String = settingsDelegate.getScreensaverSettings()

    @JavascriptInterface
    fun setScreensaverTimeout(seconds: Int) = settingsDelegate.setScreensaverTimeout(seconds)

    @JavascriptInterface
    fun setScreensaverMode(mode: String) = settingsDelegate.setScreensaverMode(mode)

    @JavascriptInterface
    fun setDimBrightness(percent: Int) = settingsDelegate.setDimBrightness(percent)

    @JavascriptInterface
    fun setScreensaverShowClock(enabled: Boolean) = settingsDelegate.setScreensaverShowClock(enabled)

    @JavascriptInterface
    fun setScreensaverShowDate(enabled: Boolean) = settingsDelegate.setScreensaverShowDate(enabled)

    @JavascriptInterface
    fun setReduceBrightnessOnBlack(enabled: Boolean) = settingsDelegate.setReduceBrightnessOnBlack(enabled)

    @JavascriptInterface
    fun setClockPosition(position: String) = settingsDelegate.setClockPosition(position)

    @JavascriptInterface
    fun setClockSize(size: String) = settingsDelegate.setClockSize(size)

    @JavascriptInterface
    fun setClockFontSize(pt: Int) = settingsDelegate.setClockFontSize(pt)

    @JavascriptInterface
    fun setSlideshowInterval(seconds: Int) = settingsDelegate.setSlideshowInterval(seconds)

    @JavascriptInterface
    fun setScreensaverShowMetadata(enabled: Boolean) = settingsDelegate.setScreensaverShowMetadata(enabled)

    @JavascriptInterface
    fun setPhotoSourceType(type: String) = settingsDelegate.setPhotoSourceType(type)

    @JavascriptInterface
    fun setHaMediaFolder(folder: String) = settingsDelegate.setHaMediaFolder(folder)

    @JavascriptInterface
    fun setUnsplashQuery(query: String) = settingsDelegate.setUnsplashQuery(query)

    @JavascriptInterface
    fun setUnsplashArtistHyperlinks(enabled: Boolean) = settingsDelegate.setUnsplashArtistHyperlinks(enabled)

    @JavascriptInterface
    fun setWeatherOverlayEnabled(enabled: String) = settingsDelegate.setWeatherOverlayEnabled(enabled)

    /** Boolean-accepting variant for SETTINGS_KEY_MAP native-push path. */
    @JavascriptInterface
    fun setWeatherOverlayEnabledBool(enabled: Boolean) = settingsDelegate.setWeatherOverlayEnabledBool(enabled)

    @JavascriptInterface
    fun setWeatherEntityId(entityId: String) = settingsDelegate.setWeatherEntityId(entityId)

    // ============================================
    // Setters added for SETTINGS_KEY_MAP native-push
    // Called from window.DashieNative.<name>(value) — either directly via
    // saveDeviceSetting's native: path, or from applyDeviceSettings'
    // pushDeviceSettingsToNative() on startup / cross-device sync.
    // ============================================

    @JavascriptInterface
    fun setAnimationsEnabled(enabled: Boolean) = settingsDelegate.setAnimationsEnabled(enabled)

    @JavascriptInterface
    fun setAnimationLevel(level: String) = settingsDelegate.setAnimationLevel(level)

    @JavascriptInterface
    fun setShowUiTips(enabled: Boolean) = settingsDelegate.setShowUiTips(enabled)

    // Header text — the getters ARE the native→cloud leg (see JsBridgeDisplayDelegate).
    @JavascriptInterface
    fun getHeaderTextMode(): String = settingsDelegate.getHeaderTextMode()

    @JavascriptInterface
    fun getHeaderTextCustom(): String = settingsDelegate.getHeaderTextCustom()

    @JavascriptInterface
    fun setHeaderTextMode(mode: String) = settingsDelegate.setHeaderTextMode(mode)

    @JavascriptInterface
    fun setHeaderTextCustom(text: String) = settingsDelegate.setHeaderTextCustom(text)

    @JavascriptInterface
    fun setThemeFamily(family: String) = settingsDelegate.setThemeFamily(family)

    @JavascriptInterface
    fun setScreensaverHaPagePath(path: String) = settingsDelegate.setScreensaverHaPagePath(path)

    @JavascriptInterface
    fun setSlideshowTransition(transition: String) = settingsDelegate.setSlideshowTransition(transition)

    @JavascriptInterface
    fun setSlideshowShuffle(enabled: Boolean) = settingsDelegate.setSlideshowShuffle(enabled)

    @JavascriptInterface
    fun setPhotoFit(mode: String) = settingsDelegate.setPhotoFit(mode)

    @JavascriptInterface
    fun setScreensaverApp(packageName: String, label: String) = settingsDelegate.setScreensaverApp(packageName, label)

    @JavascriptInterface
    fun getInstalledApps(): String = settingsDelegate.getInstalledApps()

    @JavascriptInterface
    fun getMotionWakeDescription(): String = settingsDelegate.getMotionWakeDescription()

    @JavascriptInterface
    fun getMotionWakeMode(): String = settingsDelegate.getMotionWakeMode()

    @JavascriptInterface
    fun getSidebarIconSize(): String = settingsDelegate.getSidebarIconSize()

    @JavascriptInterface
    fun showHaMediaFolderPicker() = settingsDelegate.showHaMediaFolderPicker()

    @JavascriptInterface
    fun openMotionWakeSettings() = settingsDelegate.openMotionWakeSettings()

    @JavascriptInterface
    fun getLayoutDescription(): String = settingsDelegate.getLayoutDescription()

    @JavascriptInterface
    fun getLayoutMode(): String = settingsDelegate.getLayoutMode()

    @JavascriptInterface
    fun setLayoutEditMode(enabled: Boolean) = settingsDelegate.setLayoutEditMode(enabled)

    @JavascriptInterface
    fun setKotlinWidgetBounds(type: String, x: Int, y: Int, w: Int, h: Int, gridColumns: Int, gridRows: Int) =
        layoutDelegate.setKotlinWidgetBounds(type, x, y, w, h, gridColumns, gridRows)

    // Reauth pill overlay — JS pushes bounds (per calendar/agenda slot)
    // and global state (count + sole email) so Kotlin can render the
    // amber "Sign in required" pill in the bottom-left of the widget.
    @JavascriptInterface
    fun setReauthPillBounds(slotId: String, widgetType: String, x: Int, y: Int, w: Int, h: Int) =
        reauthDelegate.setReauthPillBounds(slotId, widgetType, x, y, w, h)

    @JavascriptInterface
    fun removeReauthPill(slotId: String) = reauthDelegate.removeReauthPill(slotId)

    @JavascriptInterface
    fun setReauthPillState(count: Int, soleEmail: String) =
        reauthDelegate.setReauthPillState(count, soleEmail)

    @JavascriptInterface
    fun removeKotlinWidget(type: String) = layoutDelegate.removeKotlinWidget(type)

    @JavascriptInterface
    fun hideKotlinWidget(type: String) = layoutDelegate.hideKotlinWidget(type)

    @JavascriptInterface
    fun showKotlinWidget(type: String) = layoutDelegate.showKotlinWidget(type)

    @JavascriptInterface
    fun onDashboardReady() = layoutDelegate.onDashboardReady()

    @JavascriptInterface
    fun setUiMode(mode: String) = authStateDelegate.setUiMode(mode)

    @JavascriptInterface
    fun setShellRole(role: String) = authStateDelegate.setShellRole(role)

    @JavascriptInterface fun setDeviceIsKidTablet(isKidTablet: Boolean) = authStateDelegate.setDeviceIsKidTablet(isKidTablet)
    @JavascriptInterface fun supportsKidDashboard(): Boolean = authStateDelegate.supportsKidDashboard() // the 6.1 flip capability (contract row 156)
    @JavascriptInterface fun kidLayerActive(): Boolean = authStateDelegate.kidLayerActive() // kid fast layer up? (fast-boot plan §8)
    @JavascriptInterface fun setKidSidebarPerson(json: String) = authStateDelegate.setKidSidebarPerson(json) // kid avatar (contract row 190)
    @JavascriptInterface fun setKidSidebarWeather(json: String) = authStateDelegate.setKidSidebarWeather(json) // R5 kid sidebar clock's weather

    @JavascriptInterface
    fun dismissContextualOverlays(provider: String, email: String) =
        authStateDelegate.dismissContextualOverlays(provider, email)

    @JavascriptInterface
    fun notifyAuthFlowStarted() = authStateDelegate.notifyAuthFlowStarted()

    @JavascriptInterface
    fun notifyAuthFlowEnded() = authStateDelegate.notifyAuthFlowEnded()

    @JavascriptInterface
    fun setNativeWidgetsDimmed(dimmed: Boolean) = authStateDelegate.setNativeWidgetsDimmed(dimmed)

    @JavascriptInterface
    fun notifySupabaseJwtSaved() = authStateDelegate.notifySupabaseJwtSaved()

    @JavascriptInterface
    fun focusSidebar() = callbacks.focusSidebar()

    @JavascriptInterface
    fun focusBottomBar() = callbacks.focusBottomBar()

    @JavascriptInterface
    fun setFocusRingBounds(x: Int, y: Int, w: Int, h: Int, state: String) =
        callbacks.setFocusRingBounds(x, y, w, h, state)

    @JavascriptInterface
    fun hideFocusRing() = callbacks.hideFocusRing()

    @JavascriptInterface
    fun enterNativeWidget(widgetId: String) = callbacks.enterNativeWidget(widgetId)

    @JavascriptInterface
    fun releaseNativeWidget() = callbacks.releaseNativeWidget()

    @JavascriptInterface
    fun areUiTipsEnabled(): Boolean = callbacks.areUiTipsEnabled()

    @JavascriptInterface
    fun resetNativeWidgetGate() = layoutDelegate.resetNativeWidgetGate()

    @JavascriptInterface
    fun setRotatorBarBounds(slotId: String, x: Int, y: Int, w: Int, h: Int) =
        layoutDelegate.setRotatorBarBounds(slotId, x, y, w, h)

    @JavascriptInterface
    fun removeRotatorBar(slotId: String) = layoutDelegate.removeRotatorBar(slotId)

    @JavascriptInterface
    fun signalRotatorTouch(slotId: String) = layoutDelegate.signalRotatorTouch(slotId)

    @JavascriptInterface
    fun setRotatorPaused(slotId: String, paused: Boolean) =
        layoutDelegate.setRotatorPaused(slotId, paused)

    @JavascriptInterface
    fun setRotatorViews(slotId: String, viewsJson: String, activeWidgetType: String?) =
        layoutDelegate.setRotatorViews(slotId, viewsJson, activeWidgetType)

    @JavascriptInterface
    fun setRotatorActiveView(slotId: String, activeWidgetType: String?) =
        layoutDelegate.setRotatorActiveView(slotId, activeWidgetType)

    @JavascriptInterface
    fun setRotatorFrozenView(slotId: String, frozenWidgetType: String?) =
        layoutDelegate.setRotatorFrozenView(slotId, frozenWidgetType)

    @JavascriptInterface
    fun swapKotlinWidgets(showType: String, hideType: String) =
        layoutDelegate.swapKotlinWidgets(showType, hideType)

    @JavascriptInterface
    fun showRotatorPauseIndicator(slotId: String, x: Int, y: Int, w: Int, h: Int) =
        layoutDelegate.showRotatorPauseIndicator(slotId, x, y, w, h)

    @JavascriptInterface
    fun hideRotatorPauseIndicator(slotId: String) =
        layoutDelegate.hideRotatorPauseIndicator(slotId)
}
