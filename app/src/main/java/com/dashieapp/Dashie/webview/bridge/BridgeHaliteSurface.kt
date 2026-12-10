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
 * Halite: account, system, API, URL management, onboarding, Dash Menu, settings data, subscription, feature visibility.
 *
 * One link of the `DashieNative` surface chain — see [DashieJSBridgeBase] for why the bridge is a chain
 * and the rule that keeps it reachable. Methods only; state lives in the base.
 */
abstract class BridgeHaliteSurface(
    context: Context,
    webView: WebView,
    voiceAssistant: () -> VoiceAssistantCoordinator?,
    deviceControls: DeviceControlsCoordinator,
    halitePrefs: () -> HalitePreferences?,
    callbacks: DashieJSBridge.Callbacks,
    rtspPlayerManager: () -> RtspPlayerManager?
) : BridgeMediaSurface(context, webView, voiceAssistant, deviceControls, halitePrefs, callbacks, rtspPlayerManager) {

    // ============================================
    // Account Settings (delegated to haliteDelegate)
    // ============================================

    @JavascriptInterface
    fun showPinDialog() = haliteDelegate.showPinDialog()

    /** Theme overlay movers → native layer; true ONLY when queued (row 184 — see the delegate). */
    @JavascriptInterface
    fun setThemeOverlay(json: String): Boolean = themeOverlayDelegate.setThemeOverlay(json)

    @JavascriptInterface
    fun hasLockPin(): Boolean = halitePrefs()?.lock?.hasPinSet ?: false

    // ============================================
    // System Settings (delegated to haliteDelegate/deviceDelegate)
    // ============================================

    // ============================================
    // API Settings (delegated to haliteDelegate)
    // ============================================

    @JavascriptInterface
    fun getApiSettings(): String = haliteDelegate.getApiSettings()

    @JavascriptInterface
    fun setApiEnabled(enabled: Boolean) = haliteDelegate.setApiEnabled(enabled)

    @JavascriptInterface
    fun setApiPort(port: Int) = haliteDelegate.setApiPort(port)

    @JavascriptInterface
    fun setApiPassword(password: String) = haliteDelegate.setApiPassword(password)

    // ============================================
    // Halite URL Management (delegated to haliteDelegate)
    // ============================================

    @JavascriptInterface
    fun saveHaUrl(url: String) = haliteDelegate.saveHaUrl(url)

    @JavascriptInterface
    fun isAppLocked(): Boolean = haliteDelegate.isAppLocked()

    @JavascriptInterface
    fun showLockDialog() = callbacks.showLockDialog()

    @JavascriptInterface
    fun showPinRecoveryDialog() = callbacks.showPinRecoveryDialog()

    @JavascriptInterface
    fun dismissSystemOverlays() = callbacks.dismissSystemOverlays()

    /**
     * Refcounted fullscreen-mode entry: hide native overlays so the
     * WebView can take over the screen. Pair with [exitFullscreen].
     * See FullscreenModeManager and js/utils/fullscreen-mode.js.
     */
    @JavascriptInterface
    fun enterFullscreen(token: String) = callbacks.enterFullscreen(token)

    /** Pair with [enterFullscreen]. Last exit restores native overlays. */
    @JavascriptInterface
    fun exitFullscreen(token: String) = callbacks.exitFullscreen(token)

    /**
     * JS-driven page-unload signal — fires from a `pagehide` listener
     * before the new page begins loading. Use this to hide native
     * widgets / clear fullscreen tokens / neutralize the sidebar
     * backdrop instantly, instead of waiting for
     * WebViewClient.onPageStarted (which can lag noticeably on Fire TV
     * and older tablets, leaving stale widgets visible on the loading
     * screen).
     */
    @JavascriptInterface
    fun notifyPageUnloading() = callbacks.notifyPageUnloading()

    @JavascriptInterface
    fun closeSidebar() = callbacks.closeSidebar()

    @JavascriptInterface
    fun dismissNativeSidebar() = callbacks.dismissNativeSidebar()

    @JavascriptInterface
    fun revealNativeSidebar() = callbacks.revealNativeSidebar()

    @JavascriptInterface
    fun stopSidebarAutoHide() = callbacks.stopSidebarAutoHide()

    @JavascriptInterface
    fun openHamburgerPopout() = callbacks.openHamburgerPopout()

    @JavascriptInterface
    fun getSidebarHamburgerY(): Int = callbacks.getSidebarHamburgerY()

    @JavascriptInterface
    fun getControlCenterItemBounds(): String = callbacks.getControlCenterItemBounds()

    @JavascriptInterface
    fun setOverlayKeyboardFocus(captured: Boolean) = haliteDelegate.setOverlayKeyboardFocus(captured)

    @JavascriptInterface
    fun injectTouch(x: Float, y: Float) = haliteDelegate.injectTouch(x, y)

    // ============================================
    // Onboarding (delegated to haliteDelegate)
    // ============================================

    @JavascriptInterface
    fun isSetupComplete(): Boolean = haliteDelegate.isSetupComplete()

    @JavascriptInterface
    fun startNetworkScan() = haliteDelegate.startNetworkScan()

    @JavascriptInterface
    fun onOnboardingComplete() = haliteDelegate.onOnboardingComplete()

    @JavascriptInterface
    fun requestAllOnboardingPermissions() = haliteDelegate.requestAllOnboardingPermissions()

    @JavascriptInterface
    fun hasPendingLoginSuccess(): Boolean = haliteDelegate.hasPendingLoginSuccess()

    @JavascriptInterface
    fun clearPendingLoginSuccess() = haliteDelegate.clearPendingLoginSuccess()

    @JavascriptInterface
    fun hasStoredHaCredentials(): Boolean = haliteDelegate.hasStoredHaCredentials()

    @JavascriptInterface
    fun areOnboardingPermissionsGranted(): Boolean = haliteDelegate.areOnboardingPermissionsGranted()

    // ============================================
    // Dash Menu (delegated to callbacks)
    // ============================================

    @JavascriptInterface
    fun toggleMusicPlayer() = callbacks.onToggleMusicPlayer()

    /** AI `music` tool (now_playing | search | play) — the cascade lane's device
     *  fulfillment (music-tool.js). Synchronous JSON-in/JSON-out; see the delegate. */
    @JavascriptInterface
    fun musicToolQuery(argsJson: String): String = musicDelegate.musicToolQuery(argsJson)

    @JavascriptInterface
    fun isMusicPlayerVisible(): Boolean = callbacks.isMusicPlayerVisible()

    @JavascriptInterface
    fun isMusicPlayerEnabled(): Boolean = callbacks.isMusicPlayerEnabled()

    @JavascriptInterface
    fun getMusicSettings(): String {
        val prefs = halitePrefs()
        val conn = prefs?.connection
        return org.json.JSONObject().apply {
            put("enabled", conn?.musicPlayerEnabled ?: false)
            put("fullScreenOnPlay", conn?.musicPlayerFullScreenOnPlay ?: false)
            put("showWithScreensaver", conn?.musicPlayerShowWithScreensaver ?: false)
            put("entityId", conn?.musicPlayerEntityId ?: "")
            put("defaultEntityId", conn?.musicPlayerDefaultEntityId ?: "")
            put("recentEntityIds", org.json.JSONArray(
                conn?.getRecentMusicPlayers() ?: emptyList<String>()
            ))
        }.toString()
    }

    @JavascriptInterface
    fun setMusicPlayerEnabled(enabled: Boolean) {
        halitePrefs()?.connection?.musicPlayerEnabled = enabled
        callbacks.onMusicPlayerEnabledChanged(enabled)
    }

    @JavascriptInterface
    fun setMusicPlayerFullScreenOnPlay(enabled: Boolean) {
        halitePrefs()?.connection?.musicPlayerFullScreenOnPlay = enabled
    }

    @JavascriptInterface
    fun setMusicPlayerShowWithScreensaver(enabled: Boolean) {
        halitePrefs()?.connection?.musicPlayerShowWithScreensaver = enabled
        callbacks.onMusicPlayerShowWithScreensaverChanged(enabled)
    }

    @JavascriptInterface
    fun setMusicPlayerEntity(entityId: String) {
        halitePrefs()?.connection?.musicPlayerEntityId = entityId
        halitePrefs()?.connection?.addRecentMusicPlayer(entityId)
        // Dispatch switch event so injected music JS uses the new entity
        musicDelegate.sendSwitchEntity(entityId)
        callbacks.onMusicPlayerEntityChanged(entityId)
    }

    @JavascriptInterface
    fun setMusicPlayerEntityWithName(entityId: String, displayName: String) {
        halitePrefs()?.connection?.setMusicPlayerEntityAndName(entityId, displayName)
        musicDelegate.sendSwitchEntity(entityId)
        callbacks.onMusicPlayerEntityChanged(entityId)
    }

    @JavascriptInterface
    fun setDefaultMusicPlayerEntity(entityId: String) {
        val conn = halitePrefs()?.connection
        conn?.musicPlayerDefaultEntityId = entityId
        conn?.musicPlayerEntityId = entityId
        conn?.addRecentMusicPlayer(entityId)
        // Dispatch switch event so injected music JS uses the new entity
        musicDelegate.sendSwitchEntity(entityId)
    }

    @JavascriptInterface
    fun setDefaultMusicPlayerEntityWithName(entityId: String, displayName: String) {
        val conn = halitePrefs()?.connection ?: return
        conn.musicPlayerDefaultEntityId = entityId
        conn.setMusicPlayerEntityAndName(entityId, displayName)
        musicDelegate.sendSwitchEntity(entityId)
    }

    @JavascriptInterface
    fun setMusicPlayerDisplayName(displayName: String) {
        halitePrefs()?.connection?.musicPlayerDisplayName = displayName
    }

    @JavascriptInterface
    fun openSettings() = callbacks.onOpenSettings()

    @JavascriptInterface
    fun openSettingsPage(pageId: String) = callbacks.onOpenSettingsPage(pageId)

    /**
     * May JS pass this sub-screen id to [openSettingsPage]? `openSettingsPage` returns nothing JS can read, so an old
     * APK that does not know an id is indistinguishable from one that opened it — JS asks first, and an APK without
     * THIS method is itself the "no" (`js/shared/sports/open-team-settings.js`; contract row 181). Pure, no state.
     */
    @JavascriptInterface
    fun canOpenSettingsSubScreen(id: String): Boolean =
        com.dashieapp.Dashie.halite.settings.SettingsSubScreenLinks.canOpen(id)

    /**
     * The Parents tile on a kid tablet (KS 10-13): asks the household PIN HERE, then opens the parent page (Reload,
     * Exit, who uses it, the kid lock, Device settings). Its presence is ALSO the page's signal that ↻ and × have moved
     * off My stuff (js/shared/kid-tablet/kid-menu-head-actions.js kidParentPageAvailable) - an older app keeps them.
     */
    @JavascriptInterface
    fun openKidTabletParent() = callbacks.onOpenKidTabletParent()

    @JavascriptInterface
    fun openControlCenter() = callbacks.onOpenControlCenter()

    @JavascriptInterface
    fun openDrawer() = callbacks.onOpenDrawer()

    @JavascriptInterface
    fun setDashBarPinned(pinned: Boolean) {
        halitePrefs()?.display?.dashMenuPinned = pinned
        webView.post { callbacks.onDashBarPinChanged(pinned) }
    }

    @JavascriptInterface
    fun isDashBarPinned(): Boolean {
        // If the visibility gate has hidden the sidebar (auth-suppressed,
        // disabled, etc), report not-pinned so JS doesn't shift the layout.
        nativeSidebarProvider?.invoke()?.let { sidebar ->
            return sidebar.occupiesLayoutSpace() // the EFFECTIVE pin (a kid tablet is always pinned) && visible
        }
        return halitePrefs()?.display?.dashMenuPinned ?: true
    }

    @JavascriptInterface
    fun hasNativeSidebar(): Boolean = true

    /**
     * Current effective native-sidebar width in physical pixels (respects
     * device-class boost from SidebarScaling). Returns 0 when the sidebar
     * is not pinned, so JS callers can use the result directly as an
     * offset without having to check isDashBarPinned() separately.
     *
     * Used by js/core/native-sidebar-layout.js to offset the layout
     * canvas to the right of the native sidebar strip.
     */
    @JavascriptInterface
    fun getDashBarWidthPx(): Int {
        val prefs = halitePrefs() ?: return 0
        if (nativeSidebarProvider?.invoke() == null && !prefs.display.dashMenuPinned) return 0 // else: the effective pin, below
        // Sidebar is gated off (auth, enabled, etc) — return 0 so JS layout
        // canvas doesn't reserve space for a hidden sidebar.
        nativeSidebarProvider?.invoke()?.let { sidebar ->
            if (!sidebar.occupiesLayoutSpace()) return 0
        }
        val ctx = webView.context
        val boost = com.dashieapp.Dashie.sidebar.SidebarScaling.computeDeviceBoost(ctx)
        val dp = com.dashieapp.Dashie.sidebar.NativeSidebarController.SIDEBAR_WIDTH_DP * boost
        return (dp * ctx.resources.displayMetrics.density).toInt()
    }

    /**
     * Called by JS when the enabled dashboard views change (on init and settings change).
     * @param viewsJson JSON array of enabled view IDs, e.g. ["calendar","chores","rewards"]
     */
    @JavascriptInterface
    fun setEnabledViews(viewsJson: String) {
        try {
            val arr = org.json.JSONArray(viewsJson)
            val viewIds = (0 until arr.length()).map { arr.getString(it) }
            webView.post { callbacks.onSetEnabledViews(viewIds) }
        } catch (e: Exception) {
            android.util.Log.w("DashieJSBridge", "setEnabledViews: invalid JSON: $viewsJson")
        }
    }

    @JavascriptInterface
    fun setActiveView(viewId: String) {
        webView.post { callbacks.onSetActiveView(viewId) }
    }

    /** Push theme colors from the webapp to the native sidebar. */
    @JavascriptInterface
    fun setSidebarThemeColors(colorsJson: String) {
        webView.post { callbacks.onSetSidebarAccentColor(colorsJson) }
    }

    /** Header theme entry → Event Theme chooser below it (rows 132, 133; anchor = EventThemeAnchor). Version 2 also opens with no teams. */
    @JavascriptInterface fun openEventThemeChooser(anchorJson: String) { webView.post { callbacks.onOpenEventThemeChooser(anchorJson) } }
    @JavascriptInterface fun getEventThemeChooserVersion(): Int = com.dashieapp.Dashie.sidebar.EventThemeHeaderChooser.VERSION

    @JavascriptInterface
    fun reloadDashboard() {
        webView.post { callbacks.onReloadDashboard() }
    }

    @JavascriptInterface
    fun onFamilyMembersLoaded(json: String) = settingsDataDelegate.onFamilyMembersLoaded(json)

    @JavascriptInterface
    fun onKidCalendarEligibility(requestId: String, json: String) = settingsDataDelegate.onKidCalendarEligibility(requestId, json)

    @JavascriptInterface
    fun onDeviceModeLoaded(json: String) = settingsDataDelegate.onDeviceModeLoaded(json)

    @JavascriptInterface
    fun onHouseholdPinChanged(ok: Boolean, reason: String) = settingsDataDelegate.onHouseholdPinChanged(ok, reason)

    @JavascriptInterface
    fun onFamilyMemberSaved(json: String) = settingsDataDelegate.onFamilyMemberSaved(json)

    @JavascriptInterface
    fun onFamilyMemberDeleted(memberId: String) = settingsDataDelegate.onFamilyMemberDeleted(memberId)

    @JavascriptInterface
    fun onFamilyError(message: String) = settingsDataDelegate.onFamilyError(message)

    @JavascriptInterface
    fun onFamilyNameLoaded(name: String) = settingsDataDelegate.onFamilyNameLoaded(name)

    @JavascriptInterface
    fun onChoresParticipantsLoaded(json: String) = settingsDataDelegate.onChoresParticipantsLoaded(json)

    @JavascriptInterface
    fun onCalendarDataLoaded(json: String) = settingsDataDelegate.onCalendarDataLoaded(json)

    @JavascriptInterface
    fun onCalendarMetadataLoaded(json: String) = settingsDataDelegate.onCalendarMetadataLoaded(json)

    @JavascriptInterface
    fun onCalendarAssignmentDataLoaded(json: String) = settingsDataDelegate.onCalendarAssignmentDataLoaded(json)

    @JavascriptInterface
    fun onCalendarToggled() = settingsDataDelegate.onCalendarToggled()

    @JavascriptInterface
    fun onCalendarError(message: String) = settingsDataDelegate.onCalendarError(message)

    @JavascriptInterface
    fun onCalendarImportSuccess(message: String) = settingsDataDelegate.onCalendarImportSuccess(message)

    @JavascriptInterface
    fun onPersonalitiesLoaded(json: String) = settingsDataDelegate.onPersonalitiesLoaded(json)

    @JavascriptInterface
    fun onPersonalitiesError(message: String) = settingsDataDelegate.onPersonalitiesError(message)

    @JavascriptInterface
    fun syncSubscriptionState(json: String) = subscriptionDelegate.syncSubscriptionState(json)

    // `showTrialConfirmation(days)` REMOVED (John via PC, 2026-09-13): trial welcome moved to the web wizard; old bundles feature-detect it.

    @JavascriptInterface
    fun showAccountAlreadyExistsNotice() = subscriptionDelegate.showAccountAlreadyExistsNotice()

    @JavascriptInterface
    fun getAndroidId(): String = subscriptionDelegate.getAndroidId()
    @JavascriptInterface
    fun getStableDeviceId(): String = subscriptionDelegate.getStableDeviceId()  // D-202 anchor: on the delegate since 05-27, NO passthrough until 2026-10-02 → JS read undefined

    @JavascriptInterface
    fun syncFeatureVisibility(json: String) = featureVisibilityDelegate.syncFeatureVisibility(json)
}
