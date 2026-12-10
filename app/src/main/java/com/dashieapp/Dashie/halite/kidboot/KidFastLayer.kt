package com.dashieapp.Dashie.halite.kidboot

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import com.dashieapp.Dashie.halite.diagnostics.BootPerf
import org.json.JSONObject
import org.json.JSONTokener
import java.lang.ref.WeakReference

/**
 * 🧒 THE KID FAST LAYER: a second, temporary WebView stacked over the dashboard on a kid tablet, showing
 * `<origin>/kid/index.html` (js/kid-entry/ in dashieapp_staging) — My stuff and the kid's SAVED chores within a
 * few seconds of launch, while the dashboard boots unchanged underneath. Plan: dashieapp_staging
 * `.reference/build-plans/20260929_KID_TABLET_FAST_BOOT.md` §8.
 *
 * Lifecycle, each step a DashieBoot mark:
 *   start()          → `kid-layer:start`, WebView created and added ABOVE the splash, `/kid/index.html` loaded
 *   painted(what)    → `kid-layer:<what>-painted` (menu | picker | chores)
 *   handOver()       → on the dashboard's onDashboardReady: read the layer's state, give it to the dashboard's
 *                      `window.dashieKidTablet.takeOver(state)`, then DESTROY the layer (not hide: memory)
 *   abandon(reason)  → `DROP: KIDBOOT …`: the layer is destroyed and the dashboard runs its own identity step
 *
 * 🔴 It must never be worse than no layer. It is transparent until the page paints (the splash shows through),
 * it abandons itself if nothing is painted within the paint timeout, and it is taken down at the handover
 * timeout whatever happens.
 */
