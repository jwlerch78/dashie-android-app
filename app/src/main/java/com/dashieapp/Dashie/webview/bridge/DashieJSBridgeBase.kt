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
 * The STATE of the `DashieNative` bridge — constructor dependencies, the lazy delegates and every
 * provider/callback var — shared by the surface chain above it. No @JavascriptInterface methods here.
 *
 * Why a chain: the WebView exposes the public @JavascriptInterface methods of the REGISTERED object's
 * class, its own and its superclasses' (getMethods()). Only [DashieJSBridge] is registered, so a bridge
 * method may live in any class of this chain — and in no other class. Every file in webview/bridge/ must
 * be an ancestor of DashieJSBridge (gated: staging scripts/lib/bridge-surface-files.mjs).
 * Split 2026-10-03 (A; O-approved, A-PROPOSAL-bridge-split-20261002.md): DashieJSBridge.kt was at its
 * 2889-line ceiling and every new bridge method had to land in it.
 */
abstract class DashieJSBridgeBase(
    protected val context: Context,
    protected val webView: WebView,
    protected val voiceAssistant: () -> VoiceAssistantCoordinator?,
    protected val deviceControls: DeviceControlsCoordinator,
    protected val halitePrefs: () -> HalitePreferences?,
    protected val callbacks: DashieJSBridge.Callbacks,
    protected val rtspPlayerManager: () -> RtspPlayerManager?
) {
    companion object {
        internal const val TAG = "DashieJSBridge"
    }

    // Track if overlay has captured keyboard focus (settings modal open, etc.)
    // Delegated to haliteDelegate for state storage
    val overlayHasKeyboardFocus: Boolean
        get() = haliteDelegate.overlayHasKeyboardFocus

    // Lazy-initialized DashieApiPreferences for standard Dashie HA token storage
    protected val dashieApiPrefs by lazy {
        com.dashieapp.Dashie.api.DashieApiPreferences(context)
    }

    // Lazy-initialized managers for Voice & AI drawer section
    protected val wakeWordModelManager by lazy {
        com.dashieapp.Dashie.wakeword.models.WakeWordModelManager(context)
    }

    // VoiceOverlayBridge delegate for overlay NLP responses
    // Set by HaliteVoiceController when VoicePipelineCoordinator is initialized
    var voiceOverlayBridge: com.dashieapp.Dashie.halite.voice.VoiceOverlayBridge? = null
        set(value) {
            field = value
            // Propagate to the voice delegate so it can route JS responses
            voiceDelegate.voiceOverlayBridge = value
        }

    // Callback when JS signals TTS speech has ended
    var onTtsSpeechEndCallback: (() -> Unit)? = null
        set(value) {
            field = value
            voiceDelegate.onTtsSpeechEnd = value
        }

    // Callback when JS reports live brain progress (status copy for the thinking UI)
    var onVoiceProgressCallback: ((status: String) -> Unit)? = null
        set(value) {
            field = value
            voiceDelegate.onVoiceProgress = value
        }

    // Cascade conversation overlay (Dialog mode) — JS loop drives Live's overlay (§2).
    var onStartConversationOverlayCallback: (() -> Unit)? = null
        set(value) { field = value; voiceDelegate.onStartConversationOverlay = value }
    var onSetConversationListeningCallback: ((Boolean) -> Unit)? = null
        set(value) { field = value; voiceDelegate.onSetConversationListening = value }
    var onConversationTranscriptCallback: ((String, String) -> Unit)? = null
        set(value) { field = value; voiceDelegate.onConversationTranscript = value }
    var onConversationCardCallback: ((String) -> Unit)? = null
        set(value) { field = value; voiceDelegate.onConversationCard = value }
    var onEndConversationOverlayCallback: ((Boolean) -> Unit)? = null
        set(value) { field = value; voiceDelegate.onEndConversationOverlay = value }

    // Light sensor controller provider for custom auto-brightness
    // Set by MainActivity after HaliteComponentRegistry is initialized
    var lightSensorProvider: (() -> com.dashieapp.Dashie.halite.LightSensorBrightnessController?)? = null

    // Native sidebar provider — used by isDashBarPinned / getDashBarWidthPx
    // so JS layout doesn't reserve space for a sidebar that the visibility
    // gate has hidden via authSuppressed.
    var nativeSidebarProvider: (() -> com.dashieapp.Dashie.sidebar.NativeSidebarController?)? = null

    // Sync-by-default notifier (Phase 2). The webapp brackets its cloud→Kotlin
    // native-setter loop (pushDeviceSettingsToNative) with beginSettingsApply/
    // endSettingsApply so the notifier suppresses the resulting pref-change
    // echoes instead of dispatching them back out.
    var settingsSyncNotifierProvider: (() -> com.dashieapp.Dashie.halite.preferences.SettingsSyncNotifier?)? = null
    /** Whether THIS DEVICE is a kid tablet (KidTabletDeviceGate on the registry). Wired in SensorComponentWiring. */
    var kidTabletDeviceProvider: (() -> Boolean)? = null
    /** Forgets the kid-tablet bit + kid role (SignOutUiReset.resetKidState) when JS deletes the account. Wired in SensorComponentWiring. */
    var resetKidStateProvider: (() -> Unit)? = null

    // Layout delegate for native Kotlin widget positioning
    val layoutDelegate by lazy { JsBridgeLayoutDelegate() }

    // Reauth delegate — JS reports calendar/agenda widget bounds and the
    // global auth_invalid count so the Kotlin overlay can show a "Sign in
    // required" pill on the affected widget(s).
    val reauthDelegate by lazy { JsBridgeReauthDelegate() }

    // Auth state delegate — JS reports auth + HA-configured signals so the
    // visibility gate can hide rotator/widgets/sidebar in unauthenticated states.
    val authStateDelegate by lazy { JsBridgeAuthStateDelegate() }

    // Schedule delegate — JS (Dashie Cloud voice path) → native reminders.
    // Callback wired in VoiceComponentWiring → ScheduledActionManager.
    val scheduleDelegate by lazy {
        com.dashieapp.Dashie.webview.delegates.JsBridgeScheduleDelegate(webView)
    }

    // Speaker-ID delegate — JS voice path → guided voice-enrollment wizard.
    // Callback wired in VoiceComponentWiring → VoiceEnrollmentController.
    val speakerIdDelegate by lazy {
        com.dashieapp.Dashie.webview.delegates.JsBridgeSpeakerIdDelegate(webView)
    }

    // Performance delegate for diagnostics and performance settings
    protected val performanceDelegate by lazy {
        JsBridgePerformanceDelegate(context, webView, halitePrefs).also { delegate ->
            delegate.onPerformanceOverlayChanged = { enabled -> onPerformanceOverlayChanged?.invoke(enabled) }
            delegate.onThresholdsChanged = { onThresholdsChanged?.invoke() }
            delegate.onStealthRefreshSettingsChanged = { onStealthRefreshSettingsChanged?.invoke() }
        }
    }

    // Halite delegate for kiosk-specific features
    val haliteDelegate by lazy {
        com.dashieapp.Dashie.webview.delegates.JsBridgeHaliteDelegate(
            context = context,
            webView = webView,
            halitePrefs = halitePrefs,
            rtspPlayerManager = rtspPlayerManager
        ).also { delegate ->
            delegate.onOpenSystemDetails = { callbacks.onOpenSystemDetails() }
            delegate.onShowPinDialog = { callbacks.onShowPinDialog() }
            delegate.onSendDiagnosticsHeadless = { callbacks.onSendDiagnosticsHeadless() }
            delegate.onSendPendingCrashReportHeadless = { callbacks.onSendPendingCrashReportHeadless() }
            delegate.onOnboardingComplete = { callbacks.onOnboardingComplete() }
            delegate.onRequestPermissionByType = { type -> callbacks.onRequestPermissionByType(type) }
            delegate.onRequestAllOnboardingPermissions = { callbacks.onRequestAllOnboardingPermissions() }
        }
    }

    // HA delegate for Home Assistant proxy, login, tokens, and display prefs
    protected val haDelegate by lazy {
        JsBridgeHaDelegate(context, webView, halitePrefs).also { delegate ->
            delegate.onOpenHaLogin = { haUrl -> callbacks.openHaLogin(haUrl) }
        }
    }

    // Sports delegate — receives the household's chosen write-target calendar from JS.
    // Receive-only by design: JS owns sports.targetCalendarId (account-level, user_settings),
    // and the native picker writes it by asking JS through the WebView. See the delegate.
    // Public like `settingsDataDelegate`: the native Sports settings page registers its
    // answer-listeners on it (via sportsDelegateOrDrop), the same way the calendar page does.
    val sportsDelegate by lazy {
        // The WebView is passed as a PROVIDER, not a reference: the device-direct fetch answers
        // seconds later and the WebView can be replaced under it (`stale_webview_refs`).
        com.dashieapp.Dashie.webview.delegates.JsBridgeSportsDelegate(halitePrefs) { webView }
    }

    // Smart Home widget delegate (HC 10-14): the widget's mode answer + the plugin fixture's two HA calls, answered by
    // TabletHa's gates. WebView as a PROVIDER: an HA call answers seconds later (`stale_webview_refs`).
    protected val smartHomeDelegate by lazy {
        com.dashieapp.Dashie.webview.delegates.JsBridgeSmartHomeDelegate(context.applicationContext) { webView }
    }

    // Camera relay transport (HC 10-15, relay structure §5): the page's private relay:<owner> channel hands messages in
    // unopened; RelayService decides. WebView as a PROVIDER, like the Smart Home delegate above.
    protected val relayDelegate by lazy {
        com.dashieapp.Dashie.webview.delegates.JsBridgeRelayDelegate(context.applicationContext) { webView }
    }

    // Theme overlay delegate — setThemeOverlay(json): Boolean (contract row 184). Wired per bridge by
    // ThemeOverlayWiring; until then it answers false and JS keeps drawing in the WebView.
    val themeOverlayDelegate by lazy { com.dashieapp.Dashie.webview.delegates.JsBridgeThemeOverlayDelegate() }

    // Timer delegate for timer overlay postMessage bridge
    protected val timerDelegate by lazy {
        JsBridgeTimerDelegate(webView).also { delegate ->
            delegate.onTimerCreated = { timerJson -> callbacks.onTimerCreated(timerJson) }
            delegate.onTimerUpdated = { timerJson -> callbacks.onTimerUpdated(timerJson) }
            delegate.onTimerCompleted = { timerJson -> callbacks.onTimerCompleted(timerJson) }
            delegate.onTimerCancelled = { timerId -> callbacks.onTimerCancelled(timerId) }
        }
    }

    // Music delegate for music player overlay bridge
    protected val musicDelegate by lazy {
        JsBridgeMusicDelegate(webView).also { delegate ->
            delegate.onMusicPlayerUpdate = { musicJson -> onMusicPlayerUpdate?.invoke(musicJson) }
            delegate.onMusicPlayerHide = { onMusicPlayerHide?.invoke() }
            delegate.onMusicPlayerEntityNotFound = { entityId -> onMusicPlayerEntityNotFound?.invoke(entityId) }
            delegate.onRecentlyPlayedUpdate = { json -> onRecentlyPlayedUpdate?.invoke(json) }
        }
    }

    // HA connection provider for direct REST API music calls
    // Provider for the native dashboard-health coordinator (forwarded to haDelegate
    // so JS iframe-health signals reach it). Provider survives WebView recreation.
    var dashboardHealthCoordinatorProvider:
        (() -> com.dashieapp.Dashie.halite.DashboardHealthCoordinator?)? = null
        set(value) {
            field = value
            haDelegate.dashboardHealthCoordinatorProvider = value
        }

    var musicHaConnectionProvider: (() -> JsBridgeMusicDelegate.HaConnectionInfo?)? = null
        set(value) {
            field = value
            musicDelegate.haConnectionProvider = value
        }

    // Callbacks for music player events (wired by MainActivity or HaliteComponentWiring)
    var onMusicPlayerUpdate: ((String) -> Unit)? = null
    var onMusicPlayerHide: (() -> Unit)? = null
    var onMusicPlayerEntityNotFound: ((String) -> Unit)? = null
    var onRecentlyPlayedUpdate: ((String) -> Unit)? = null

    /**
     * When set, sendMusicCommand routes through MA REST API instead of HA iframe CustomEvents.
     * Wired by HaliteComponentWiring when MA API credentials are available.
     */
    var onVoiceMusicCommand: ((String, String) -> Unit)?
        get() = musicDelegate.onVoiceMusicCommand
        set(value) { musicDelegate.onVoiceMusicCommand = value }

    /** Play-state source for [BridgeMediaSurface.getMusicPlayState]; wired by MusicComponentWiring. */
    var musicPlayStateProvider: (() -> String)?
        get() = musicDelegate.musicPlayStateProvider
        set(value) { musicDelegate.musicPlayStateProvider = value }

    // Video feed trigger callback: entityId, newState
    var onVideoFeedTrigger: ((String, String) -> Unit)? = null

    // Device delegate for device info, lifecycle, kiosk mode, dark mode, auto-brightness
    protected val deviceDelegate by lazy {
        JsBridgeDeviceDelegate(context, webView, halitePrefs, deviceControls).also { delegate ->
            delegate.onExitApp = { callbacks.onExitApp() }
            delegate.onRestartApp = { callbacks.onRestartApp() }
            delegate.onSoftRestartApp = { callbacks.onSoftRestartApp() }
            delegate.onShowExitConfirmation = { callbacks.showExitConfirmation() }
            delegate.onShowSignInClose = { callbacks.showSignInCloseConfirmation() }
            delegate.onEnableImmersiveMode = { callbacks.enableImmersiveMode() }
            delegate.onDisableImmersiveMode = { callbacks.disableImmersiveMode() }
            delegate.isKioskModeEnabled = { callbacks.isKioskModeEnabled() }
            delegate.onSetDarkMode = { isDark -> callbacks.setDarkMode(isDark) }
            delegate.onOpenWifiSetup = { callbacks.openWifiSetup() }
            delegate.onOpenAutoBrightnessSettings = { callbacks.openAutoBrightnessSettings() }
            delegate.onRequestMicrophonePermission = { callbacks.onRequestMicrophonePermission() }
            delegate.lightSensorProvider = lightSensorProvider
        }
    }

    // Settings delegate for display, RTSP, sleep/wake, boot, and advanced settings
    internal val settingsDelegate by lazy {
        JsBridgeSettingsDelegate(context, webView, halitePrefs, { settingsSyncNotifierProvider?.invoke()?.isApplying == true },
            { kidTabletDeviceProvider?.invoke() == true }, { resetKidStateProvider?.invoke() }).also { delegate ->
            delegate.onRtspEnabledChanged = { enabled -> callbacks.onRtspEnabledChanged(enabled) }
            delegate.onReturnHomeTimeoutChanged = { seconds -> callbacks.onReturnHomeTimeoutChanged(seconds) }
            delegate.onRequestDeviceAdmin = { callbacks.onRequestDeviceAdmin() }
            delegate.onSleepNow = { callbacks.onSleepNow() }
            delegate.onWakeNow = { callbacks.onWakeNow() }
            delegate.onSleepSettingsChanged = { callbacks.onSleepSettingsChanged() }
            delegate.onScreensaverSettingsChanged = { callbacks.onScreensaverSettingsChanged() }
            delegate.onOpenMotionWakeSettings = { callbacks.onOpenMotionWakeSettings() }
            delegate.onShowHaMediaFolderPicker = { callbacks.onShowHaMediaFolderPicker() }
            delegate.isRtspRunning = { callbacks.isRtspRunning() }
            delegate.hasRtspFailed = { callbacks.hasRtspFailed() }
            delegate.getRtspFailureReason = { callbacks.getRtspFailureReason() }
        }
    }

    // Voice delegate for TTS, STT, wake word, AGC, and voice/AI settings
    protected val voiceDelegate by lazy {
        JsBridgeVoiceDelegate(context, webView, voiceAssistant, halitePrefs, wakeWordModelManager).also { delegate ->
            delegate.onRecordWakeWordSample = { callbacks.onRecordWakeWordSample() }
            delegate.onToggleVoiceEnabled = { callbacks.onToggleVoiceEnabled() }
            delegate.onOpenMotionWakeSettings = { callbacks.onOpenMotionWakeSettings() }
            delegate.onVoicePipelineModeChanged = { callbacks.onVoicePipelineModeChanged() }
            delegate.onResponseHandlingChanged = { showResponses -> callbacks.onResponseHandlingChanged(showResponses) }
            delegate.onShowHaPipelinePicker = { callback -> callbacks.onShowHaPipelinePicker(callback) }
            delegate.onRestartApp = { callbacks.onRestartApp() }
            delegate.onMicMutedChanged = { muted -> callbacks.onMicMutedChanged(muted) }
            delegate.onSampleCollectionChanged = { enabled -> callbacks.onSampleCollectionChanged(enabled) }
            delegate.onShowVoiceNotice = { message, detail -> callbacks.onShowVoiceNotice(message, detail) }
            delegate.onShowHaCommandResult = { message, command -> callbacks.onShowHaCommandResult(message, command) }
            delegate.voiceCapabilityProvider = { callbacks.getVoiceCapabilities() }
            delegate.voiceOverlayBridge = voiceOverlayBridge
        }
    }

    // Callback for when performance overlay setting changes (so MainActivity can notify overlay)
    var onPerformanceOverlayChanged: ((Boolean) -> Unit)? = null

    // Callback for when thresholds change (so performance overlay can update tick marks)
    var onThresholdsChanged: (() -> Unit)? = null

    // Callback for when stealth refresh settings change (so HaliteScreenController can update)
    var onStealthRefreshSettingsChanged: (() -> Unit)? = null

    // Timer Control Methods (Kotlin → JavaScript)
    fun createTimer(durationSeconds: Int, description: String?) = timerDelegate.createTimer(durationSeconds, description)
    fun pauseTimer(timerId: String) = timerDelegate.pauseTimer(timerId)
    fun resumeTimer(timerId: String) = timerDelegate.resumeTimer(timerId)
    fun cancelTimer(timerId: String) = timerDelegate.cancelTimer(timerId)
    fun minimizeTimer(timerId: String) = timerDelegate.minimizeTimer(timerId)
    fun expandTimer(timerId: String) = timerDelegate.expandTimer(timerId)
    fun extendTimer(timerId: String, seconds: Int) = timerDelegate.extendTimer(timerId, seconds)

    // Music Control Methods (Kotlin → JavaScript)
    fun sendMusicPlayPause() = musicDelegate.sendPlayPause()
    fun sendMusicNext() = musicDelegate.sendNext()
    fun sendMusicPrevious() = musicDelegate.sendPrevious()
    fun sendMusicStop() = musicDelegate.sendStop()
    fun sendMusicToggleMinimize() = musicDelegate.sendToggleMinimize()
    fun sendMusicVolumeSet(volumeLevel: Float) = musicDelegate.sendVolumeSet(volumeLevel)
    fun sendMusicSwitchEntity(entityId: String) = musicDelegate.sendSwitchEntity(entityId)

    /** Play a recently played item by its MA URI. Called from Kotlin, not from JS. */
    fun sendPlayRecentItem(uri: String) = musicDelegate.sendPlayRecentItem(uri)

    // ============================================
    // Settings Data Bridge (Family, Calendar — delegated to settingsDataDelegate)
    // ============================================

    /** Settings data delegate for async data callbacks from JS services */
    val settingsDataDelegate = JsBridgeSettingsDataDelegate()

    // ── Subscription State Sync ──────────────────────────────────────
    // ============================================

    /** Subscription delegate for syncing state from JS to native */
    val subscriptionDelegate: com.dashieapp.Dashie.webview.delegates.JsBridgeSubscriptionDelegate by lazy {
        com.dashieapp.Dashie.webview.delegates.JsBridgeSubscriptionDelegate(context)
    }

    // ── Feature Visibility Sync ──────────────────────────────────────
    // ============================================

    /** Feature visibility delegate — pushed by JS featureAccessService on
     *  init/refresh so Kotlin Control Center can hide alpha-rollout features
     *  from default beta users. JS authoritative; Kotlin follower.
     *  Plan: dashieapp_staging .reference/build-plans/20260508_DASHIE_CLOUD_BETA_READINESS.md §1.6 */
    val featureVisibilityDelegate: com.dashieapp.Dashie.webview.delegates.JsBridgeFeatureVisibilityDelegate by lazy {
        com.dashieapp.Dashie.webview.delegates.JsBridgeFeatureVisibilityDelegate(context)
    }
}
