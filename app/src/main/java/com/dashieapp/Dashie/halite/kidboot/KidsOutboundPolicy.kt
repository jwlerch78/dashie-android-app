package com.dashieapp.Dashie.halite.kidboot

import com.dashieapp.Dashie.halite.lock.PinState
import java.net.URI

/**
 * D-441 (KS structure KS-STRUCTURE-d441-b10-kids-outbound-gate-and-deletion-20261023.md, O approved 10-23): the ONE
 * decision on where the Dashie Kids MAIN WebView may go. Measured on the Fire (vc457, 10-23): a `target=_blank` link went
 * through onCreateWindow to the "Open with" chooser, and a scripted `location.href` loaded the external page INSIDE the
 * Kids WebView. Consulted at THREE points, so they cannot disagree:
 *  1. DashieWebChromeClient.onCreateWindow (page-initiated new windows),
 *  2. DashieWebViewClient.shouldOverrideUrlLoading (page-initiated navigation),
 *  3. DashieWebView.loadUrl / loadDataWithBaseURL / postUrl (D-512: NATIVE loads, which neither hook sees).
 * 🔴 This said "Dashie Kids never lets a child out of the app ungated" while only 1 and 2 existed, and on vc474 (10-25) a
 * VIEW intent loaded https://example.com in the Kids WebView through a native loadUrl after one un-PINned confirm
 * (MainUrlHandler.handleIncomingUrlIntent). D-512 added 3 and [refusesIncomingUrl].
 * NOT COVERED (D-514): the OTHER WebViews (UrlScreensaverController, PhotoExplorerOverlay, the HA/MA/Immich login
 * activities, KidFastLayer). They are parent-Settings surfaces behind the PIN, and this object is not consulted there.
 *
 * The only way out is [com.dashieapp.Dashie.webview.delegates.JsBridgeKidPinDelegate.openExternal]: the parent PIN,
 * asked every time (O 10-23: KidPinGate keeps no grant, so "already behind a PIN" has no representation to reuse, and a
 * second ask is attributable in the KIDPIN log), then the system browser.
 */
object KidsOutboundPolicy {
    enum class Decision { ALLOW, REFUSE }

    /** What openExternal does for each PIN state. */
    enum class Outbound { ASK, DENY_NO_PIN, DENY_NOT_RECEIVED }

    /**
     * John 10-23 (in U's session, U holds the words): an outbound link with NO PIN set is BLOCKED, with a prompt to set
     * one. Asked in an iPad framing; closed is the default here too (O). If Android should ever differ, this is the line.
     */
    val NO_PIN_OUTBOUND = Outbound.DENY_NO_PIN

    /** U's iOS string, verbatim, so the two platforms say the same thing. */
    const val NO_PIN_PROMPT = "A parent PIN is needed — set one in Dashie on your phone."

    /** Schemes that never leave the WebView (blank frames, inline data, script URLs), so nothing to gate. */
    private val IN_PLACE_SCHEMES = setOf("about", "data", "blob", "javascript")

    /**
     * @param url the navigation target
     * @param appHost the Kids page's own host (BuildConfig.DASHIE_URL's host)
     * @param kidsApp BuildConfig.KIDS_APP - a compile-time constant, so a family build never reaches the REFUSE branch
     */
    fun decide(url: String?, appHost: String?, kidsApp: Boolean): Decision {
        if (!kidsApp || url.isNullOrBlank()) return Decision.ALLOW
        val uri = try { URI(url.trim()) } catch (_: Exception) { return Decision.REFUSE }   // unparseable: never leave
        val scheme = uri.scheme?.lowercase() ?: return Decision.ALLOW                         // relative: same page/origin
        if (scheme in IN_PLACE_SCHEMES) return Decision.ALLOW
        if (scheme != "http" && scheme != "https") return Decision.REFUSE                     // tel:, intent:, market:, …
        val host = uri.host?.lowercase() ?: return Decision.REFUSE
        return if (appHost != null && host == appHost.lowercase()) Decision.ALLOW else Decision.REFUSE
    }

    /**
     * D-512 (d): a URL handed to the app from outside (a VIEW intent from any app, or `dashie://open?url=`) never loads in
     * Dashie Kids: no confirm, no load. It stays even with the Kids manifests declaring no such filter, because an
     * explicit-component intent bypasses filters. [kidsApp] is BuildConfig.KIDS_APP, so the family app keeps its chooser
     * feature unchanged.
     */
    fun refusesIncomingUrl(kidsApp: Boolean): Boolean = kidsApp

    /**
     * D-512 (e): the guarded Back forward answered 'no-handler', so the page is not a Dashie Kids page. Kids returns to
     * the kid entry. [jsResult] is evaluateJavascript's JSON-quoted string ("\"no-handler\""), or null.
     */
    fun backNeedsKidEntry(kidsApp: Boolean, jsResult: String?): Boolean = kidsApp && jsResult?.contains("no-handler") == true

    /**
     * B10: the account-deletion page (the Console's Account page, "Delete Account"). ONE answer for Kotlin; the JS twin
     * is js/kid-app/kid-account-links.js (pinned together). ⚠️ PENDING DP's check (D11) that `#account` survives the
     * Console sign-in - if it does not, this changes to the direct link DP lands.
     */
    fun deleteAccountUrl(dashieUrl: String): String = dashieUrl.trim().trimEnd('/') + DELETE_ACCOUNT_PATH
    const val DELETE_ACCOUNT_PATH = "/console#account"

    /** The host of [dashieUrl] (BuildConfig.DASHIE_URL), or null if it has none. */
    fun appHostOf(dashieUrl: String): String? = try { URI(dashieUrl.trim()).host } catch (_: Exception) { null }

    /** openExternal's rule for a PIN state. SET always asks: there is no grant to reuse. */
    fun outboundFor(state: PinState): Outbound = when (state) {
        PinState.SET -> Outbound.ASK
        PinState.NONE -> NO_PIN_OUTBOUND
        PinState.NOT_RECEIVED -> Outbound.DENY_NOT_RECEIVED
    }

    /** Only an https page may be opened outside the app (no intent:, file:, javascript: smuggled through openExternal). */
    fun openableExternally(url: String?): Boolean = try {
        val u = URI(url?.trim() ?: return false)
        u.scheme?.lowercase() == "https" && !u.host.isNullOrBlank()
    } catch (_: Exception) { false }
}
