package com.dashieapp.Dashie.halite.kidboot.bundle

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.dashieapp.Dashie.halite.diagnostics.BootPerf
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The layer's client when no bundle is served (network mode). It changes NOTHING about loading — it intercepts
 * no request — and only marks the window between `kid-layer:loadUrl` and the first paint, which a bare
 * WebViewClient left blind (O, 10-09: a paint-timeout abandon could not show whether /kid/index.html was even
 * requested). Marks: `kid-layer:page-started`, `kid-layer:first-request <path>`, `kid-layer:page-finished`;
 * a main-frame load error is a `DROP: KIDBOOT`.
 */
class KidLayerNetworkClient : WebViewClient() {

    private val main = Handler(Looper.getMainLooper())
    private val firstRequest = AtomicBoolean(false)

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        BootPerf.mark("kid-layer:page-started")
    }

    /** A background thread: stamp here, log on the main thread (as KidLayerBridge does). Always returns null. */
    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        if (firstRequest.compareAndSet(false, true)) {
            val at = SystemClock.elapsedRealtime()
            val path = request?.url?.path.orEmpty()
            main.post { BootPerf.markAt("kid-layer:first-request $path", at) }
        }
        return null
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        BootPerf.mark("kid-layer:page-finished")
    }

    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
        if (request?.isForMainFrame != true) return
        Log.w(TAG, "DROP: KIDBOOT layer page failed to load: ${error?.errorCode} ${error?.description}")
    }

    override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
        if (request?.isForMainFrame != true) return
        Log.w(TAG, "DROP: KIDBOOT layer page HTTP ${errorResponse?.statusCode}")
    }

    private companion object {
        const val TAG = "KidFastLayer"
    }
}