class KidFastLayer(
    private val activity: Activity,
    private val root: ViewGroup,
    private val url: String,
    private val prefs: KidBootPreferences,
    private val callbacks: Callbacks,
    /** A [com.dashieapp.Dashie.halite.kidboot.bundle.KidBundleServer] when a verified bundle is active. */
    private val client: WebViewClient = WebViewClient(),
) : KidLayerBridge.Sink {

    interface Callbacks {
        /** The main (dashboard) WebView, for the handover. */
        fun mainWebView(): WebView?
        /** The layer painted something true ('menu' | 'picker' | 'chores'); may release a postponed block. */
        fun onLayerPainted(what: String)
        /** The layer is gone without a handover. */
        fun onLayerAbandoned()
    }

    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var painted = false
    private var finished = false

    /** Did the dashboard ask `kidLayerActive()` and get true? Then it waits for a takeOver, abandoned or not. */
    @Volatile var dashboardDeferred = false
        private set

    val isActive: Boolean get() = webView != null && !finished

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun start() {
        BootPerf.mark("kid-layer:start")
        val wv = WebView(activity)
        wv.setBackgroundColor(Color.TRANSPARENT)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.webViewClient = client
        wv.addJavascriptInterface(KidLayerBridge(this), KidLayerBridge.JS_NAME)
        root.addView(wv, indexAboveSplash(), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        webView = wv
        current = WeakReference(wv)
        wv.loadUrl(url)
        BootPerf.mark("kid-layer:loadUrl", url)
        main.postDelayed({ if (!painted) abandon("paint-timeout ${prefs.layerPaintTimeoutMs}ms") }, prefs.layerPaintTimeoutMs)
        main.postDelayed({ if (!finished) abandon("handover-timeout ${prefs.handoverTimeoutMs}ms") }, prefs.handoverTimeoutMs)
    }

    /** Answer the dashboard's `DashieNative.kidLayerActive()` (any thread). */
    fun answerDashboardAsks(): Boolean {
        val active = isActive
        if (active) dashboardDeferred = true
        Log.i(TAG, "KIDBOOT: dashboard asked kidLayerActive -> $active")
        return active
    }

    // ── from the layer's JS ────────────────────────────────────────────────────────────────

    override fun onMark(label: String, at: Long) {
        BootPerf.markAt(label, at)
    }

    override fun onPainted(what: String, at: Long) {
        BootPerf.markAt("kid-layer:$what-painted", at)
        val first = !painted
        painted = true
        callbacks.onLayerPainted(if (first) "$what:first" else what)
    }

    override fun onAbandon(reason: String) = abandon(reason)

    // ── the end of the layer ───────────────────────────────────────────────────────────────

    /** The dashboard is visible: hand the kid's state over, then destroy the layer. Main thread. */
    fun handOver() {
        val wv = webView ?: return
        if (finished) return
        BootPerf.mark("kid-layer:handover:start")
        wv.evaluateJavascript(
            // BUNDLE-EXEMPT: __kidLayerHandoverState — defined by the kid layer page (js/kid-entry/kid-entry.js), full mode only
            "(function(){try{return window.__kidLayerHandoverState ? window.__kidLayerHandoverState() : null}catch(e){return null}})()"
        ) { raw ->
            val state = parseState(raw)
            if (state == null) {
                drop("layer returned no handover state - the dashboard runs its own identity step")
                deliverTakeOver(abandonedState("no-state"))
            } else {
                deliverTakeOver(state)
            }
            destroy("handover")
        }
    }

    /** Give up: destroy the layer and, if the dashboard is waiting, tell it so. Main thread. */
    fun abandon(reason: String) {
        if (finished) return
        drop("kid layer abandoned: $reason")
        if (dashboardDeferred) deliverTakeOver(abandonedState(reason))
        destroy("abandoned")
        callbacks.onLayerAbandoned()
    }

    private fun deliverTakeOver(stateJson: String) {
        val mainWv = callbacks.mainWebView() ?: run {
            drop("no dashboard WebView for the takeOver")
            return
        }
        mainWv.evaluateJavascript(
            // BUNDLE-EXEMPT: dashieKidTablet — takeOver is installed by the webapp's kid-tablet-boot.js on the DASHBOARD shell only
            "(function(){var k=window.dashieKidTablet;if(k&&typeof k.takeOver==='function'){k.takeOver($stateJson);return 'ok'}return 'missing'})()"
        ) { result ->
            if (result?.contains("missing") == true) drop("dashboard has no dashieKidTablet.takeOver (old webapp?)")
            else BootPerf.mark("kid-layer:handover:delivered")
        }
    }

    private fun destroy(why: String) {
        finished = true
        main.removeCallbacksAndMessages(null)
        val wv = webView ?: return
        webView = null
        if (current?.get() === wv) current = null
        root.removeView(wv)
        wv.removeJavascriptInterface(KidLayerBridge.JS_NAME)
        wv.destroy()
        (client as? com.dashieapp.Dashie.halite.kidboot.bundle.KidBundleServer)?.let {
            // Each network fallback at the time it was ASKED, so one before chores-painted shows as such.
            it.networkRequests.forEach { (at, path, why) -> BootPerf.markAt("kid-bundle:net $path ($why)", at) }
            BootPerf.mark("kid-bundle:summary served=${it.served.get()} network=${it.network.get()}")
        }
        BootPerf.mark("kid-layer:destroyed reason=$why")
    }

    private fun drop(what: String) {
        Log.w(TAG, "DROP: KIDBOOT $what")
        prefs.countDrop()
    }

    /** Directly above the splash overlay, so the layer covers it and native chrome stays above the layer. */
    private fun indexAboveSplash(): Int {
        val splash = root.findViewById<android.view.View>(com.dashieapp.Dashie.R.id.splashOverlay)
        val i = if (splash != null) root.indexOfChild(splash) else -1
        return if (i >= 0) i + 1 else root.childCount
    }

    companion object {
        private const val TAG = "KidFastLayer"

        @Volatile private var current: WeakReference<WebView>? = null

        /** The layer's WebView while it is up — the native kid buttons talk to it instead of the dashboard. */
        fun activeWebView(): WebView? = current?.get()

        /** evaluateJavascript returns a JSON-encoded string; unwrap and re-serialise (validates it). */
        fun parseState(raw: String?): String? = try {
            val inner = JSONTokener(raw ?: "null").nextValue() as? String
            inner?.let { JSONObject(it).toString() }
        } catch (_: Exception) {
            null
        }

        fun abandonedState(reason: String): String =
            JSONObject().put("abandoned", true).put("reason", reason).toString()
    }
}
