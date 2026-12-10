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
 * Preferences: display preferences, sleep/wake, boot, locations/chores/calendar, performance.
 *
 * One link of the `DashieNative` surface chain — see [DashieJSBridgeBase] for why the bridge is a chain
 * and the rule that keeps it reachable. Methods only; state lives in the base.
 */
abstract class BridgePreferencesSurface(
    context: Context,
    webView: WebView,
    voiceAssistant: () -> VoiceAssistantCoordinator?,
    deviceControls: DeviceControlsCoordinator,
    halitePrefs: () -> HalitePreferences?,
    callbacks: DashieJSBridge.Callbacks,
    rtspPlayerManager: () -> RtspPlayerManager?
) : BridgeSettingsSurface(context, webView, voiceAssistant, deviceControls, halitePrefs, callbacks, rtspPlayerManager) {

    // ============================================
    // Sleep/Wake Timer Settings (delegated to settingsDelegate)
    // ============================================

    @JavascriptInterface
    fun getPhotoSettings(): String = settingsDelegate.getPhotoSettings()

    @JavascriptInterface
    fun getSleepSettings(): String = settingsDelegate.getSleepSettings()

    @JavascriptInterface
    fun getSleepDescription(): String = settingsDelegate.getSleepDescription()

    @JavascriptInterface
    fun setSleepEnabled(enabled: Boolean) = settingsDelegate.setSleepEnabled(enabled)

    @JavascriptInterface
    fun setSleepMethod(method: String) = settingsDelegate.setSleepMethod(method)

    @JavascriptInterface
    fun setSleepTime(time: String) = settingsDelegate.setSleepTime(time)

    @JavascriptInterface
    fun setWakeTime(time: String) = settingsDelegate.setWakeTime(time)

    @JavascriptInterface
    fun setResleepTimeout(minutes: Int) = settingsDelegate.setResleepTimeout(minutes)

    @JavascriptInterface
    fun setInactivityTimeout(seconds: Int) = settingsDelegate.setInactivityTimeout(seconds)

    @JavascriptInterface
    fun setMotionWakeForSleep(enabled: Boolean) = settingsDelegate.setMotionWakeForSleep(enabled)

    @JavascriptInterface
    fun getMotionWakeForSleep(): Boolean = settingsDelegate.getMotionWakeForSleep()

    @JavascriptInterface
    fun setSleepShowClock(enabled: Boolean) = settingsDelegate.setSleepShowClock(enabled)

    @JavascriptInterface
    fun getSleepShowClock(): Boolean = settingsDelegate.getSleepShowClock()

    @JavascriptInterface
    fun setReduceBrightnessOnSleep(enabled: Boolean) = settingsDelegate.setReduceBrightnessOnSleep(enabled)

    // ============================================
    // Display Preferences (delegated to settingsDelegate)
    // ============================================

    @JavascriptInterface
    fun getUse24HourClock(): Boolean = settingsDelegate.getUse24HourClock()

    @JavascriptInterface
    fun setUse24HourClock(enabled: Boolean) = settingsDelegate.setUse24HourClock(enabled)

    // Alias for webapp compatibility (webapp calls set24HourClock, kiosk uses setUse24HourClock)
    @JavascriptInterface
    fun set24HourClock(enabled: Boolean) = settingsDelegate.setUse24HourClock(enabled)

    @JavascriptInterface
    fun getDateFormat(): String = settingsDelegate.getDateFormat()

    @JavascriptInterface
    fun setDateFormat(format: String) = settingsDelegate.setDateFormat(format)

    @JavascriptInterface
    fun getTemperatureUnit(): String = settingsDelegate.getTemperatureUnit()

    @JavascriptInterface
    fun setTemperatureUnit(unit: String) = settingsDelegate.setTemperatureUnit(unit)

    @JavascriptInterface
    fun setZipCode(zipCode: String) = settingsDelegate.setZipCode(zipCode)

    /** The household's home address — the drive-time origin for the sports cards (John, 2026-09-19). */
    @JavascriptInterface
    fun setHomeAddress(address: String) = settingsDelegate.setHomeAddress(address)

    @JavascriptInterface fun setSportsTargetCalendar(calendarId: String) = sportsDelegate.setSportsTargetCalendar(calendarId) // SETTINGS_KEY_MAP.sports.targetCalendarId; one arg — see the delegate

    @JavascriptInterface fun fetchEspnSlate(requestId: String, url: String) = sportsDelegate.fetchEspnSlate(requestId, url) // device-direct ESPN: why, and the gate, on the delegate

    @JavascriptInterface fun onSportsCalendarsLoaded(json: String) = sportsDelegate.deliverSportsCalendars(json) // writable-calendar list for the native picker (row 107)

    /** A failure from the JS side of the Sports bridge, so the picker can stop lying about it. */
    @JavascriptInterface
    fun onSportsError(message: String) = sportsDelegate.deliverSportsError(message)

    /** The team catalogue, answering the native picker's own request. Shape is contract row 107. */
    @JavascriptInterface
    fun onSportsTeamsLoaded(json: String) = sportsDelegate.deliverSportsTeams(json)
    @JavascriptInterface fun onSportsDetectedTeamsLoaded(json: String) = sportsDelegate.deliverSportsDetected(json) // discovered team calendars (row 107); shape + why on deliverSportsDetected
    @JavascriptInterface fun onSportsYouthResult(json: String) = sportsDelegate.deliverYouthResult(json) // youth-team screens, one answer (row 107)
    @JavascriptInterface fun onEventThemePromptDue(json: String) = sportsDelegate.deliverEventThemePrompt(json) // pro write path's only SUCCESS channel (row 159)
    // The unfavorite half of the same write: "hide this team's games too?" (D-620, John 2026-11-15). A new
    // @JavascriptInterface is compat-safe in the direction that matters — old JS never calls it.
    @JavascriptInterface fun onUnfavoritePromptDue(json: String) = sportsDelegate.deliverUnfavoritePrompt(json)

    /**
     * `SETTINGS_KEY_MAP.sports.teams` — the household's followed teams, pushed down by
     * `pushDeviceSettingsToNative`. One parameter, like every per-key native setter.
     */
    @JavascriptInterface
    fun setSportsTeams(json: String) = sportsDelegate.setSportsTeams(json)

    /**
     * `SETTINGS_KEY_MAP.eventTheme.enabled` — whether a team playing today recolours the
     * dashboard. DEFAULT OFF (John, 2026-09-10). Pushed down by `pushDeviceSettingsToNative`
     * so the shared Event Theme fragment renders the right state on BOTH the Sports page and the
     * Theme page.
     *
     * Adding a new `@JavascriptInterface` method is compat-safe in the direction that matters:
     * old JS never calls it. The other direction is covered by the per-key feature detect in
     * `pushDeviceSettingsToNative`, which warns rather than throwing on an APK that predates it.
     */
    @JavascriptInterface
    fun setEventThemeEnabled(enabled: Boolean) = sportsDelegate.setEventThemeEnabled(enabled)

    /**
     * `SETTINGS_KEY_MAP.sports.widgetEnabled` — whether the sports WIDGET is on for this household,
     * a SECOND axis from the sports functionality (John, 2026-11-21). Pushed down by
     * `pushDeviceSettingsToNative` so the native Sports page's toggle renders the real state.
     *
     * ⚠️ ONLY EVER CALLED WITH AN EXPLICIT CHOICE, so a Boolean parameter is right even though the
     * stored value is tri-state. "Never chosen" is the absence of a push, not a third argument:
     * `skipNativePushValue` keeps an `undefined` out of the push, so an un-chosen household never
     * reaches this method and the mirror stays empty. A real `false` does arrive.
     */
    @JavascriptInterface
    fun setSportsWidgetEnabled(enabled: Boolean) = sportsDelegate.setSportsWidgetEnabled(enabled)

    /**
     * 🔴 RETIRED 2026-11-17 AND DELIBERATELY STILL EXPOSED — the delegate logs a `DROP:` and stores
     * nothing. See `JsBridgeSportsDelegate.setUnfavoriteCalendarAction` for the full reasoning and the
     * removal trigger.
     *
     * It used to be `SETTINGS_KEY_MAP.sports.unfavoriteCalendar`'s native setter — what an unfavorite did
     * to that team's Google calendar (`""` = never asked, `"hide"`, `"keep"`), pushed down by
     * `pushDeviceSettingsToNative` so the Sports page's row could render the current answer. John moved
     * the model to always-ask and had the setting deleted, so there is no key, no pref and no row.
     *
     * ⚠️ **Removing the method is the compat break, not keeping it.** CLAUDE.md lists removing or
     * renaming an existing `@JavascriptInterface` among the changes that need a deprecation plan, and a
     * page cached from before this deploy still calls it by name. The rule's usual direction — "adding
     * one is safe, old JS never calls it" — is the reverse of the one that applies here.
     *
     * ⚖️ The surviving ruling is unchanged and still governs the PROMPT, which is now asked every time:
     * **hide, never unsubscribe, unless you explicitly say remove from Google** (John, 2026-11-15).
     */
    @JavascriptInterface
    fun setUnfavoriteCalendarAction(value: String) = sportsDelegate.setUnfavoriteCalendarAction(value)

    /**
     * Coordinates the web resolver geocoded for [locationKey] (a US zip, a
     * "City, Country", or a "City STATE" string). Native weather prefers these
     * over re-geocoding the string itself. See JsBridgeDisplayDelegate.
     */
    @JavascriptInterface
    fun setWeatherCoordinates(latitude: Double, longitude: Double, locationKey: String) =
        settingsDelegate.setWeatherCoordinates(latitude, longitude, locationKey)

    // Account-level preference readbacks (general.language / weather.useHa /
    // time.useHa) — the JS account_prefs handler writes them to user_settings.
    @JavascriptInterface
    fun getLanguage(): String = settingsDelegate.getLanguage()

    /** Cloud → native for general.language (SETTINGS_KEY_MAP `native:` setter). */
    @JavascriptInterface
    fun setLanguage(tag: String) = settingsDelegate.setLanguage(tag)

    @JavascriptInterface
    fun getUseHaForWeather(): Boolean = settingsDelegate.getUseHaForWeather()

    @JavascriptInterface
    fun getUseHaForTime(): Boolean = settingsDelegate.getUseHaForTime()

    /** Cloud→Kotlin half of the account-level weather/time source toggles
     *  (user_settings.weather.useHa / time.useHa) — missing until 2026-07-06,
     *  which made the "account-wide" toggles behave device-local. Pushed by
     *  the webapp's account-keys converge, feature-detected (old APKs no-op). */
    @JavascriptInterface
    fun setUseHaForWeather(enabled: Boolean) = settingsDelegate.setUseHaForWeather(enabled)

    @JavascriptInterface
    fun setUseHaForTime(enabled: Boolean) = settingsDelegate.setUseHaForTime(enabled)

    /** Sync-by-default suppression (Phase 2). The webapp calls these around its
     *  cloud→Kotlin native-setter loop so the resulting SharedPreferences changes
     *  aren't dispatched back out as native-settings-changed (echo). Ref-counted;
     *  safe to no-op if the notifier isn't wired yet (old-JS/new-APK or vice versa). */
    @JavascriptInterface
    fun beginSettingsApply() { settingsSyncNotifierProvider?.invoke()?.beginApply() }

    @JavascriptInterface
    fun endSettingsApply() { settingsSyncNotifierProvider?.invoke()?.endApply() }

    /** D-017 (C): the webapp finished uploading a category. Additive — an older webapp that never
     *  calls it just lets the kiosk switch fall through on its timeout. */
    @JavascriptInterface
    fun onSettingsUploaded(category: String) = settingsDelegate.onSettingsUploaded(category)

    /** Canonical IANA timezone the webapp resolved from the configured location
     *  (family.timezone). The realtime voice relay prefers it over the device
     *  default so a misconfigured device tz doesn't skew spoken times. */
    @JavascriptInterface
    fun setResolvedTimezone(timezone: String) = settingsDelegate.setResolvedTimezone(timezone)

    @JavascriptInterface
    fun getWeatherOverlayEnabled(): Boolean = settingsDelegate.getWeatherOverlayEnabled()

    @JavascriptInterface
    fun getScreenOffBehavior(): String = settingsDelegate.getScreenOffBehavior()

    @JavascriptInterface
    fun setScreenOffBehavior(behavior: String) = settingsDelegate.setScreenOffBehavior(behavior)

    @JavascriptInterface
    fun sleepNow() = settingsDelegate.sleepNow()

    @JavascriptInterface
    fun wakeNow() = settingsDelegate.wakeNow()

    @JavascriptInterface
    fun setReturnHomeTimeout(seconds: Int) = settingsDelegate.setReturnHomeTimeout(seconds)

    @JavascriptInterface
    fun setMemoryRecoveryEnabled(enabled: Boolean) = settingsDelegate.setMemoryRecoveryEnabled(enabled)

    // ============================================
    // Performance & Diagnostics Settings
    // ============================================

    // ============================================
    // Performance Settings (delegated to JsBridgePerformanceDelegate)
    // ============================================

    @JavascriptInterface
    fun getPerformanceSettings(): String = performanceDelegate.getPerformanceSettings()

    @JavascriptInterface
    fun setStealthRefreshEnabled(enabled: Boolean) = performanceDelegate.setStealthRefreshEnabled(enabled)

    @JavascriptInterface
    fun setStealthRefreshIntervalMinutes(minutes: Int) = performanceDelegate.setStealthRefreshIntervalMinutes(minutes)

    @JavascriptInterface
    fun setDailyRefreshHour(hour: Int) = performanceDelegate.setDailyRefreshHour(hour)

    @JavascriptInterface
    fun setDailyRefreshHours(hoursJson: String) = performanceDelegate.setDailyRefreshHours(hoursJson)

    @JavascriptInterface
    fun setEmergencyRecoveryEnabled(enabled: Boolean) = performanceDelegate.setEmergencyRecoveryEnabled(enabled)

    @JavascriptInterface
    fun setEmergencyThresholdMode(mode: String) = performanceDelegate.setEmergencyThresholdMode(mode)

    @JavascriptInterface
    fun setEmergencyThresholdMb(mb: Int) = performanceDelegate.setEmergencyThresholdMb(mb)

    @JavascriptInterface
    fun setIdleRamPercent(percent: Int) = performanceDelegate.setIdleRamPercent(percent)

    @JavascriptInterface
    fun setIdleHeapPercent(percent: Int) = performanceDelegate.setIdleHeapPercent(percent)

    @JavascriptInterface
    fun setCriticalRamPercent(percent: Int) = performanceDelegate.setCriticalRamPercent(percent)

    @JavascriptInterface
    fun setCriticalHeapPercent(percent: Int) = performanceDelegate.setCriticalHeapPercent(percent)

    @JavascriptInterface
    fun setEnhancedLoggingEnabled(enabled: Boolean) = performanceDelegate.setEnhancedLoggingEnabled(enabled)

    @JavascriptInterface
    fun getSystemMetrics(): String = performanceDelegate.getSystemMetrics()

    @JavascriptInterface
    fun setDiagnosticsModeEnabled(enabled: Boolean) = performanceDelegate.setDiagnosticsModeEnabled(enabled)

    /** Injected HA kiosk script reports its hide-UI apply outcome here so it lands in the
     *  captured diagnostic (DiagnosticBuffer "KIOSK_UI"). See MainHaKioskCssInjector. */
    @JavascriptInterface
    fun reportKioskUi(detail: String?) = performanceDelegate.reportKioskUi(detail)

    @JavascriptInterface
    fun setPerformanceOverlayEnabled(enabled: Boolean) = performanceDelegate.setPerformanceOverlayEnabled(enabled)

    @JavascriptInterface
    fun setPerformanceOverlayPosition(position: String) = performanceDelegate.setPerformanceOverlayPosition(position)

    @JavascriptInterface
    fun setDashboardTelemetryEnabled(enabled: Boolean) = performanceDelegate.setDashboardTelemetryEnabled(enabled)

    @JavascriptInterface
    fun setAutoReloadMinutes(minutes: Int) = performanceDelegate.setAutoReloadMinutes(minutes)

    @JavascriptInterface
    fun sendTelemetryNow(): String = performanceDelegate.sendTelemetryNow()

    @JavascriptInterface
    fun openSystemDetails() = haliteDelegate.openSystemDetails()

    /** Remote command from Console (broadcast over user_devices realtime
     *  channel). Webapp listener calls this on receipt; no UI dialog. */
    @JavascriptInterface
    fun sendDiagnosticsHeadless() = haliteDelegate.sendDiagnosticsHeadless()

    /** Same remote-trigger pattern for pending crash report uploads. */
    @JavascriptInterface
    fun sendPendingCrashReportHeadless() = haliteDelegate.sendPendingCrashReportHeadless()

    // ============================================
    // Boot Settings (delegated to settingsDelegate)
    // ============================================

    @JavascriptInterface
    fun getBootSettings(): String = settingsDelegate.getBootSettings()

    @JavascriptInterface
    fun setStartOnBoot(enabled: Boolean) = settingsDelegate.setStartOnBoot(enabled)

    @JavascriptInterface
    fun setAutoReloadOnCrash(enabled: Boolean) = settingsDelegate.setAutoReloadOnCrash(enabled)

    @JavascriptInterface
    fun setPinAppWhenLocked(enabled: Boolean) = settingsDelegate.setPinAppWhenLocked(enabled)

    @JavascriptInterface
    fun isDeviceOwnerApp(): Boolean = settingsDelegate.isDeviceOwnerApp()

    @JavascriptInterface
    fun relinquishDeviceOwner(): Boolean = settingsDelegate.relinquishDeviceOwner()

    @JavascriptInterface
    fun showRelinquishDeviceOwnerConfirmation() = settingsDelegate.showRelinquishDeviceOwnerConfirmation()

    // ============================================
    // Locations / Chores / Calendar Settings (delegated to settingsDelegate)
    // ============================================

    @JavascriptInterface
    fun getLocationsSettings(): String = settingsDelegate.getLocationsSettings()

    @JavascriptInterface
    fun setLocationsSettings(json: String) = settingsDelegate.setLocationsSettings(json)

    @JavascriptInterface
    fun getChoresRewardsSettings(): String = settingsDelegate.getChoresRewardsSettings()

    @JavascriptInterface
    fun setChoresRewardsSettings(json: String) = settingsDelegate.setChoresRewardsSettings(json)

    @JavascriptInterface
    fun getCalendarSettings(): String = settingsDelegate.getCalendarSettings()

    // Per-key scalar readback for SETTINGS_KEY_MAP.calendar.hoursToShow's `nativeGet`. Safe to add:
    // old JS never calls it, and new JS feature-detects it (webapp/native compat, CLAUDE.md).
    @JavascriptInterface
    fun getCalendarHoursToShow(): String = settingsDelegate.getCalendarHoursToShow()

    @JavascriptInterface
    fun setCalendarSettings(json: String) = settingsDelegate.setCalendarSettings(json)
}
