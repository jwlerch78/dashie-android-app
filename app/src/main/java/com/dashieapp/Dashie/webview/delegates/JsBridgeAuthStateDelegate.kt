package com.dashieapp.Dashie.webview.delegates

import android.util.Log
import android.webkit.JavascriptInterface

/**
 * JS bridge delegate for native UI mode signaling.
 *
 * JS reports the current UI mode via [setUiMode] so the visibility gate
 * can show / hide all native surfaces in lockstep:
 *   - "off"   — login / welcome / sign-up screens (everything hidden)
 *   - "kiosk" — HA-only dashboard (kiosk-relevant surfaces visible)
 *   - "full"  — authenticated Dashie dashboard (everything visible)
 *
 * Account-removal overlays (rotator settings menu tied to a calendar
 * account, future "account disabled" badges) are dismissed via the
 * separate [dismissContextualOverlays] one-shot.
 *
 * Auth-flow suppression for OAuth modals stays as separate calls so
 * the visibility gate's modal-suppression token system handles them
 * orthogonally to mode.
 */
class JsBridgeAuthStateDelegate {

    companion object {
        private const val TAG = "JsBridgeUiMode"
    }

    /** Receives the raw mode string ("off"/"kiosk"/"full"). */
    var onUiModeChanged: ((String) -> Unit)? = null
    /** Receives the raw shell-role string ("owner"/"parent"/"family-member"/"kid").
     *  JS pushes it whenever the acting profile changes — a kid-tablet profile switch
     *  is what returns the parent menu, so this must arrive on every change, not once
     *  at boot. Held in memory only; see ShellRoleGate for why it is not a pref. */
    var onShellRoleChanged: ((String) -> Unit)? = null
    /** JS reports whether THIS DEVICE is a kid tablet (device fact, not a role). */
    var onDeviceKidTabletChanged: ((Boolean) -> Unit)? = null
    /** The acting person for the kid sidebar's avatar, as JSON (contract row 190). */
    var onKidSidebarPersonChanged: ((String) -> Unit)? = null
    /** R5: the weather under the kid sidebar's clock (DashieNative.setKidSidebarWeather). */
    var onKidSidebarWeatherChanged: ((String) -> Unit)? = null
    var onDismissContextualOverlays: ((provider: String, email: String) -> Unit)? = null
    var onAuthFlowStarted: (() -> Unit)? = null
    var onAuthFlowEnded: (() -> Unit)? = null
    /** JS modal shown / dismissed — Kotlin dims registered native widgets
     *  (photos, rotator, etc) to match the modal backdrop. Ref-counted
     *  inside NativeWidgetVisibilityGate so stacked modals don't undim
     *  too early. Called from DashieModal.show()/hide() and any other JS
     *  modal that wants its backdrop to "cover" native widgets above the
     *  WebView in z-order. */
    var onSetNativeWidgetsDimmed: ((Boolean) -> Unit)? = null
    /** Fired when JS has just persisted a fresh Supabase JWT to localStorage.
     *  Wiring re-runs SupabaseTokenExtractor.extractAndCache so background
     *  Kotlin services (photo widget, edge calls) see the new token without
     *  waiting for the next page-load extraction race to resolve. */
    var onSupabaseJwtSaved: (() -> Unit)? = null

    /**
     * JS reports which role is acting in the web shell so native menus can restrict
     * themselves on a kid tablet. An old webapp never calls this and the role stays
     * UNKNOWN, which reads as "not a kid" — the compatible direction (see
     * ShellRoleGate's fail-open note).
     */
    @JavascriptInterface
    fun setShellRole(role: String) {
        Log.i(TAG, "setShellRole: $role")
        onShellRoleChanged?.invoke(role)
    }

    /**
     * JS reports whether THIS DEVICE is a kid tablet (`display.kidsMode`), for device-keyed native
     * chrome. Deliberately separate from [setShellRole]: that says who is acting, this says what the
     * device is, and it stays true while a grown-up acts. An old webapp never calls it, so it stays
     * false (family-dashboard chrome), which is the compatible direction.
     */
    @JavascriptInterface
    fun setDeviceIsKidTablet(isKidTablet: Boolean) {
        Log.i(TAG, "setDeviceIsKidTablet: $isKidTablet")
        onDeviceKidTabletChanged?.invoke(isKidTablet)
    }

