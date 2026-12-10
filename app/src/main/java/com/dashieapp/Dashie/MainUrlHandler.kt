package com.dashieapp.Dashie

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.dashieapp.Dashie.billing.PaymentUrlPolicy
import com.dashieapp.Dashie.halite.DashboardTelemetryBridge
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.HaliteScreenController
import com.dashieapp.Dashie.halite.diagnostics.DiagnosticBuffer
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.sidebar.dialogs.StyledConfirmDialog
import com.dashieapp.Dashie.edition.brandName

/**
 * Load the kiosk shell page at the HA origin for same-origin iframe access.
 * Reads the HTML from APK assets and loads via loadDataWithBaseURL so the
 * shell content always comes from the APK — shouldInterceptRequest is NOT
 * reliably called for the initial loadUrl() on all devices/restarts.
 * Sub-resources (CSS, JS bundles) still use shouldInterceptRequest via
 * KioskCssInjector, which works reliably for sub-resource requests.
 */
fun WebView.loadShellFromAssets(shellBaseUrl: String) {
    Log.i("MainUrlHandler", "📦 Loading shell from assets at HA origin: $shellBaseUrl")
    try {
        var html = context.assets.open("webapp/kiosk-shell.html")
            .bufferedReader().use { it.readText() }
        // Replace the HTTP virtual URL base href with the HA origin to avoid
        // mixed content blocking when the shell is loaded at an HTTPS proxy URL.
        // Uses /_dashie/ prefix so shouldInterceptRequest can distinguish overlay
        // asset requests from real HA paths.
        val shellOrigin = shellBaseUrl.substringBeforeLast("/kiosk-shell.html")
        html = html.replace(
            "http://dashie-kiosk-overlay.local:8099/",
            "${shellOrigin.trimEnd('/')}/_dashie/"
        )
        loadDataWithBaseURL(shellBaseUrl, html, "text/html", "UTF-8", shellBaseUrl)
    } catch (e: Exception) {
        Log.e("MainUrlHandler", "📦 Failed to load shell from assets, falling back to loadUrl: ${e.message}")
        loadUrl(shellBaseUrl)
    }
}

/**
 * Handles all URL loading and navigation for MainActivity.
 * Extracted from MainActivity to reduce its size and improve maintainability.
 *
 * Responsibilities:
 * - Determine initial URL to load (Halite vs Standard Dashie)
 * - Load URLs with WebSocket proxy injection when needed
 * - Handle incoming URL intents (ACTION_VIEW, custom dashie:// scheme)
 * - Handle onNewIntent for warm starts
 */
