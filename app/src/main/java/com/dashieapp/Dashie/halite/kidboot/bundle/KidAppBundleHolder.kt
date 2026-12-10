package com.dashieapp.Dashie.halite.kidboot.bundle

import android.net.Uri
import android.util.Log
import android.webkit.WebResourceResponse
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * THE ONE runtime answer to "does the main WebView have a bundle" (Dashie Kids, KS-STRUCTURE-dashie-kids-a3-wiring.md
 * §1-§3, approved by O 10-16). DashieWebViewClient asks [respond] as the FIRST statement of shouldInterceptRequest
 * (above its ALLOW_URL_CONFIG early return), and calls [onPageFinished].
 *
 * 🔴 ITS OWN BUILD GUARD, first, and fails closed: hoisted above that early return, the hook runs on EVERY flavor
 * (firetv included), so a non-kids build must return before loading, counting or logging anything. [enabled] is
 * `BuildConfig.KIDS_APP`, false in every flavor but the dashieKids* ones.
 *
 * The asset set is loaded ONCE per process: the APK cannot change while it runs, so there is no "current version"
 * to track. Nothing else may call [KidAppAssetBundle.load] (KidAppBundleHolderTest checks the main source set).
 *
 * Markers: `KIDAPP: summary hook=ran|absent asked= served= network= code-misses= asset-misses= v=` once per entry-page
 * load, then `KIDAPP: floor …` (what a clean summary does NOT cover, printed every time);
 * `DROP: KIDAPP code request went to the network: <path> (<why>) …` once per path;
 * `WARN: KIDAPP asset request went to the network: <path> (<why>)` once per path, for every non-code same-origin miss
 * (O 10-18: the code-only counter missed 10 celebration GIFs on vc415). Path only: never the query or the full URL;
 * `DROP: KIDAPP the entry page loaded but the hook was never asked …`.
 */
object KidAppBundleHolder {
    private const val TAG = "KidAppAssets"

    /** Dashie Kids' page (BW's A2 start URL). The summary is written for it only. */
    const val ENTRY_PATH = "/kid/app.html"

    /** The build guard: true only in the dashieKids* flavors (build.gradle.kts). Every other flavor is inert. */
    private val BUILD_FLAG: Boolean get() = com.dashieapp.Dashie.BuildConfig.KIDS_APP

    @Volatile internal var enabled: () -> Boolean = { BUILD_FLAG }

    /** This build's dashboard origin: the flavor's own `BuildConfig.DASHIE_URL`. */
    @Volatile internal var expectedOrigin: () -> String =
        { KidBundleResponder.originOf(Uri.parse(com.dashieapp.Dashie.BuildConfig.DASHIE_URL)) ?: "" }

    /** The APK's assets; the client passes its WebView's context. Tests pass a fake. */
    @Volatile internal var assetsOf: (android.content.Context?) -> KidAppAssetBundle.Assets? =
        { ctx -> ctx?.assets?.let { KidAppAssetBundle.of(it) } }

    @Volatile private var loaded: KidAppAssetBundle.Loaded? = null
    private val asked = AtomicInteger(0)
    private val codeMisses = AtomicInteger(0)
    private val assetMisses = AtomicInteger(0)
    private val missLogged: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private val assetMissLogged: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private var servedAtLastSummary = 0
    private var networkAtLastSummary = 0

    /**
     * Must [url] be loaded with a plain `loadUrl`, so its main-document request reaches [respond]? True only for Dashie
     * Kids' entry page. A pre-fetch that loads the HTML itself (MainUrlHandler's WS-proxy path: fetch, then load it as
     * data) never asks the hook, so the page is the NETWORK copy and every module it imports goes live. Measured on the
     * Samsung, vc413, 10-18: `served=55 network=176`, all 176 unbundled modules. Pure.
     */
    fun mustLoadDirect(url: String): Boolean {
        if (!enabled()) return false
        val path = try { java.net.URI(url).path } catch (e: Exception) { null }
        return path == ENTRY_PATH
    }

    /** The hook. Null = the request takes its normal path. Any thread (WebView background threads). */
    fun respond(context: android.content.Context?, url: Uri, method: String?, navigation: Boolean = false): WebResourceResponse? {
        if (!enabled()) return null
        asked.incrementAndGet()
        val l = load(context)
        if (l is KidAppAssetBundle.Loaded.Refused && KidAppAssetBundle.storeBuild()) return brokenInstall(url, l.reason)
        val serve = l as? KidAppAssetBundle.Loaded.Serve ?: return null
        return serve.responder.respond(url, method, navigation)
    }

