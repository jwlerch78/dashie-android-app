package com.dashieapp.Dashie.halite.diagnostics

import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Knows whether a WebView that was reloaded or recreated WHILE THE SCREENSAVER
 * WAS COVERING IT actually went on to paint — and repairs it before the user
 * ever looks.
 *
 * Why this exists: the stealth/scheduled refresh deliberately destroys and
 * recreates the WebView behind the screensaver, because a recreate is the only
 * way to release Chromium's GPU textures (MainMemoryManager.Callbacks). The
 * recreate then declares itself finished on a FIXED TIMER — nothing checks that
 * the new WebView ever drew a frame. When it did not, the user discovers it by
 * waking the tablet to a black dashboard (GitHub #16), and the only repair they
 * have is reloading by hand.
 *
 * The signal is [android.webkit.WebViewClient.onPageCommitVisible], which fires
 * when Chromium commits the first frame of a page. Three properties make it the
 * right one here:
 *  - it is a NATIVE callback, so it works while the screensaver overlay covers
 *    the screen. No pixels to read, no lifting the overlay to look underneath.
 *  - it reports PAINT, not load. `onPageFinished` already tells us the document
 *    loaded; in this bug it loads fine and still never draws.
 *  - API 23+, so it covers every device we ship to — including the API 25 Fire
 *    TV class, where PixelCopy measurement is unavailable entirely.
 *
 * ⚠️ onPageCommitVisible proves A frame was committed, NOT that every composited
 * layer rasterised. A camera card on its own texture can still be black while the
 * page as a whole has committed. This is a strong signal, not a complete one —
 * [BlankScreenWatchdog]'s post-reveal pixel check stays as the backstop.
 */
class FirstPaintWatchdog(
    private val handler: Handler = Handler(Looper.getMainLooper())
) {
    companion object {
        private const val TAG = "FirstPaintWatchdog"

        /**
         * How long a load may go without committing a frame before we treat it as
         * failed and repair. Generous on purpose: nobody is watching, so a slow
         * dashboard must never be mistaken for a dead one.
         */
        const val PAINT_DEADLINE_MS = 8_000L
    }

    /**
     * A load that started under the screensaver never painted. Repair here — the
     * screen is still covered, so whatever this does is invisible to the user.
     */
    var onPaintMissing: (() -> Unit)? = null

    @Volatile private var occluded = false
    @Volatile private var awaitingPaint = false
    private var deadline: Runnable? = null

    fun onScreensaverActive() { occluded = true }

    fun onScreensaverRevealed() {
        occluded = false
        // The window for an invisible repair has closed; the post-reveal pixel
        // check owns it from here.
        disarm("revealed")
    }

    /**
     * A page load started. Only arms while the screensaver is covering the
     * dashboard: that is the only case where a missing first paint is both
     * invisible to the user AND repairable before they see it.
     */
    fun onLoadStarted(url: String?) {
        if (!occluded) return
        disarm("superseded")
        awaitingPaint = true
        val r = Runnable {
            if (!awaitingPaint) return@Runnable
            awaitingPaint = false
            deadline = null
            val msg = "PAINT_MISSING: no first frame ${PAINT_DEADLINE_MS}ms after a load " +
                "under the screensaver — repairing while still hidden"
            Log.w(TAG, msg)
            DiagnosticBuffer.warn("BLANK", msg)
            PersistentLog.warn("BLANK", msg)
            onPaintMissing?.invoke()
        }
        deadline = r
        handler.postDelayed(r, PAINT_DEADLINE_MS)
        Log.i(TAG, "armed: load under screensaver, awaiting first paint (url=${url?.take(60)})")
    }

    /** Chromium committed the first frame — this WebView is drawing. */
    fun onFirstPaint(url: String?) {
        if (!awaitingPaint) return
        disarm("painted")
        val msg = "First paint committed while occluded — dashboard will be ready at wake"
        Log.i(TAG, "$msg (url=${url?.take(60)})")
        PersistentLog.info("BLANK", msg)
    }

    private fun disarm(reason: String) {
        deadline?.let { handler.removeCallbacks(it) }
        deadline = null
        if (awaitingPaint) {
            awaitingPaint = false
            Log.i(TAG, "disarmed ($reason)")
        }
    }
}