class MainUrlHandler(
    private val activity: ComponentActivity,
    private val webView: WebView,
    private val halitePrefs: () -> HalitePreferences?,
    private val callbacks: Callbacks
) {
    companion object {
        private const val TAG = "MainUrlHandler"
    }

    interface Callbacks {
        fun getTelemetryBridge(): DashboardTelemetryBridge?
        fun getScreenController(): HaliteScreenController?
        fun isHaliteBuild(): Boolean
    }

    /**
     * Flag to prevent onResume from reloading back to default URL
     * when handling an incoming URL intent.
     */
    var handlingUrlIntent: Boolean = false
        private set

    /**
     * Determine the initial URL to load based on build type and preferences.
     *
     * For Halite builds with addon server:
     * - Always loads the kiosk shell page (sidebar + HA iframe)
     * - Sidebar visibility is toggled dynamically via JS (dashieToggleSidebar)
     *
     * For Standard Dashie: Use BuildConfig.BASE_URL
     *
     * @param preferKiosk When true, skip the linked-Dashie-account branch and
     *   route straight to the HA / kiosk shell URL. Used by the "Close Sign-in"
     *   path: a device can have a linked account whose web session has expired
     *   AND a working HA setup — closing the login screen must drop the user
     *   back onto their HA dashboard, not bounce them to dashieapp.com (which
     *   would just redirect to /login/ again, an inescapable loop).
     */
    fun determineInitialUrl(preferKiosk: Boolean = false): String {
        // Dashie Kids: always the kid page, on every path that asks this (start, sign-out, recovery, nav).
        com.dashieapp.Dashie.halite.kidboot.KidsAppBoot.startUrl()?.let { return it }
        val prefs = halitePrefs()

        return if (BuildConfig.ALLOW_URL_CONFIG && prefs != null) {
            // Check if user has linked a Dashie account — load dashieapp.com instead of kiosk shell
            // (unless force-kiosk debug toggle is enabled, or the caller explicitly wants kiosk)
            Log.i(TAG, "🔄 determineInitialUrl: isLinked=${prefs.account.isLinked}, forceKioskMode=${prefs.account.forceKioskMode}, preferKiosk=$preferKiosk")
            if (prefs.account.showsDashboard && !preferKiosk) {
                val dashieUrl = prefs.account.dashieUrl
                Log.i(TAG, "🔐 Dashie account linked — loading $dashieUrl")
                dashieUrl
            } else {
                // Check if custom URL display is enabled — load it directly in the WebView
                // (bypasses shell entirely; Kotlin overlays still work for sidebar/voice/timers)
                val customUrl = prefs.connection.customUrl
                if (prefs.connection.useCustomUrl && customUrl.isNotEmpty()) {
                    Log.i(TAG, "🌐 Custom URL mode — loading directly: $customUrl")
                    customUrl
                } else {
                    val haUrl = prefs.connection.haUrl
                    val addonServerUrl = prefs.connection.getAddonServerUrl()

                    if (addonServerUrl != null) {
                        // Always load the kiosk shell page so the sidebar can be
                        // toggled dynamically without a full page reload.
                        // The shell hides the sidebar strip on init if dashMenuEnabled is false.
                        // Uses getShellPageUrl() which returns HA-origin URL for same-origin iframe access
                        val shellUrl = prefs.connection.getShellPageUrl()
                        Log.i(TAG, "🏠 Kiosk shell mode: loading $shellUrl (HA: $haUrl, dashMenu: ${prefs.display.dashMenuEnabled})")
                        shellUrl
                    } else {
                        Log.i(TAG, "📱 Loading HA directly (no addon)")
                        haUrl
                    }
                }
            }
        } else {
            // Standard Dashie: use BuildConfig URL
            BuildConfig.BASE_URL
        }
    }

    /**
     * Load the initial URL, handling launch intents if present.
     *
     * @param urlToLoad The default URL to load
     * @param launchIntent The intent that launched the activity (may contain a URL)
     */
    fun loadInitialUrl(urlToLoad: String, launchIntent: Intent?) {
        // FLAVOR-GATED to `local` ONLY. Do not re-add an ungated copy — see below (D-185).
        //
        // 🔴 WHAT THIS COST WHILE IT WAS UNGATED (measured 2026-09-28, Fire dex 4f08aa11d):
        // clearCache(true) wipes the DISK cache, and this runs immediately before every cold load,
        // so **572 of 579 same-origin resources were re-downloaded in full on every cold boot** —
        // ~2.9 MB, 527 JS + 34 CSS. Proof it was this line and not cache policy: an in-session
        // reload, which does not call loadInitialUrl, produced 711 conditional requests and
        // 711 × 304 on the same device, build and server.
        //
        // ⚠️ THE COMMENT IS WHY IT SURVIVED EIGHT MONTHS, so this one says more. The old text read
        // "to ensure fresh JS/CSS files during development" — true of the intent, false of the
        // build it shipped in, and it told every reader it was a dev affordance and not their
        // problem. `19263baf` was a previous optimisation pass on THIS function ("was costing ~20s
        // on slow networks") and walked straight past it.
        //
        // ⚠️ DELIBERATELY NOT `|| BuildConfig.DEBUG`. The staging test fleet is built with
        // `assembleStagingDebug` (build-install.sh:337) and installs DEBUGGABLE, so a DEBUG term
        // would keep the wipe on every test device — including the one this was measured on — and
        // the fix would be invisible exactly where it is verified.
        //
        // Staging testers are covered without it: dev.dashieapp.com serves /js/ and /css/ at
        // `max-age=60, must-revalidate` (vercel.json), so a relaunch more than 60 s after the
        // previous load revalidates and picks up new code. The only gap is a relaunch within 60 s
        // of the previous load, and relaunching once more always clears it.
        if (BuildConfig.FLAVOR == "local") {
            Log.i(TAG, "🧹 local flavor — clearing WebView cache before initial load")
            webView.clearCache(true)
        }

        // Check if we were launched with a URL intent (cold start)
        val hasUrlIntent = launchIntent?.action == Intent.ACTION_VIEW && launchIntent.data != null

        if (hasUrlIntent) {
            Log.i(TAG, "🌐 Launched with URL intent - deferring to handleIncomingUrlIntent")
            // Load default URL first, then navigate to intent URL after WebView is ready
            loadUrlWithWsProxyIfNeeded(urlToLoad)
            // Handle the URL intent after a short delay to let WebView initialize
            Handler(Looper.getMainLooper()).postDelayed({
                handleIncomingUrlIntent(launchIntent)
            }, 500)
        } else {
            Log.i(TAG, "🌐 Loading URL: $urlToLoad (${BuildConfig.ENVIRONMENT})")
            loadUrlWithWsProxyIfNeeded(urlToLoad)
        }
    }

    /**
     * Is this a URL whose cache headers WE control?
     *
     * Every Dashie host is a `dashieapp.com` subdomain (`local.`, `dev.`, `app.`, and the bare
     * apex) — see `DASHIE_URL` in `app/build.gradle.kts`. Everything else this loader is handed is
     * someone else's origin: a Home Assistant frontend (`haUrl`, `getShellPageUrl()`), or a URL the
     * user typed (`customUrl`). ⚠️ `BuildConfig.BASE_URL` is NOT automatically ours — it is
     * `http://homeassistant.local:8123` on every flavor except firetv, which is exactly why this
     * tests the HOST rather than asking where the string came from.
     *
     * Fails toward "not ours" on anything unparseable, so a URL we cannot classify still gets the
     * protection. That is the conservative direction: the cost of being wrong here is one
     * revalidated load, and the cost of the other direction is the stale-page bug.
     */
    private fun isDashieOwnedOrigin(url: String): Boolean {
        val host = try { Uri.parse(url).host } catch (e: Exception) { null } ?: return false
        return host == "dashieapp.com" || host.endsWith(".dashieapp.com")
    }

    /**
     * Load a URL with WebSocket proxy injection if needed.
     *
     * For Halite builds with ping/telemetry/auto-reload enabled, we pre-fetch the HTML
     * and inject the WS proxy script before loading. This is necessary because Android's
     * shouldInterceptRequest is NOT called for the initial loadUrl() navigation.
     *
     * For standard Dashie or when WS proxy isn't needed, uses regular loadUrl.
     */
    fun loadUrlWithWsProxyIfNeeded(url: String) {
        // Log initial URL load for auth flow debugging
        DiagnosticBuffer.info("NAV", "loadUrlWithWsProxyIfNeeded: $url")
        Log.i(TAG, "🌐 loadUrlWithWsProxyIfNeeded: $url")

        // ── D-185 option C. Was `clearCache(true)` under `BuildConfig.ALLOW_URL_CONFIG`. ─────────
        //
        // 🔴 DO NOT REINSTATE A BLANKET WIPE HERE. `lint:no-blanket-cache-wipe` fails the build if
        // you do, and that gate exists because this exact line was mis-fixed once already.
        //
        // WHAT THE OLD LINE COST (measured 2026-09-29, Fire dex 0503f4a4b, two cold boots,
        // byte-for-byte identical): 563 same-origin resources re-downloaded in full, 2,986,018
        // bytes, ZERO 304s — every cold boot. The positive control was an in-session Page.reload,
        // which does not route through here: same device, same build, minutes later, 552 × 304 and
        // 193,717 bytes. 15.4× fewer bytes, so nothing but this line explained the difference.
        //
        // ⚠️ AND `ALLOW_URL_CONFIG` WAS NEVER THE RESTRICTION IT LOOKS LIKE. It is true on local,
        // staging, prod, amazon, sideload and all four chickadee flavors — false on `firetv` ALONE.
        // Two readers took "it's gated" as "it's restricted" without reading the predicate. If you
        // are about to trust another gate's name, read its values first.
        //
        // ── WHAT THIS PROTECTS, AND THE PART THAT IS NOT ESTABLISHED ──────────────────────────
        //
        // The rationale inherited from `c78ad25b` (2026-01-24): after a WiFi blip the WebView could
        // serve a CACHED page while the network is down, so JS runs and every API call fails — a
        // dashboard that looks alive and is not.
        //
        // 🔴 THAT SCENARIO HAS NEVER BEEN REPRODUCED, and this comment exists so the next reader
        // knows that rather than inferring it. What WAS measured (2026-09-29): on a Dashie origin it
        // is structurally IMPOSSIBLE — `/login/` is `no-cache, no-store` and `/` is
        // `max-age=0, must-revalidate`, so with a warm cache and an emulated dead network the load
        // produced `net::ERR_INTERNET_DISCONNECTED`, zero scripts, and JS never started. No zombie.
        // It remains plausible ONLY for origins whose cache headers are not ours — a Home Assistant
        // frontend or a user's custom URL — and that case is UNTESTED, because testing it means
        // putting a device into HA mode.
        //
        // ⚖️ SO THIS IS A DELIBERATE BET, NOT AN OVERSIGHT (John, 2026-09-29, choosing C over A —
        // deleting it — with the lack of reproduction stated). The asymmetry carried it: if deleting
        // were wrong, the failure is a wall tablet showing a stale HA page with dead API calls —
        // silent, unattended, and near-undiagnosable from a support report. If keeping it is wrong,
        // we have spent these lines and some revalidation traffic. ⇒ if you ever DO reproduce the
        // blip, record it here; and if you establish it cannot happen, this block should go.
        //
        // ── THE MECHANISM ────────────────────────────────────────────────────────────────────
        //
        // One load, not the whole cache. `DashieWebViewClient.onPageFinished` restores LOAD_DEFAULT
        // unconditionally once the load finishes, so this cannot leak into later navigation. Same
        // pattern the user-facing Clear Cache action uses (`JsBridgeDeviceDelegate.clearCache`).
        //
        // ⚠️ NOT `MainWebViewSetup.forceFreshLoadOnce` — that flag is consumed at WebView
        // CONFIGURATION time, so it would not fire for a mid-session navigation, which is most of
        // the callers here.
        if (!isDashieOwnedOrigin(url)) {
            Log.i(TAG, "🧹 Third-party origin — LOAD_NO_CACHE for this one load: $url")
            webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        }

        val telemetryBridge = callbacks.getTelemetryBridge()

        // Shell URLs are loaded from APK assets via loadDataWithBaseURL — not fetchable externally.
        val isKioskShellUrl = url.contains("/kiosk-shell.html")

        // Login / sign-up pages don't open HA WebSocket connections — skip the
        // WS proxy pre-fetch + injection (was costing up to ~26s on slow
        // networks: 6s pre-fetch fail + 20s shouldInterceptRequest fallback).
        val isLoginUrl = url.contains("/login")

        if (isKioskShellUrl) {
            // Load shell HTML from assets at the HA origin for same-origin iframe access
            Log.i(TAG, "⚡ Kiosk shell URL — loading from assets via loadDataWithBaseURL")
            DiagnosticBuffer.info("NAV", "Loading shell from assets at: $url")
            webView.loadShellFromAssets(url)
        } else if (com.dashieapp.Dashie.halite.kidboot.bundle.KidAppBundleHolder.mustLoadDirect(url)) {
            // Dashie Kids' entry page is served from the APK by the request hook; a WS-proxy pre-fetch would bypass it.
            Log.i(TAG, "🧒 KIDSAPP: entry page - direct loadUrl so the APK's own set serves it (no WS proxy pre-fetch)")
            webView.loadUrl(url)
        } else if (isLoginUrl) {
            Log.i(TAG, "🔐 Login URL — skipping WS proxy pre-fetch (not needed)")
            DiagnosticBuffer.info("NAV", "Direct loadUrl for login URL (no WS proxy)")
            webView.loadUrl(url)
        } else if (BuildConfig.ALLOW_URL_CONFIG && telemetryBridge?.wsProxyDelegate?.needsWsProxy() == true) {
            Log.i(TAG, "🔌 Using loadUrlWithWsProxy for initial navigation")
            DiagnosticBuffer.info("NAV", "Using WS proxy pre-fetch for initial load")
            telemetryBridge.wsProxyDelegate.loadUrlWithWsProxy(url) {
                // Fallback if pre-fetch fails
                Log.w(TAG, "🔌 WS proxy pre-fetch failed, using regular loadUrl")
                DiagnosticBuffer.warn("NAV", "WS proxy pre-fetch failed, using webView.loadUrl directly")
                webView.loadUrl(url)
            }
        } else {
            DiagnosticBuffer.info("NAV", "Using direct webView.loadUrl (no WS proxy)")
            webView.loadUrl(url)
        }
    }

    /**
     * Handle new intents when activity is brought to foreground.
     * This is called when the activity already exists and is being brought back
     * (e.g., via toForeground API or when returning from external app).
     *
     * @return true if the intent was handled
     */
    fun handleNewIntent(intent: Intent?): Boolean {
        val fromToForeground = intent?.getBooleanExtra("from_to_foreground", false) ?: false
        Log.i(TAG, "handleNewIntent called (fromToForeground=$fromToForeground)")

        // If coming from toForeground API and external app was active, handle the wake
        if (callbacks.isHaliteBuild() && fromToForeground) {
            val screenController = callbacks.getScreenController()
            if (screenController?.isExternalAppActive() == true) {
                Log.i(TAG, "🖼️ toForeground API - returning from external app screensaver")
                screenController.onReturnFromExternalApp()
            }
        }

        // Handle URL intents (from tap_action: url buttons or external apps)
        handleIncomingUrlIntent(intent)

        return true
    }

    /**
     * Handle incoming URL intents from external apps or HA tap_action buttons.
     * Supports:
     * - dashie://open?url=<encoded_url> - Custom scheme for explicit Dashie navigation
     * - dashie://navigate?path=/lovelace/view - Navigate to HA path
     * - http(s)://... - Standard web URLs (user chose Dashie from browser picker)
     *
     * 🔴 THIS IS AN EXPORTED, BROWSABLE ENTRY POINT (AndroidManifest.xml:169-217:
     * `.MainActivity`, `exported="true"`, an http/https VIEW filter with NO host and
     * NO path prefix). Anything installed on the device — or anyone with adb — can
     * hand this method a URL, and it lands in a WebView holding the user's session.
     * Two controls, in this order:
     *  1. [PaymentUrlPolicy.isPaymentUrl] — payment surfaces are refused outright, on
     *     EVERY flavour. Not an Amazon gate: nothing legitimate deep-links checkout,
     *     so the block costs zero and therefore needs no exceptions to fail open through.
     *  2. A URL that is not the configured HA server gets a CONFIRMATION the user must
     *     press. The browser-chooser feature survives (one tap, on a path a human
     *     deliberately initiated) and an attacking app cannot press a dialog.
     *
     * ⚠️ The KDoc here used to claim exactly control 2 ("shows a confirmation for
     * external URLs") while the code below called `loadUrl()` unconditionally behind a
     * Toast. It is implemented now rather than deleted — the promise was the right one.
     */
    fun handleIncomingUrlIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return

        // D-512 (d): Dashie Kids loads nothing handed to it from outside - no confirm, no load. On vc474 this path put
        // https://example.com full-screen in the Kids WebView after one un-PINned "Open this link?" (10-25). Covers the
        // cold-launch deferral (loadInitialUrl) and onNewIntent; DashieWebView would refuse the load anyway (KIDSNAV).
        if (com.dashieapp.Dashie.halite.kidboot.KidsOutboundPolicy.refusesIncomingUrl(BuildConfig.KIDS_APP)) {
            PersistentLog.warn("NAV", "DROP: KIDSLINK incoming URL intent refused in Dashie Kids (${uri.scheme}://${uri.host}) - nothing loads")
            return
        }

        Log.i(TAG, "🔗 Incoming URL intent: $uri")

        val prefs = halitePrefs()

        val targetUrl: String? = when (uri.scheme) {
            "dashie" -> {
                // Custom scheme: dashie://open?url=<encoded_url>
                // or dashie://navigate?path=/lovelace/view
                when (uri.host) {
                    "open" -> uri.getQueryParameter("url")
                    "navigate" -> {
                        // Build URL from configured HA base + path
                        val path = uri.getQueryParameter("path") ?: uri.path
                        if (path != null) {
                            val baseUrl = prefs?.connection?.haBaseUrl ?: prefs?.connection?.haUrl?.substringBefore("?")
                            baseUrl?.trimEnd('/') + path
                        } else null
                    }
                    else -> null
                }
            }
            "http", "https" -> uri.toString()
            else -> null
        }

        if (targetUrl == null) {
            Log.w(TAG, "🔗 Could not extract target URL from intent")
            return
        }

        // Control 1 — payment surfaces are refused on EVERY flavour, before anything
        // else looks at the URL. Placed after targetUrl is resolved so it also covers
        // dashie://open?url=<payment page>, not just the raw http/https filter.
        if (PaymentUrlPolicy.isPaymentUrl(targetUrl)) {
            Log.w(TAG, "DROP: payment-url blocked on the intent path: $targetUrl")
            PersistentLog.warn("NAV", "DROP: payment-url blocked (intent path) — $targetUrl")
            DiagnosticBuffer.warn("NAV", "DROP: payment-url blocked (intent path)")
            return
        }

        // Check if this URL matches the configured HA server
        val haBaseUrl = prefs?.connection?.haBaseUrl?.trimEnd('/')
            ?: prefs?.connection?.haUrl?.substringBefore("?")?.trimEnd('/')

        val isHaUrl = haBaseUrl?.isNotEmpty() == true && targetUrl.startsWith(haBaseUrl)

        // Set flag to prevent onResume from reloading back to default URL
        handlingUrlIntent = true

        val screenController = callbacks.getScreenController()

        if (isHaUrl) {
            // Safe - navigate directly to HA URL
            Log.i(TAG, "🔗 Navigating WebView to HA URL: $targetUrl")
            webView.loadUrl(targetUrl)

            // Wake screen if dimmed
            screenController?.screenDimmer?.resetTimer()
        } else {
            // Control 2 — external URL: confirm before loading it into a WebView that
            // holds the user's session. A human who picked Dashie from a browser
            // chooser pays one tap; an app that injected the intent cannot pay it.
            confirmExternalUrl(targetUrl) {
                Log.i(TAG, "🔗 Navigating WebView to confirmed external URL: $targetUrl")
                webView.loadUrl(targetUrl)

                // Wake screen if dimmed
                screenController?.screenDimmer?.resetTimer()
            }
        }

        // Clear the flag after a delay to allow onResume to complete
        Handler(Looper.getMainLooper()).postDelayed({
            handlingUrlIntent = false
        }, 1000)
    }

    /**
     * Ask before loading an off-HA URL that arrived from outside the app.
     *
     * The dialog IS the control: it is the one step an injected intent cannot take.
     * If it cannot be shown (activity finishing/destroyed mid-intent) the navigation
     * is DROPPED, not silently allowed — an unattended failure of the confirmation
     * must not become an unconfirmed load.
     */
    private fun confirmExternalUrl(targetUrl: String, onConfirmed: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) {
            Log.w(TAG, "DROP: external-url confirmation impossible (activity gone): $targetUrl")
            PersistentLog.warn("NAV", "DROP: external-url confirmation impossible — $targetUrl")
            return
        }

        val host = runCatching { java.net.URI(targetUrl).host }.getOrNull() ?: targetUrl
        Log.i(TAG, "🔗 External URL intent — asking for confirmation: $targetUrl")
        DiagnosticBuffer.info("NAV", "External URL confirmation requested for $host")

        StyledConfirmDialog.show(
            activity = activity,
            title = "Open this link?",
            message = "$host\n\nThis link came from outside ${activity.brandName()} and is not your " +
                "Home Assistant server. It will open in this dashboard.",
            positiveText = "Open",
            negativeText = "Cancel",
            onPositive = {
                Toast.makeText(activity, "Opening in ${activity.brandName()}", Toast.LENGTH_SHORT).show()
                onConfirmed()
            },
            onNegative = {
                Log.i(TAG, "DROP: external-url declined by user: $targetUrl")
                PersistentLog.warn("NAV", "DROP: external-url declined by user — $targetUrl")
            },
        )
    }

    /**
     * Check if currently handling a URL intent.
     * Used by onResume to avoid reloading when a URL intent is being processed.
     */
    fun isHandlingUrlIntent(): Boolean = handlingUrlIntent
}
