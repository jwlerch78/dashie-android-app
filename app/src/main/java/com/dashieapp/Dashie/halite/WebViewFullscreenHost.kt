package com.dashieapp.Dashie.halite

import android.app.Activity
import android.graphics.Color
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * Hosts the view a WebView hands over when page content requests fullscreen
 * (`element.requestFullscreen()` - e.g. the webrtc-camera card's fullscreen button,
 * a <video> fullscreen control). GitHub #26.
 *
 * Without this, WebChromeClient.onShowCustomView had no override anywhere in the app,
 * so every fullscreen request was silently refused: the button did nothing in Dashie
 * while working in Chrome. The kiosk shell already grants the frame permission
 * (`allowfullscreen allow="fullscreen…"` on #ha-content), so the native host was the
 * only missing piece.
 *
 * The custom view is laid over the whole window on a black backing and the system bars
 * are hidden; exiting (the page's own exit button, `document.exitFullscreen()`, or a
 * second request) restores the previous bar state.
 */
class WebViewFullscreenHost(private val activity: Activity) {

    companion object {
        private const val TAG = "WebViewFullscreen"
    }

    private var container: FrameLayout? = null
    private var callback: WebChromeClient.CustomViewCallback? = null

    /** Were the system bars visible BEFORE fullscreen? Restore exactly that - a kiosk
     *  dashboard is usually already immersive, and must not get its bars back on exit. */
    private var barsWereVisible = false

    val isShowing: Boolean get() = container != null

    fun show(view: View, cb: WebChromeClient.CustomViewCallback) {
        if (container != null) {
            // Already fullscreen: the contract is to refuse the second view immediately.
            Log.w(TAG, "DROP: fullscreen requested while already fullscreen - refusing the new view")
            cb.onCustomViewHidden()
            return
        }
        val decor = activity.window?.decorView as? ViewGroup
        if (decor == null) {
            Log.w(TAG, "DROP: no window decor view - fullscreen request refused")
            cb.onCustomViewHidden()
            return
        }

        val frame = FrameLayout(activity).apply {
            setBackgroundColor(Color.BLACK)
            addView(view, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        decor.addView(frame, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        container = frame
        callback = cb
        barsWereVisible = ViewCompat.getRootWindowInsets(decor)
            ?.isVisible(WindowInsetsCompat.Type.systemBars()) ?: false
        setSystemBarsHidden(true)
        Log.i(TAG, "FULLSCREEN: entered (custom view shown)")
        PersistentLog.info("WEBVIEW", "FULLSCREEN: entered")
    }

    fun hide() {
        val frame = container ?: return
        (frame.parent as? ViewGroup)?.removeView(frame)
        frame.removeAllViews()
        container = null
        if (barsWereVisible) setSystemBarsHidden(false)
        val cb = callback
        callback = null
        // Tell the WebView we are done, so the page leaves its fullscreen state too.
        try { cb?.onCustomViewHidden() } catch (e: Exception) {
            Log.w(TAG, "onCustomViewHidden threw: ${e.message}")
        }
        Log.i(TAG, "FULLSCREEN: exited")
        PersistentLog.info("WEBVIEW", "FULLSCREEN: exited")
    }

    private fun setSystemBarsHidden(hidden: Boolean) {
        val window = activity.window ?: return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
