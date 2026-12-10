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
 * Media: photos widget, generic widget overlay, video-feed PiP, camera streaming, RTSP, timer overlay, music player.
 *
 * One link of the `DashieNative` surface chain — see [DashieJSBridgeBase] for why the bridge is a chain
 * and the rule that keeps it reachable. Methods only; state lives in the base.
 */
abstract class BridgeMediaSurface(
    context: Context,
    webView: WebView,
    voiceAssistant: () -> VoiceAssistantCoordinator?,
    deviceControls: DeviceControlsCoordinator,
    halitePrefs: () -> HalitePreferences?,
    callbacks: DashieJSBridge.Callbacks,
    rtspPlayerManager: () -> RtspPlayerManager?
) : BridgePreferencesSurface(context, webView, voiceAssistant, deviceControls, halitePrefs, callbacks, rtspPlayerManager) {

    // ============================================
    // Photos widget — domain-specific bridge methods (full screen, upload,
    // source type). Menu rendering goes through the generic widget
    // overlay bridge below.
    // ============================================

    @JavascriptInterface
    fun openPhotosExplorer(widgetId: String) =
        layoutDelegate.openPhotosExplorer(widgetId)

    @JavascriptInterface
    fun openPhotosUpload(widgetId: String) =
        layoutDelegate.openPhotosUpload(widgetId)

    @JavascriptInterface
    fun nextPhoto(widgetId: String) =
        layoutDelegate.nextPhoto(widgetId)

    @JavascriptInterface
    fun previousPhoto(widgetId: String) =
        layoutDelegate.previousPhoto(widgetId)

    @JavascriptInterface
    fun getPhotosSourceType(): String =
        layoutDelegate.getPhotosSourceType()

    @JavascriptInterface
    fun setPhotosSourceType(sourceType: String) =
        layoutDelegate.setPhotosSourceType(sourceType)

    @JavascriptInterface
    fun isPhotosShowingDashieCloudEmpty(): Boolean =
        layoutDelegate.isPhotosShowingDashieCloudEmpty()

    // ============================================================================
    // Generic widget overlay bridge (go-forward pattern)
    // ============================================================================

    @JavascriptInterface
    fun showWidgetHint(widgetId: String, x: Int, y: Int, w: Int, h: Int, text: String) =
        layoutDelegate.showWidgetHint(widgetId, x, y, w, h, text)

    @JavascriptInterface
    fun hideWidgetHint(widgetId: String) =
        layoutDelegate.hideWidgetHint(widgetId)

    @JavascriptInterface
    fun showWidgetMenu(
        widgetId: String, jsCoordinator: String,
        x: Int, y: Int, w: Int, h: Int,
        itemsJson: String, selectedIndex: Int
    ) = layoutDelegate.showWidgetMenu(widgetId, jsCoordinator, x, y, w, h, itemsJson, selectedIndex)

    @JavascriptInterface
    fun setWidgetMenuSelection(widgetId: String, index: Int) =
        layoutDelegate.setWidgetMenuSelection(widgetId, index)

    @JavascriptInterface
    fun setWidgetMenuItem(widgetId: String, index: Int, label: String, iconKey: String) =
        layoutDelegate.setWidgetMenuItem(widgetId, index, label, iconKey)

    @JavascriptInterface
    fun hideWidgetMenu(widgetId: String) =
        layoutDelegate.hideWidgetMenu(widgetId)

    @JavascriptInterface
    fun showWidgetSettings(
        widgetId: String, jsCoordinator: String, title: String,
        x: Int, y: Int, w: Int, h: Int,
        itemsJson: String, selectedIndex: Int
    ) = layoutDelegate.showWidgetSettings(widgetId, jsCoordinator, title, x, y, w, h, itemsJson, selectedIndex)

    @JavascriptInterface
    fun setWidgetSettingsSelection(widgetId: String, index: Int) =
        layoutDelegate.setWidgetSettingsSelection(widgetId, index)

    @JavascriptInterface
    fun setWidgetSettingsItemChecked(widgetId: String, index: Int, checked: Boolean) =
        layoutDelegate.setWidgetSettingsItemChecked(widgetId, index, checked)

    @JavascriptInterface
    fun hideWidgetSettings(widgetId: String) =
        layoutDelegate.hideWidgetSettings(widgetId)

    @JavascriptInterface
    fun isDashMenuEnabled(): Boolean = settingsDelegate.isDashMenuEnabled()

    @JavascriptInterface
    fun setDashMenuEnabled(enabled: Boolean) = settingsDelegate.setDashMenuEnabled(enabled)

    // ============================================
    // Video Feed PiP Settings (delegated to settingsDelegate)
    // ============================================

    @JavascriptInterface
    fun getVideoFeedSettings(): String = settingsDelegate.getVideoFeedSettings()

    @JavascriptInterface
    fun saveVideoFeedConfig(configJson: String) = settingsDelegate.saveVideoFeedConfig(configJson)

    @JavascriptInterface
    fun previewVideoFeedChime(soundName: String) = settingsDelegate.previewVideoFeedChime(soundName)

    @JavascriptInterface
    fun getAlertVolume(): Int = settingsDelegate.getAlertVolume()

    @JavascriptInterface
    fun setAlertVolume(percent: Int) = settingsDelegate.setAlertVolume(percent)

    @JavascriptInterface
    fun onVideoFeedTrigger(json: String) {
        Log.i(TAG, "onVideoFeedTrigger received: $json")
        try {
            val obj = org.json.JSONObject(json)
            val entityId = obj.optString("entityId", "")
            val newState = obj.optString("newState", "")
            if (entityId.isNotEmpty() && newState.isNotEmpty()) {
                Log.i(TAG, "Video feed trigger: entity=$entityId, newState=$newState, callback=${onVideoFeedTrigger != null}")
                onVideoFeedTrigger?.invoke(entityId, newState)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse video feed trigger: $json", e)
        }
    }

    // ============================================
    // Video Feed PiP Controls (dash-menu camera popout)
    // ============================================

    @JavascriptInterface
    fun isVideoFeedsEnabled(): Boolean = callbacks?.isVideoFeedsEnabled() ?: false

    @JavascriptInterface
    fun areVideoFeedsPaused(): Boolean = callbacks?.areVideoFeedsPaused() ?: false

    @JavascriptInterface
    fun pauseVideoFeeds() {
        Log.i(TAG, "pauseVideoFeeds called from JS")
        callbacks?.pauseVideoFeeds()
    }

    @JavascriptInterface
    fun resumeVideoFeeds() {
        Log.i(TAG, "resumeVideoFeeds called from JS")
        callbacks?.resumeVideoFeeds()
    }

    @JavascriptInterface
    fun getActiveVideoFeedRuleIds(): String = callbacks?.getActiveVideoFeedRuleIds() ?: "[]"

    /**
     * Open the camera strip. Called by the kid tablet's My stuff "Cameras" tile (js/shared/kid-tablet/kid-menu.js),
     * which replaces the sidebar camera button on a kid tablet (John, 2026-10-04). JS feature-detects it: an older
     * APK simply has no Cameras tile.
     */
    /**
     * True only when the camera strip would show something: feeds on AND at least one enabled rule. The kid tablet's
     * Cameras tile is drawn on this, so it never opens onto "nothing to show" (Fire, 2026-10-04: feeds on, 0 rules).
     */
    @JavascriptInterface
    fun hasEnabledCameras(): Boolean = callbacks.hasEnabledVideoFeeds()

    @JavascriptInterface
    fun openCameras() {
        Log.i(TAG, "openCameras called from JS")
        callbacks.openVideoFeedStrip()
    }

    @JavascriptInterface
    fun showVideoFeedByRuleId(ruleId: String) {
        Log.i(TAG, "showVideoFeedByRuleId: $ruleId")
        callbacks?.showVideoFeedByRuleId(ruleId)
    }

    @JavascriptInterface
    fun dismissVideoFeedByRuleId(ruleId: String) {
        Log.i(TAG, "dismissVideoFeedByRuleId: $ruleId")
        callbacks?.dismissVideoFeedByRuleId(ruleId)
    }

    /** Voice show: the large centered focal card (playback-clickable), not the PiP pop-alert. */
    @JavascriptInterface
    fun showVideoFeedFocal(ruleId: String) {
        Log.i(TAG, "showVideoFeedFocal: $ruleId")
        callbacks?.showVideoFeedFocal(ruleId)
    }

    /** Voice hide: closes the focal drawer or the PiP card, whichever is showing. */
    @JavascriptInterface
    fun dismissVideoFeedByVoice(ruleId: String) {
        Log.i(TAG, "dismissVideoFeedByVoice: $ruleId")
        callbacks?.dismissVideoFeedByVoice(ruleId)
    }

    /** Voice playback: full-screen Frigate timeline, seeked to a past wall-clock time.
     *  timestampSec is a Double — JS numbers are doubles, and epoch seconds outlive Int. */
    @JavascriptInterface
    fun showVideoFeedPlaybackAt(ruleId: String, timestampSec: Double) {
        Log.i(TAG, "showVideoFeedPlaybackAt: $ruleId @ $timestampSec")
        callbacks?.showVideoFeedPlaybackAt(ruleId, timestampSec)
    }

    @JavascriptInterface
    fun areVideoFeedAlertsMuted(): Boolean = callbacks?.areVideoFeedAlertsMuted() ?: false

    @JavascriptInterface
    fun setVideoFeedAlertsMuted(muted: Boolean) {
        Log.i(TAG, "setVideoFeedAlertsMuted: $muted")
        callbacks?.setVideoFeedAlertsMuted(muted)
    }

    @JavascriptInterface
    fun getVideoFeedLayout(): String {
        val layout = callbacks?.getVideoFeedLayout() ?: "grid"
        Log.i(TAG, "getVideoFeedLayout: $layout")
        return layout
    }

    @JavascriptInterface
    fun cycleVideoFeedLayout(): String {
        val next = callbacks?.cycleVideoFeedLayout() ?: "grid"
        Log.i(TAG, "cycleVideoFeedLayout: → $next")
        return next
    }

    @JavascriptInterface
    fun setVideoFeedMenuOpen(open: Boolean) {
        callbacks?.setVideoFeedMenuOpen(open)
    }

    // ============================================
    // Camera Streaming Settings (delegated to settingsDelegate)
    // ============================================

    @JavascriptInterface
    fun getRtspSettings(): String = settingsDelegate.getRtspSettings()

    @JavascriptInterface
    fun getEncoderCapabilities(): String = settingsDelegate.getEncoderCapabilities()

    @JavascriptInterface
    fun setRtspEnabled(enabled: Boolean) = settingsDelegate.setRtspEnabled(enabled)

    @JavascriptInterface
    fun setRtspResolution(resolution: String) = settingsDelegate.setRtspResolution(resolution)

    @JavascriptInterface
    fun setRtspCustomWidth(width: Int) = settingsDelegate.setRtspCustomWidth(width)

    @JavascriptInterface
    fun setRtspCustomHeight(height: Int) = settingsDelegate.setRtspCustomHeight(height)

    @JavascriptInterface
    fun setRtspFps(fps: Int) = settingsDelegate.setRtspFps(fps)

    @JavascriptInterface
    fun setRtspSoftwareEncoding(enabled: Boolean) = settingsDelegate.setRtspSoftwareEncoding(enabled)

    @JavascriptInterface
    fun setRtspDisableMirrorCorrection(enabled: Boolean) = settingsDelegate.setRtspDisableMirrorCorrection(enabled)

    @JavascriptInterface
    fun setHaSensorEnabled(enabled: Boolean) = settingsDelegate.setHaSensorEnabled(enabled)

    @JavascriptInterface
    fun setHaSensorMotionEnabled(enabled: Boolean) = settingsDelegate.setHaSensorMotionEnabled(enabled)

    @JavascriptInterface
    fun setHaSensorFaceEnabled(enabled: Boolean) = settingsDelegate.setHaSensorFaceEnabled(enabled)

    @JavascriptInterface
    fun isDeviceAdminActive(): Boolean = settingsDelegate.isDeviceAdminActive()

    @JavascriptInterface
    fun requestDeviceAdmin() = settingsDelegate.requestDeviceAdmin()

    // ============================================
    // Native RTSP Camera Playback (delegated to haliteDelegate)
    // ============================================

    @JavascriptInterface
    fun isNativeRtspSupported(): Boolean = haliteDelegate.isNativeRtspSupported()

    @JavascriptInterface
    fun startRtspStream(id: String, rtspUrl: String, x: Int, y: Int, width: Int, height: Int) =
        haliteDelegate.startRtspStream(id, rtspUrl, x, y, width, height)

    @JavascriptInterface
    fun stopRtspStream(id: String) = haliteDelegate.stopRtspStream(id)

    @JavascriptInterface
    fun updateRtspStreamPosition(id: String, x: Int, y: Int, width: Int, height: Int) =
        haliteDelegate.updateRtspStreamPosition(id, x, y, width, height)

    // ============================================================================
    // Timer Overlay Bridge Methods (delegated to JsBridgeTimerDelegate)
    // ============================================================================

    @JavascriptInterface
    fun onTimerCreated(timerJson: String) = timerDelegate.onTimerCreated(timerJson)

    @JavascriptInterface
    fun onTimerUpdated(timerJson: String) = timerDelegate.onTimerUpdated(timerJson)

    @JavascriptInterface
    fun onTimerCompleted(timerJson: String) = timerDelegate.onTimerCompleted(timerJson)

    @JavascriptInterface
    fun onTimerCancelled(timerId: String) = timerDelegate.onTimerCancelled(timerId)

    // ============================================================================
    // Music Player Overlay Bridge Methods (delegated to JsBridgeMusicDelegate)
    // ============================================================================

    /**
     * Update music player state from JavaScript.
     * Called when HA media_player entity state changes.
     * @param musicJson JSON with track info, playback state, etc.
     */
    @JavascriptInterface
    fun updateMusicPlayer(musicJson: String) = musicDelegate.updateMusicPlayer(musicJson)

    /**
     * Hide the music player from JavaScript.
     * Called when media_player goes to idle/off state.
     */
    @JavascriptInterface
    fun hideMusicPlayer() = musicDelegate.hideMusicPlayer()

    /**
     * Called from JavaScript when the configured music player entity is not found in HA states.
     */
    @JavascriptInterface
    fun onMusicPlayerEntityNotFound(entityId: String) = musicDelegate.onMusicPlayerEntityNotFound(entityId)

    /**
     * Called from JavaScript with recently played items from Music Assistant.
     */
    @JavascriptInterface
    fun updateRecentlyPlayed(json: String) = musicDelegate.updateRecentlyPlayed(json)

    /**
     * Called from JavaScript (HA iframe) with the result of a media players query.
     * Used by the shell-relay query path when HA is in an iframe.
     */
    @JavascriptInterface
    fun onMediaPlayersQueried(json: String) {
        com.dashieapp.Dashie.webview.injectors.MusicPlayerJsInjector.handleMediaPlayersQueryResult(json)
    }

    /**
     * Generic music command handler callable from JavaScript.
     * Used by voice commands to control music playback.
     *
     * @param command The command type: play_media, play, pause, next, previous, play_pause
     * @param paramsJson JSON string with command parameters (e.g., { "mediaId": "Taylor Swift" })
     */
    @JavascriptInterface
    fun sendMusicCommand(command: String, paramsJson: String) = musicDelegate.sendMusicCommand(command, paramsJson)

    /**
     * Is music playing right now? JSON `{source, found, playing}` — lets kiosk voice treat bare
     * "next"/"skip"/"pause" as music commands only while something plays (D-222).
     */
    @JavascriptInterface
    fun getMusicPlayState(): String = musicDelegate.getMusicPlayState()

    /**
     * Play media using Music Assistant's smart search.
     * Auto-detects whether query is artist, track, album, etc.
     *
     * @param query The search query (artist name, song title, etc.)
     * @param artist Optional artist filter to narrow search
     */
    @JavascriptInterface
    fun sendMusicPlayMedia(query: String, artist: String?) = musicDelegate.sendPlayMedia(query, artist)

    /**
     * Show music player with mock data for testing/development.
     * Call this to verify the music player UI renders correctly.
     */
    @JavascriptInterface
    fun showMockMusicPlayer() {
        Log.i(TAG, "🎵 showMockMusicPlayer called")
        musicDelegate.showMockPlayer()
    }
}
