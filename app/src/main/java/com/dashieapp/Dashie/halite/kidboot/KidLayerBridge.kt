package com.dashieapp.Dashie.halite.kidboot

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.JavascriptInterface

/**
 * The kid fast layer's OWN bridge, installed as `window.KidLayer` on the layer's WebView only
 * (js/kid-entry/kid-layer-support.js `kidLayerBridge`). Deliberately narrow — three reports and nothing that
 * acts: every tap that must DO something (Parents, Sleep, a chore) is held in the page and replayed by the
 * dashboard after the handover, through the dashboard's own paths. The layer never gets `DashieNative`.
 *
 * JavascriptInterface calls arrive on a binder thread; each is posted to the main thread, carrying the time it
 * ARRIVED. Stamping on the main thread instead would add the main-thread stall to every mark (CL's first
 * vc290 run read `js-start` through exactly that stall).
 */
class KidLayerBridge(private val sink: Sink) {

    interface Sink {
        /** [at] is SystemClock.elapsedRealtime() when the call ARRIVED (binder thread), not when it was handled. */
        fun onMark(label: String, at: Long)
        fun onPainted(what: String, at: Long)
        fun onAbandon(reason: String)
    }

    private val main = Handler(Looper.getMainLooper())

    /** A boot mark from the layer's JS, recorded on the DashieBoot clock. */
    @JavascriptInterface
    fun mark(label: String) {
        val at = SystemClock.elapsedRealtime()
        val l = label.take(MAX_LEN)
        main.post { sink.onMark(l, at) }
    }

    /** Something true is on screen (or rendered one tap away): 'menu', 'picker' or 'chores'. */
    @JavascriptInterface
    fun painted(what: String) {
        val at = SystemClock.elapsedRealtime()
        val w = what.take(MAX_LEN)
        main.post { sink.onPainted(w, at) }
    }

    /** The layer cannot paint anything true; take it down (a DROP). */
    @JavascriptInterface
    fun abandon(reason: String) {
        val r = reason.take(MAX_LEN)
        main.post { sink.onAbandon(r) }
    }

    companion object {
        const val JS_NAME = "KidLayer"
        private const val MAX_LEN = 200
    }
}
