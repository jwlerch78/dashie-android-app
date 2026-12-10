package com.dashieapp.Dashie.webview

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
import com.dashieapp.Dashie.webview.bridge.BridgeHaSurface

/**
 * JavaScript bridge for WebView communication.
 * Provides @JavascriptInterface methods callable from web app.
 *
 * This class is registered with WebView as "DashieNative" and handles:
 * - Voice control (TTS, speech recognition, wake word)
 * - Device controls (volume, brightness, settings)
 * - App lifecycle (restart, exit, cache clear)
 * - Halite/kiosk mode features
 * - Boot settings and preferences
 */
class DashieJSBridge(
    context: Context,
    webView: WebView,
    voiceAssistant: () -> VoiceAssistantCoordinator?,
    deviceControls: DeviceControlsCoordinator,
    halitePrefs: () -> HalitePreferences?,
    callbacks: DashieJSBridge.Callbacks,
    rtspPlayerManager: () -> RtspPlayerManager? = { null }
) : BridgeHaSurface(context, webView, voiceAssistant, deviceControls, halitePrefs, callbacks, rtspPlayerManager) {
    /**
     * Callbacks for actions that require MainActivity involvement.
     * Decomposed into domain-specific sub-interfaces for maintainability.
     * The composed [Callbacks] interface extends all sub-interfaces for backward compatibility.
     */
    interface CoreCallbacks {
        fun onExitApp()
        fun onRestartApp()
        fun onSoftRestartApp()
        fun onRecordWakeWordSample()
        fun isTabletDevice(): Boolean
        fun enableImmersiveMode()
        fun disableImmersiveMode()
        fun isKioskModeEnabled(): Boolean
        fun openWifiSetup()
        fun setDarkMode(isDark: Boolean)
        fun recreateWebViewForDarkMode() {}
        fun onForceKioskModeChanged(enabled: Boolean) {}
        fun onInjectTouch(x: Float, y: Float) {}
        // Called from JS (LayoutCanvasInputHandler) when d-pad LEFT hits the
        // leftmost slot in Dashie dashboard mode — yields focus to the sidebar.
        fun focusSidebar() {}
        // Portrait widgets mode: JS calls this (instead of focusSidebar) when
        // d-pad DOWN hits the bottom slot — focuses the native bottom bar.
        fun focusBottomBar() {}
        // Native Kotlin focus ring — JS passes slot bounds in PHYSICAL pixels
        // (CSS px × devicePixelRatio) and a state ("focused" or "activated").
        // Ring paints above WebView + native widgets, below the sidebar.
        fun setFocusRingBounds(x: Int, y: Int, w: Int, h: Int, state: String) {}
        fun hideFocusRing() {}
        // Activate a native Kotlin widget for d-pad input. While active,
        // MainInputHandler routes d-pad keys to NativeWidgetFocusManager
        // instead of forwarding to JS. Called from JS LayoutCanvasInputHandler
        // when the user presses Enter over a slot whose widget is native.
        fun enterNativeWidget(widgetId: String) {}
        // Symmetric to enterNativeWidget — JS coordinator (e.g. photosMenu)
        // calls this when its menu state goes idle so Kotlin's
        // NativeWidgetFocusManager releases d-pad focus back to the JS
        // layout canvas.
        fun releaseNativeWidget() {}
        // Mirrors DisplayPreferences.showUiTips. JS widgets (e.g. calendar
        // TV focus overlay) query this to decide whether to render their
        // on-screen hint strips.
        fun areUiTipsEnabled(): Boolean = true
    }

    interface DialogCallbacks {
        fun openAutoBrightnessSettings()
        fun showLockDialog()
        fun showPinRecoveryDialog()
        fun showExitConfirmation()
        /** Item 23: 3-button dialog for X on the sign-in screen when HA
         *  is configured. Default-implemented so existing callers don't
         *  need to define it. */
        fun showSignInCloseConfirmation() {}
        // Dismiss any currently-visible native overlays (control center,
        // sidebar popouts) so a WebView overlay (e.g. OAuth QR modal) shows
        // without something drawn on top of it.
        fun dismissSystemOverlays() {}
        fun onToggleVoiceEnabled()
        fun onScreensaverSettingsChanged() {}
        fun onOpenMotionWakeSettings() {}
        fun onShowHaMediaFolderPicker() {}
        fun onOpenAutoBrightnessSettings() {}
        fun onOpenSystemDetails() {}
        fun onShowPinDialog() {}
        fun onShowRecoveryEmailDialog() {}
        fun onShowRestartRequired(message: String) {}
        fun onShowDiagnosticsDialog() {}
        // Remote-trigger headless variants — Console publishes a command on
        // the per-device realtime channel, the webapp listener calls these.
        fun onSendDiagnosticsHeadless() {}
        fun onSendPendingCrashReportHeadless() {}
        fun onShowHaPipelinePicker(callback: (id: String, name: String) -> Unit) {}
    }

    interface SleepWakeCallbacks {
        fun onSleepNow() {}
        fun onWakeNow() {}
        fun onSleepSettingsChanged() {}
    }

    /**
     * Refcounted fullscreen-mode coordination for JS callers (auth flows,
     * voice overlay, photo widget fullscreen, modals). See
     * [com.dashieapp.Dashie.webview.FullscreenModeManager] for semantics.
     * Replaces the older one-way [DialogCallbacks.dismissSystemOverlays].
     *
     * Also handles JS-driven page-lifecycle signals: notifyPageUnloading
     * fires from a JS `pagehide` listener so native widgets / overlays
     * respond instantly to reloads instead of waiting for the slower
     * WebViewClient.onPageStarted lifecycle hook.
     */
    interface FullscreenCallbacks {
        fun enterFullscreen(token: String) {}
        fun exitFullscreen(token: String) {}
        fun notifyPageUnloading() {}
    }

    interface VoiceCallbacks {
        fun onVoicePipelineModeChanged() {}
        fun onResponseHandlingChanged(showResponses: Boolean) {}
        fun onMicMutedChanged(muted: Boolean) {}
        fun onSampleCollectionChanged(enabled: Boolean) {}
        fun onRequestMicrophonePermission() {}
        // FB28: JS asks native to show a voice-feedback toast (e.g. "didn't understand")
        // so it renders through the SAME native card as the no-speech notice and paints
        // over native overlays (music player). detail = optional subline (command heard).
        // ABSTRACT (no default body) — same reason as onShowHaCommandResult: a default `{}`
        // here is NOT forwarded by the Callbacks object's `by`-delegation, so it would run the
        // empty default instead of JsBridgeVoiceCallbacks' override and the toast never shows.
        fun onShowVoiceNotice(message: String, detail: String)
        // HA command confirmation ("Turned on String Lights") — the JS 'ha' toast, ported to a
        // native card so it draws OVER the voice overlay instead of behind it in the WebView.
        // ABSTRACT (no default body): Kotlin `by`-delegation only forwards abstract interface
        // members to the delegate — a method with a default `{}` here would run the empty default
        // instead of JsBridgeVoiceCallbacks' override (the card would silently never show).
        fun onShowHaCommandResult(message: String, command: String)

        /**
         * ROW 68 — the per-device VOICE CAPABILITY record, SYNCHRONOUSLY, so the device's own JS
         * can upload it into `user_devices.settings.aiVoice.voiceCapabilities`.
         *
         * 🔴 Why this exists alongside `?cmd=voiceEngines`: that endpoint serves the record only
         * over the on-device `:2323` HTTP API, and the console renders ANOTHER device's card from
         * `user_devices` — so the capability field the card's hide-rule reads had no writer. This
         * is the SAME record over the bridge, deliberately NOT a second representation (there are
         * already three ways to ask "which STT is this device using"; a fourth is the defect).
         *
         * ⚠️ ABSTRACT, no default body — Kotlin `by`-delegation forwards only abstract interface
         * members, so a `{}` default here would run instead of the override and the JS would read
         * an empty string forever. That has bitten this interface twice; see the two notes above.
         *
         * @return the record as JSON, or **`""` when there is no voice controller at all** (the
         *   bridge can be up before voice is). `""` means ASK AGAIN LATER — it must never be
         *   uploaded. A live stack with nothing registered returns real JSON with
         *   `stackUp: false`, which is a different answer and IS safe to upload.
         */
        fun getVoiceCapabilities(): String
    }

    interface TimerCallbacks {
        fun onTimerCreated(timerJson: String) {}
        fun onTimerUpdated(timerJson: String) {}
        fun onTimerCompleted(timerJson: String) {}
        fun onTimerCancelled(timerId: String) {}
    }

    interface MusicCallbacks {
        fun onToggleMusicPlayer() {}
        fun isMusicPlayerVisible(): Boolean = false
        fun isMusicPlayerEnabled(): Boolean = false
        fun onMusicPlayerEnabledChanged(enabled: Boolean) {}
        fun onMusicPlayerEntityChanged(entityId: String) {}
        fun onMusicPlayerShowWithScreensaverChanged(enabled: Boolean) {}
    }

    interface VideoFeedCallbacks {
        fun isVideoFeedsEnabled(): Boolean = false
        fun areVideoFeedsPaused(): Boolean = false
        fun pauseVideoFeeds() {}
        fun resumeVideoFeeds() {}
        fun getActiveVideoFeedRuleIds(): String = "[]"
        fun showVideoFeedByRuleId(ruleId: String) {}
        fun dismissVideoFeedByRuleId(ruleId: String) {}
        // ABSTRACT on purpose: Kotlin by-delegation (MainActivity.createJsBridgeCallbacks)
        // only generates forwarders for abstract members — a default `{}` body here would
        // silently run the empty default instead of JsBridgeVideoFeedCallbacks' override.
        /** Voice "show me the pool camera" → large centered focal card (NOT the PiP pop-alert). */
        fun showVideoFeedFocal(ruleId: String)
        /** Voice "hide the pool camera" → closes focal drawer OR PiP card, whichever is up. */
        fun dismissVideoFeedByVoice(ruleId: String)
        /** Voice "show me the pool camera from 10 minutes ago" → full-screen Frigate playback, seeked. */
        fun showVideoFeedPlaybackAt(ruleId: String, timestampSec: Double)
        /** Kid tablet My stuff "Cameras" tile → open the camera strip (the strip button is gone in kid mode). */
        fun openVideoFeedStrip()
        /** Feeds ON and at least one ENABLED rule — what the strip actually needs to show anything. */
        fun hasEnabledVideoFeeds(): Boolean
        fun areVideoFeedAlertsMuted(): Boolean = false
        fun setVideoFeedAlertsMuted(muted: Boolean) {}
        fun getVideoFeedLayout(): String = "grid"
        fun cycleVideoFeedLayout(): String = "grid"
        fun setVideoFeedMenuOpen(open: Boolean) {}
    }

    interface SidebarSyncCallbacks {
        fun closeSidebar() {}
        fun dismissNativeSidebar() {}
        fun revealNativeSidebar() {}
        fun stopSidebarAutoHide() {}
        fun openHamburgerPopout() {}
        fun getSidebarHamburgerY(): Int = -1
        fun getControlCenterItemBounds(): String = "{}"
        fun onDashBarPinChanged(pinned: Boolean) {}
        fun onSetEnabledViews(viewIds: List<String>) {}
        fun onSetActiveView(viewId: String) {}
        fun onSetSidebarAccentColor(color: String) {}
        fun onOpenEventThemeChooser(anchorJson: String) {}
    }

    interface NavigationCallbacks {
        fun openHaLogin(haUrl: String)
        fun onReloadDashboard() {}
        fun onOpenSettings() {}
        // Open native Settings activity directly to a specific page (e.g.
        // "calendar"). Same Intent extra ("navigate_to") used by control
        // center routing in MainActivity.
        fun onOpenSettingsPage(pageId: String) {}
        /** The kid tablet's parent page, behind the household PIN (KS 10-13). */
        fun onOpenKidTabletParent() {}
        fun onOpenControlCenter() {}
        fun onOpenDrawer() {}
        fun onRtspEnabledChanged(enabled: Boolean) {}
        fun onReturnHomeTimeoutChanged(seconds: Int) {}
        fun onApiEnabledChanged(enabled: Boolean) {}
        fun onRequestDeviceAdmin() {}
        fun isRtspRunning(): Boolean = false
        fun hasRtspFailed(): Boolean = false
        fun getRtspFailureReason(): String? = null
        fun onHaUrlChanged(url: String) {}
        fun onHaIframeLoaded() {}
    }

    interface OnboardingCallbacks {
        fun onOnboardingComplete() {}
        fun onRequestPermissionByType(type: String) {}
        fun onRequestAllOnboardingPermissions() {}
    }

    // Composed master interface — backward compatible with all existing callers
    interface Callbacks :
        CoreCallbacks,
        DialogCallbacks,
        SleepWakeCallbacks,
        FullscreenCallbacks,
        VoiceCallbacks,
        TimerCallbacks,
        MusicCallbacks,
        VideoFeedCallbacks,
        SidebarSyncCallbacks,
        NavigationCallbacks,
        OnboardingCallbacks
}
