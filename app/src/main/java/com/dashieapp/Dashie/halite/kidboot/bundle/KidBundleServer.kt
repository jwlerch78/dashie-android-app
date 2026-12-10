package com.dashieapp.Dashie.halite.kidboot.bundle

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * The kid layer's WebViewClient when a verified DOWNLOADED bundle is active (plan §1.3): a thin wrapper that asks
 * [KidBundleResponder] (the answer for one request, shared with Dashie Kids' asset source) and adds the re-hash
 * gate a downloaded set needs. The page itself is served too, so `loadUrl` is unchanged.
 *
 * 🔴 NOTHING is served until [filesVerified] says the whole set re-hashed clean. Requests arrive on WebView
 * background threads, so each waits for that (it normally finishes while the WebView is still starting). A
 * failed check serves NOTHING — never a mix of stored and network files — and says so once, loudly.
 */
class KidBundleServer(
    private val loaded: KidBundleStore.Loaded,
    private val filesVerified: Future<String?>,
    private val onVerifyFailed: (String) -> Unit,
) : WebViewClient() {

    @Volatile private var verdict: Boolean? = null

    private val responder = KidBundleResponder(loaded.manifest, KidBundleSource.stored(loaded.filesDir), ::ready)

    val served get() = responder.served
    val network get() = responder.network
    val networkRequests get() = responder.networkRequests

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        val url = request?.url ?: return null
        return respond(url, request.method)
    }

    fun respond(url: Uri, method: String?): WebResourceResponse? = responder.respond(url, method)

    fun entryFor(url: Uri, method: String?): KidBundleFile? = responder.entryFor(url, method)

    private fun ready(): Boolean {
        verdict?.let { return it }
        synchronized(this) {
            verdict?.let { return it }
            val problem = try {
                filesVerified.get(VERIFY_WAIT_MS, TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
                "verification did not finish: ${e.javaClass.simpleName}"
            }
            val ok = problem == null
            verdict = ok
            if (!ok) onVerifyFailed(problem!!)
            return ok
        }
    }

    companion object {
        private const val VERIFY_WAIT_MS = 4000L

        fun originOf(u: Uri): String? = KidBundleResponder.originOf(u)
    }
}
