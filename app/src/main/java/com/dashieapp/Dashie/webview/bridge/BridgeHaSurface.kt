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
 * Home Assistant: iframe URL tracking, settings blob, API proxy, iframe health, login, UI display.
 *
 * One link of the `DashieNative` surface chain — see [DashieJSBridgeBase] for why the bridge is a chain
 * and the rule that keeps it reachable. Methods only; state lives in the base.
 */
abstract class BridgeHaSurface(
    context: Context,
    webView: WebView,
    voiceAssistant: () -> VoiceAssistantCoordinator?,
    deviceControls: DeviceControlsCoordinator,
    halitePrefs: () -> HalitePreferences?,
    callbacks: DashieJSBridge.Callbacks,
    rtspPlayerManager: () -> RtspPlayerManager?
) : BridgeHaliteSurface(context, webView, voiceAssistant, deviceControls, halitePrefs, callbacks, rtspPlayerManager) {

    // ============================================
    // HA Iframe URL Tracking (for crash/OOM recovery)
    // ============================================

    /**
     * Called by kiosk-shell.js whenever the HA iframe navigates to a new URL.
     * Persists the URL so crash recovery can restore the correct dashboard tab,
     * and notifies the API service so currentPage reflects the HA iframe URL.
     */
    @JavascriptInterface
    fun onHaUrlChanged(url: String) {
        halitePrefs()?.performance?.lastHaIframeUrl = url
        callbacks.onHaUrlChanged(url)
    }

    /**
     * Called by kiosk-shell.js when the HA iframe finishes loading (and passes
     * the not-an-error-page check). Drives event-based injection of the
     * post-HA-load scripts (WS monitor, telemetry, music) instead of a blind
     * postDelayed timer that raced the iframe load.
     */
    @JavascriptInterface
    fun onHaIframeLoaded() {
        callbacks.onHaIframeLoaded()
    }

    /**
     * Set an ingress_session cookie via CookieManager (app-level, not partitioned).
     * Called by kiosk-shell.js which receives the cookie from the HA iframe via postMessage.
     * Fixes ingress 401s caused by cross-origin iframe cookie partitioning in newer WebView.
     */
    @JavascriptInterface
    fun setIngressCookie(origin: String, cookie: String) = haDelegate.setIngressCookie(origin, cookie)

    // ============================================
    // Home Assistant cloud-restorable settings blob (delegated to JsBridgeHaDelegate)
    // Round-trips through user_devices.settings.home_assistant via the JS unified
    // push helper (SETTINGS_KEY_MAP _native shape: 'json'). Restores HA core,
    // device API, camera/RTSP, video feeds, power, and alert prefs after a
    // storage wipe. Tokens/credentials/per-device hardware are excluded.
    // ============================================

    @JavascriptInterface
    fun getHomeAssistantSettings(): String = haDelegate.getHomeAssistantSettings()

    @JavascriptInterface
    fun setHomeAssistantSettings(json: String) = haDelegate.setHomeAssistantSettings(json)

    // ============================================
    // Home Assistant API Proxy (delegated to JsBridgeHaDelegate)
    // ============================================

    // ============================================
    // HA iframe health (kiosk-shell.js → DashboardHealthCoordinator)
    // ============================================

    /** JS detected the HA dashboard iframe is on an error page (404/5xx/blank). */
    @JavascriptInterface
    fun onHaIframeError(url: String) = haDelegate.reportHaIframeError(url)

    /** JS confirmed the HA dashboard iframe loaded healthy. */
    @JavascriptInterface
    fun onHaIframeHealthy() = haDelegate.reportHaIframeHealthy()

    @JavascriptInterface
    fun isHAProxyAvailable(): Boolean = haDelegate.isHAProxyAvailable()

    @JavascriptInterface
    fun callHAProxy(requestId: String, url: String, token: String, method: String, body: String?) =
        haDelegate.callHAProxy(requestId, url, token, method, body)

    // ============================================
    // Home Assistant Login (delegated to JsBridgeHaDelegate)
    // ============================================

    @JavascriptInterface
    fun openHaLogin(haUrl: String) = haDelegate.openHaLogin(haUrl)

    /**
     * Generic sink for short auth-related diagnostic messages from JS.
     * Routes to PersistentLog with the AUTH category so we get a single
     * cross-process audit trail without piping every stage through a
     * dedicated callback.
     */
    @JavascriptInterface
    fun logAuthEvent(stage: String, detail: String) {
        com.dashieapp.Dashie.halite.diagnostics.PersistentLog.info(
            "AUTH", "JS:$stage $detail"
        )
    }

    @JavascriptInterface
    fun getHaToken(): String = haDelegate.getHaToken()

    @JavascriptInterface
    fun getHaBaseUrl(): String = haDelegate.getHaBaseUrl()

    @JavascriptInterface
    fun hasHaToken(): Boolean = haDelegate.hasHaToken()

    // ============================================
    // Home Assistant UI Display Settings (delegated to JsBridgeHaDelegate)
    // ============================================

    @JavascriptInterface
    fun getHaHideSidebar(): Boolean = haDelegate.getHaHideSidebar()

    @JavascriptInterface
    fun setHaHideSidebar(hide: Boolean) = haDelegate.setHaHideSidebar(hide)

    @JavascriptInterface
    fun getHaHideTabs(): Boolean = haDelegate.getHaHideTabs()

    @JavascriptInterface
    fun setHaHideTabs(hide: Boolean) = haDelegate.setHaHideTabs(hide)

    @JavascriptInterface
    fun getHaHideSearch(): Boolean = haDelegate.getHaHideSearch()

    @JavascriptInterface
    fun setHaHideSearch(hide: Boolean) = haDelegate.setHaHideSearch(hide)

    @JavascriptInterface
    fun getHaHideAssistant(): Boolean = haDelegate.getHaHideAssistant()

    @JavascriptInterface
    fun setHaHideAssistant(hide: Boolean) = haDelegate.setHaHideAssistant(hide)

    @JavascriptInterface
    fun getHaDisplayPrefs(): String = haDelegate.getHaDisplayPrefs()

    @JavascriptInterface
    fun getHaConnectionSettings(): String = haDelegate.getHaConnectionSettings()

    @JavascriptInterface
    fun setHaBaseUrl(url: String) = haDelegate.setHaBaseUrl(url)

    @JavascriptInterface
    fun setHaDashboard(dashboard: String) = haDelegate.setHaDashboard(dashboard)

    @JavascriptInterface
    fun setHaAutoBuild(autoBuild: Boolean) = haDelegate.setHaAutoBuild(autoBuild)

    // Smart Home widget (HC 10-14): mode = replace_ha | own_button | off; the two HA calls reply via
    // window.__dashieHomeReply. Decisions and gates live in the delegate / TabletHa, never here.
    @JavascriptInterface fun smartHomeWidgetMode(): String = smartHomeDelegate.smartHomeWidgetMode()

    // HC 11-11: the widget's refresh loop pauses behind the native screensaver. New method: compat-safe both ways.
    @JavascriptInterface fun smartHomeScreensaverActive(): Boolean = smartHomeDelegate.smartHomeScreensaverActive()

    @JavascriptInterface fun haInventory(requestId: String) = smartHomeDelegate.haInventory(requestId)

    @JavascriptInterface fun haPerform(requestId: String, argsJson: String) = smartHomeDelegate.haPerform(requestId, argsJson)

    // TP-Link on a tablet (HC 10-26): the plugin's `perform` args/replies; replies via window.__dashieHomeReply. Adding a
    // method is compat-safe (old JS never calls it); the JS route that does is held until after the Kids cut (O).
    @JavascriptInterface fun tplinkPerform(requestId: String, argsJson: String) = smartHomeDelegate.tplinkPerform(requestId, argsJson)

    // Camera relay (HC 10-15; contract row 215): the page forwards each relay:<owner> message unopened, beats while a
    // session is up, and reports when its channel goes. Replies come back through window.__dashieRelay.send.
    @JavascriptInterface fun relayMessage(message: String) = relayDelegate.relayMessage(message)
    @JavascriptInterface fun relayHeartbeat() = relayDelegate.relayHeartbeat()
    @JavascriptInterface fun relaySignallingLost(reason: String) = relayDelegate.relaySignallingLost(reason)

    // ============================================
    // Dashie Kids refresh credential (U 11-09) — JsBridgeKidsRefreshDelegate. JS: kids-refresh-credential.js, which
    // feature-detects all three, so an older APK keeps the 72h session with a DROP line.
    // ============================================

    private val kidsRefreshDelegate by lazy { com.dashieapp.Dashie.webview.delegates.JsBridgeKidsRefreshDelegate(context) }

    /** "" when none, else {"token","deviceId"} JSON. */
    @JavascriptInterface
    fun getKidsRefreshCredential(): String = kidsRefreshDelegate.get()

    @JavascriptInterface
    fun setKidsRefreshCredential(token: String?, deviceId: String?): Boolean = kidsRefreshDelegate.set(token, deviceId)

    @JavascriptInterface
    fun clearKidsRefreshCredential() = kidsRefreshDelegate.clear()
}
