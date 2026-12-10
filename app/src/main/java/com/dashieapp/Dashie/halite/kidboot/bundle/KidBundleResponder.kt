package com.dashieapp.Dashie.halite.kidboot.bundle

import android.net.Uri
import android.util.Log
import android.webkit.WebResourceResponse
import java.util.concurrent.atomic.AtomicInteger

/**
 * The answer to one WebView request from a bundle: the stored file for a path IN THE MANIFEST, on the manifest's
 * origin, or null for the network. Not a WebViewClient, so any client can ask it first: the kid fast layer's
 * [KidBundleServer], and Dashie Kids' MAIN WebView client (BW-STRUCTURE-dashie-kids-boot.md A3), which already
 * has its own client and must not be replaced.
 *
 * 🔴 Nothing is served until [ready] says the whole set may be: a set that cannot be served whole serves NOTHING,
 * never a mix of bundled and network files (for Dashie Kids that mix would be two versions of the app at once,
 * because the network is the LIVE tree on the same origin).
 */
class KidBundleResponder(
    val manifest: KidBundleManifest,
    private val source: KidBundleSource,
    private val ready: () -> Boolean,
    /**
     * Called for a same-origin CODE file (.js/.mjs/.css/.html) the bundle could not answer. `refused` = it was answered
     * 404 ([refuseCodeMisses]) instead of going to the network. Dashie Kids logs it loudly.
     */
    private val onCodeMiss: ((path: String, why: String, refused: Boolean) -> Unit)? = null,
    /** Called for every OTHER same-origin request that went to the network (images, fonts, json, /favicon.ico). */
    private val onAssetMiss: ((path: String, why: String) -> Unit)? = null,
    /**
     * 🔴 D-378 (O 10-20): the Dashie Kids STORE build answers a same-origin code miss 404 instead of letting the WebView
     * fetch it from the live origin. Without this, code the store build deliberately left out (a cut module, a
     * Kotlin-injected computed import()) would quietly run from dashieapp.com with every gate green. Staging keeps the
     * network so a miss there stays diagnosable. Assets (images, json) are not refused: a missing GIF is not code.
     */
    private val refuseCodeMisses: Boolean = false,
    /**
     * 🔴 D-391 (O 10-21): a NAVIGATION to a same-origin page the set lacks, when [refuseCodeMisses]. vc442 navigated to
     * `/login/` (extensionless, so not a code file) and the WebView fetched the website's sign-in page live. Now the store
     * build answers it with [KidAppBrokenInstall.pageMissing] and calls this, never the network.
     */
    private val onPageMiss: ((path: String, why: String) -> Unit)? = null,
) {
    val served = AtomicInteger(0)
    val network = AtomicInteger(0)
    val refused = AtomicInteger(0)

    /**
     * Every same-origin request this boot sent to the network instead of the bundle, with WHEN it was asked
     * (SystemClock.elapsedRealtime) and why. KidFastLayer writes each onto the DashieBoot timeline at destroy, so a
     * network request before `kid-layer:chores-painted` is visible as such (CL's vc297 rehearsal: 20 of them,
     * unidentified). For Dashie Kids it is the "0 code requests to the network" observable. Capped: a diagnostic.
     */
    val networkRequests = java.util.concurrent.ConcurrentLinkedQueue<Triple<Long, String, String>>()

    /**
     * A request the bundle cannot answer: null (the network), or, when [refuseCodeMisses], the page-missing screen for a
     * navigation (D-391) or a 404 for a code file. `navigation` = the WebView is loading a document there (main frame or
     * an iframe), not a fetch(): only a navigation gets a screen, so a script's fetch never receives an HTML page.
     */
    private fun miss(url: Uri, why: String, navigation: Boolean): WebResourceResponse? {
        if (originOf(url) != manifest.origin) return null
        val path = url.path ?: "?"
        if (navigation && refuseCodeMisses) {
            refused.incrementAndGet()
            onPageMiss?.invoke(path, why)
            return KidAppBrokenInstall.pageMissing()
        }
        val code = CODE_EXT.any { path.endsWith(it) }
        if (code && refuseCodeMisses) {
            refused.incrementAndGet()
            onCodeMiss?.invoke(path, why, true)
            return notFound()
        }
        network.incrementAndGet()
        if (networkRequests.size < NETWORK_LOG_MAX) {
            networkRequests.add(Triple(android.os.SystemClock.elapsedRealtime(), path, why))
        }
        if (code) onCodeMiss?.invoke(path, why, false) else onAssetMiss?.invoke(path, why)
        return null
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))).apply {
        setStatusCodeAndReasonPhrase(404, "Not Found")
        responseHeaders = mapOf("Cache-Control" to "no-store", "X-Dashie-Kid-Bundle" to "refused")
    }

    /** Pure enough to test: the answer for one request, or null for the network. */
    fun respond(url: Uri, method: String?, navigation: Boolean = false): WebResourceResponse? {
        val file = entryFor(url, method)
            ?: return miss(url, if (method != null && !method.equals("GET", ignoreCase = true)) method else "not-in-manifest", navigation)
        if (!ready()) return miss(url, "not-verified", navigation)
        return try {
            val textual = file.mime.startsWith("text/") || file.mime == "application/json" || file.mime == "image/svg+xml"
            WebResourceResponse(file.mime, if (textual) "utf-8" else null, source.open(file)).apply {
                setStatusCodeAndReasonPhrase(200, "OK")
                responseHeaders = mapOf("Cache-Control" to "no-store", "X-Dashie-Kid-Bundle" to manifest.version.toString())
            }.also { served.incrementAndGet() }
        } catch (e: Exception) {
            Log.w(TAG, "DROP: KIDBUNDLE could not open ${file.path} (${e.message}) - network for it")
            miss(url, "unreadable", navigation)
        }
    }

    /** The manifest entry this request maps to, or null. GET only, same origin only, the query ignored. */
    fun entryFor(url: Uri, method: String?): KidBundleFile? {
        if (method != null && !method.equals("GET", ignoreCase = true)) return null
        if (originOf(url) != manifest.origin) return null
        return manifest.file(url.path ?: return null)
    }

    companion object {
        private const val TAG = "KidBundleServer"
        private const val NETWORK_LOG_MAX = 40
        private val CODE_EXT = listOf(".js", ".mjs", ".css", ".html")

        fun originOf(u: Uri): String? {
            val scheme = u.scheme ?: return null
            val host = u.host ?: return null
            return "$scheme://$host${if (u.port > 0) ":${u.port}" else ""}"
        }
    }
}
