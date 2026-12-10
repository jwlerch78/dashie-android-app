package com.dashieapp.Dashie.halite.kidboot

import android.app.Activity
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.WebView
import com.dashieapp.Dashie.halite.diagnostics.BootPerf
import com.dashieapp.Dashie.halite.HalitePreferences

/**
 * The kid tablet fast boot's one entry point from MainActivity (which only calls in here — see CLAUDE.md,
 * "Keeping MainActivity small"). Owns the two independent experiments (O, 2026-09-29):
 *   ① the kid fast LAYER ([KidFastLayer]) — `layer_enabled` and a kid-tablet device;
 *   ② the deferred-init POSTPONEMENT ([DeferredInitGate]) — `postpone_scope` (off | kid_only | all).
 * Both default off; with both off every call here is a pass-through and the boot is exactly as before.
 *
 * Call order from MainActivity.onCreate:
 *   1. [startLayerIfEnabled] right after setContentView (the engine is already up; CL measured +0.97 s)
 *   2. [attachMain] once the main WebView, its client and the JS bridge exist
 *   3. [submitDeferred] in place of the old `Handler.post { … }` after loadInitialUrl
 */
class KidBootCoordinator(
    private val activity: Activity,
    private val halitePrefs: HalitePreferences?,
) {
    private val prefs = KidBootPreferences(activity)
    private val main = Handler(Looper.getMainLooper())
    private var layer: KidFastLayer? = null
    private var mainWebViewProvider: (() -> WebView?) = { null }
    /** Set when the layer started: the bundle to update after the dashboard is visible, and its origin. */
    private var bundleBoot: Pair<com.dashieapp.Dashie.halite.kidboot.bundle.KidBundleBoot, String>? = null

    private val isKidTablet = prefs.isKidTabletDevice

    val gate = DeferredInitGate(
        postpone = KidBootPreferences.shouldPostpone(prefs.postponeScope, isKidTablet),
        capMs = prefs.postponeCapMs,
        post = { main.post(it) },
        postDelayed = { r, ms -> main.postDelayed(r, ms) },
    )

    /** Step 1. Starts the kid layer when every condition holds; logs why not otherwise. */
    fun startLayerIfEnabled(root: ViewGroup) {
        val showsDashboard = halitePrefs?.account?.showsDashboard == true
        val origin = originOf(halitePrefs?.account?.dashieUrl)
        val why = when {
            !KidBootPreferences.ALLOWED -> "not allowed in this build (KID_FAST_BOOT_ALLOWED=false)"
            !prefs.layerEnabled -> "flag off"
            !isKidTablet -> "not a kid tablet (as of the last boot)"
            !showsDashboard -> "this device does not show the dashboard"
            origin == null -> "no dashboard origin"
            else -> null
        }
        BootPerf.mark("kid-boot:config layer=${why == null} postpone=${prefs.postponeScope}/${gate.isPostponing} cap=${prefs.postponeCapMs}ms releaseOn=${prefs.postponeReleaseOn} kidTablet=$isKidTablet")
        if (why != null) {
            // Always, flag off included (BW, 2026-10-07): a log pull with no KIDBOOT line could not tell "off" from
            // "never evaluated" without reading the prefs file on the device.
            Log.i(TAG, "KIDBOOT: kid layer not started - $why")
            return
        }
        val o = origin ?: return
        val bundle = com.dashieapp.Dashie.halite.kidboot.bundle.KidBundleBoot(activity, prefs)
        bundleBoot = bundle to o
        layer = KidFastLayer(activity, root, "$o/kid/index.html", prefs, layerCallbacks(), bundle.clientFor(o)).also { it.start() }
    }

    /**
     * What the layer calls back into. 🔴 Named `mainWebViewProvider`, never `mainWebView`: inside this object a
     * bare `mainWebView()` resolves to the override ITSELF — infinite recursion, a StackOverflowError that
     * crashed the app at every handover on vc290/291 (Fire logcat 2026-09-29 17:15:29). KidBootTest calls it.
     */
    internal fun layerCallbacks(): KidFastLayer.Callbacks = object : KidFastLayer.Callbacks {
        override fun mainWebView(): WebView? = mainWebViewProvider()
        override fun onLayerPainted(what: String) {
            if (KidBootPreferences.releasesOnPaint(prefs.postponeReleaseOn, what)) {
                gate.release("${DeferredInitGate.RELEASE_KID_PAINTED}:${what.substringBefore(':')}")
            }
        }
        override fun onLayerAbandoned() = gate.release(DeferredInitGate.RELEASE_KID_ABANDONED)
    }

    /**
     * Step 2. The main WebView, its client and the JS bridge exist: observe the first page start and
     * dashboard-ready, and answer `kidLayerActive()`. The page-start hook WRAPS the client's existing callback
     * (the visibility gate and timer reset stay first); a WebView recreation replaces it, which is harmless —
     * only the first page start of a cold boot releases anything.
     */
    fun attachMain(
        webView: () -> WebView?,
        client: com.dashieapp.Dashie.halite.DashieWebViewClient?,
        bridge: com.dashieapp.Dashie.webview.DashieJSBridge?,
    ) {
        mainWebViewProvider = webView
        client?.let { c ->
            val previous = c.onPageLoadStarted
            c.onPageLoadStarted = { previous?.invoke(); onMainPageStarted() }
        }
        bridge?.authStateDelegate?.kidLayerActiveProvider = { kidLayerActive() }
        bridge?.layoutDelegate?.addOnDashboardReadyCallback { main.post { onDashboardReady() } }
    }

    /** The main WebView's page started (every navigation; only the first matters). */
    fun onMainPageStarted() {
        // With a layer up, the block waits for the layer's first paint instead: that is the frame it would block.
        if (layer?.isActive == true) return
        gate.release(DeferredInitGate.RELEASE_PAGE_STARTED)
    }

    /** The dashboard called onDashboardReady: hand the layer over. */
    fun onDashboardReady() {
        layer?.takeIf { it.isActive }?.handOver()
        // Stage the next kid bundle now that the boot is done (plan §1.2), once per process.
        bundleBoot?.let { (b, origin) -> bundleBoot = null; b.updateInBackground(origin) }
    }

    /** `DashieNative.kidLayerActive()` for the dashboard's kid-tablet-boot (any thread). */
    fun kidLayerActive(): Boolean = layer?.answerDashboardAsks() ?: false

    /** Step 3. The deferred-init block, run now or postponed per configuration. */
    fun submitDeferred(block: () -> Unit) = gate.submit(block)

    companion object {
        private const val TAG = "KidBootCoordinator"

        /** `https://dev.dashieapp.com/anything` → `https://dev.dashieapp.com`; null if unusable. */
        fun originOf(url: String?): String? = try {
            val u = Uri.parse(url ?: return null)
            if (u.scheme.isNullOrEmpty() || u.host.isNullOrEmpty()) null
            else "${u.scheme}://${u.host}${if (u.port > 0) ":${u.port}" else ""}"
        } catch (_: Exception) {
            null
        }
    }
}