    /**
     * Who is acting on a kid tablet, for the sidebar's avatar: `{name, initial, color, ink}` from
     * js/shared/kid-tablet/kid-sidebar-person.js (contract row 190). An empty person restores the generic icon.
     * Sent at kid boot and on every profile change: a kid-to-kid switch keeps the role "kid", so [setShellRole]
     * alone never reached the avatar. An old webapp never calls it and the generic icon stays.
     */
    @JavascriptInterface
    fun setKidSidebarPerson(json: String) {
        Log.i(TAG, "setKidSidebarPerson: ${json.take(120)}")
        val cb = onKidSidebarPersonChanged
        if (cb == null) {
            Log.w(TAG, "DROP: KIDSIDEBAR setKidSidebarPerson arrived with no sidebar wired")
            return
        }
        cb(json)
    }

    /**
     * CAPABILITY: this APK carries the native kid-tablet DASHBOARD chrome (My stuff + person switcher,
     * KidSidebarChrome; the Control Center exception for a kid-tablet dashboard). JS boots a kid tablet
     * into the dashboard shell only when this answers true (kids-mode.js resolveUsesMobileShell, the 6.1
     * flip); an APK without it keeps the phone shell, so a pinned kid is never stranded with no switcher.
     * 🔴 A dedicated method on purpose: setDeviceIsKidTablet shipped earlier (65ce171a) than the chrome
     * (28e0a458), and an APK built from 7cbb9662 has one and not the other. Always true; remove only
     * together with the JS flip. Contract row 156; lint:device-mode-scope leg 11.
     */
    @JavascriptInterface
    fun supportsKidDashboard(): Boolean = true

    /**
     * Is the kid FAST LAYER (a second WebView over this dashboard) showing? The dashboard's kid-tablet-boot.js
     * asks once, and when true it skips its own "who's using Dashie?" step and waits for
     * `window.dashieKidTablet.takeOver(state)` (KidFastLayer.handOver). Answered by KidBootCoordinator; no
     * coordinator (or an old webapp that never asks) is false, which is today's boot.
     */
    var kidLayerActiveProvider: (() -> Boolean)? = null

    @JavascriptInterface
    fun kidLayerActive(): Boolean = kidLayerActiveProvider?.invoke() ?: false

    @JavascriptInterface
    fun setUiMode(mode: String) {
        Log.i(TAG, "setUiMode: $mode")
        com.dashieapp.Dashie.halite.diagnostics.BootPerf.mark("js->kotlin setUiMode($mode)")
        onUiModeChanged?.invoke(mode)
    }

    /** Called when a calendar account is removed. Kotlin dismisses any open
     *  contextual overlay tied to that account (rotator settings menu, etc).
     *  Provider + email allow per-account filtering for future overlays;
     *  current implementation is conservative (dismiss any open contextual
     *  overlay regardless of binding). */
    @JavascriptInterface
    fun dismissContextualOverlays(provider: String, email: String) {
        Log.i(TAG, "dismissContextualOverlays: provider=$provider email=$email")
        onDismissContextualOverlays?.invoke(provider, email)
    }

    @JavascriptInterface
    fun notifyAuthFlowStarted() {
        Log.i(TAG, "notifyAuthFlowStarted")
        onAuthFlowStarted?.invoke()
    }

    @JavascriptInterface
    fun notifyAuthFlowEnded() {
        Log.i(TAG, "notifyAuthFlowEnded")
        onAuthFlowEnded?.invoke()
    }

    /** Called from DashieModal.show()/hide() (and any other JS modal that
     *  paints a backdrop) so Kotlin can apply matching alpha to native
     *  widgets that sit above the WebView in z-order. Without this the
     *  WebView's CSS backdrop dims the dashboard but leaves photos /
     *  rotator widgets at full brightness, breaking the modal focus cue. */
    @JavascriptInterface
    fun setNativeWidgetsDimmed(dimmed: Boolean) {
        Log.i(TAG, "setNativeWidgetsDimmed($dimmed)")
        onSetNativeWidgetsDimmed?.invoke(dimmed)
    }

    /** JS calls this from EdgeClient._saveJWTToStorage right after writing
     *  the Supabase JWT to localStorage. Without this, background Kotlin
     *  services that need the JWT (e.g. SupabasePhotoSource) only see it
     *  on the next dashboard onPageFinished — which often fires BEFORE
     *  edge-client persists the token, so the first session shows
     *  "Not signed in" until the next reload. */
    @JavascriptInterface
    fun notifySupabaseJwtSaved() {
        Log.i(TAG, "notifySupabaseJwtSaved")
        onSupabaseJwtSaved?.invoke()
    }

    /** R5 (John 10-11): the weather the web shows, for the kid sidebar's clock (contract row "KID SIDEBAR WEATHER"). */
    @JavascriptInterface
    fun setKidSidebarWeather(json: String) {
        val cb = onKidSidebarWeatherChanged
        if (cb == null) {
            Log.w(TAG, "DROP: KIDSIDEBAR setKidSidebarWeather arrived with no sidebar wired")
            return
        }
        cb(json)
    }
}