    /** D-378 (c): a refused set in the STORE build never falls back to the website ([KidAppBrokenInstall]). */
    private fun brokenInstall(url: Uri, reason: String): WebResourceResponse? {
        val r = KidAppBrokenInstall.respond(url, expectedOrigin()) ?: return null
        val path = url.path ?: "?"
        if (missLogged.add(path)) {
            Log.w(TAG, "DROP: KIDAPP store build refused $path (the asset set was refused: $reason) - " +
                if (r.statusCode == 200) "showing the broken-install screen" else "404, never fetched live")
        }
        return r
    }

    /** Once per entry-page load: what the hook did during it. Main thread. */
    fun onPageFinished(url: String?) {
        if (!enabled()) return
        val u = url?.let(Uri::parse) ?: return
        if (u.path != ENTRY_PATH) return
        val a = asked.getAndSet(0)
        val misses = codeMisses.getAndSet(0)
        val assets = assetMisses.getAndSet(0)
        val l = loaded
        val r = (l as? KidAppAssetBundle.Loaded.Serve)?.responder
        // The responder's counters are per process; the summary is per page load.
        val servedTotal = r?.served?.get() ?: 0
        val networkTotal = r?.network?.get() ?: 0
        val served = servedTotal - servedAtLastSummary
        val network = networkTotal - networkAtLastSummary
        servedAtLastSummary = servedTotal
        networkAtLastSummary = networkTotal
        val hook = if (a > 0) "ran" else "absent"
        val refused = (l as? KidAppAssetBundle.Loaded.Refused)?.let { " refused=${it.reason}" } ?: ""
        Log.i(TAG, "KIDAPP: summary hook=$hook asked=$a served=$served network=$network code-misses=$misses " +
            "asset-misses=$assets v=${r?.manifest?.version ?: "-"}$refused")
        Log.i(TAG, FLOOR)
        if (a == 0) {
            Log.w(TAG, "DROP: KIDAPP the entry page loaded but the hook was never asked - the bundle is not wired on this path")
        }
    }

    @Synchronized
    private fun load(context: android.content.Context?): KidAppAssetBundle.Loaded? {
        loaded?.let { return it }
        val assets = assetsOf(context) ?: return null
        return KidAppAssetBundle.load(assets, expectedOrigin(), onCodeMiss = ::codeMiss, onAssetMiss = ::assetMiss, onPageMiss = ::pageMiss)
            .also { loaded = it }
    }

    private fun codeMiss(path: String, why: String, refused: Boolean) {
        codeMisses.incrementAndGet()
        if (missLogged.add(path)) {
            Log.w(TAG, if (refused) "DROP: KIDAPP code request refused (store build, 404): $path ($why) - not in this " +
                "build's set, so it is never fetched live; whatever imported it fails here"
            else "DROP: KIDAPP code request went to the network: $path ($why) - this page now mixes bundled and live code")
        }
    }

    /** D-391: the store build answered a navigation to a page its set lacks with the page-missing screen. */
    private fun pageMiss(path: String, why: String) {
        codeMisses.incrementAndGet()
        if (missLogged.add(path)) {
            Log.w(TAG, "DROP: KIDAPP page request refused (store build): $path ($why) - not in this build's set, so it is " +
                "never fetched live; showing the page-missing screen")
        }
    }

    private fun assetMiss(path: String, why: String) {
        assetMisses.incrementAndGet()
        if (assetMissLogged.add(path)) {
            Log.w(TAG, "WARN: KIDAPP asset request went to the network: $path ($why) - offline, this asset does not load")
        }
    }

    /** What a clean summary does NOT prove. Printed after every summary, clean or not (trap 307). */
    internal const val FLOOR = "KIDAPP: floor - counts same-origin requests the hook was asked for, up to this page's " +
        "onPageFinished; NOT cross-origin requests, data:/blob: URIs, other WebViews, or anything after teardown. " +
        "Lazy loads after this line land in the NEXT summary; the per-path DROP/WARN lines fire whenever they happen"

    /** Tests only. */
    internal fun resetForTest() {
        loaded = null; asked.set(0); codeMisses.set(0); missLogged.clear(); assetMisses.set(0); assetMissLogged.clear()
        servedAtLastSummary = 0; networkAtLastSummary = 0
        enabled = { BUILD_FLAG }
        expectedOrigin = { KidBundleResponder.originOf(Uri.parse(com.dashieapp.Dashie.BuildConfig.DASHIE_URL)) ?: "" }
        assetsOf = { ctx -> ctx?.assets?.let { KidAppAssetBundle.of(it) } }
    }
}
