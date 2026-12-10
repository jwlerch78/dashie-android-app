package com.dashieapp.Dashie.halite.theming.overlay

import android.app.Activity
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.Disposable
import coil.request.ImageRequest
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.widgets.NativeWidgetVisibilityGate

/**
 * Owns the native theme-overlay layer (`themeOverlayLayer` in activity_main.xml — directly above
 * `widgetContainer`, so it draws over the WebView AND the native photo/weather widgets, and under the
 * sidebar, Control Center, dialogs and screensaver). John, 2026-10-06: *"I'm not seeing the circle ghosts
 * in practice over the kotlin widgets."* Plan: `.reference/build-plans/20261006_NATIVE_THEME_OVERLAY.md`.
 *
 * What it does NOT decide, on purpose: the theme-animations setting and the `low` animation level. JS
 * applies both before it calls (`offerToNative`), so reading them here would be a second copy of the rule.
 *
 * Markers: `NATIVE-OVERLAY apply|show|clear|paused|resumed`, and `DROP: native-overlay` for a GIF that
 * will not load. The layer is an AutoHideFrameLayout, so it is GONE between shows and never occludes the
 * WebView's video layers while empty.
 */
class NativeThemeOverlayManager(
    private val activity: Activity,
    private val gate: NativeWidgetVisibilityGate,
    /** Screen asleep or screensaver up — nothing is attached or decoded in the dark. */
    private val isDark: () -> Boolean,
    /** The pinned sidebar's width in px (0 when unpinned, hidden or portrait): the overlay box's left edge. */
    private val sidebarOffsetPx: () -> Int
) {
    private val handler = Handler(Looper.getMainLooper())
    private val layer: FrameLayout? = activity.findViewById(R.id.themeOverlayLayer)
    private val root: View? = activity.findViewById(R.id.rootLayout)
    private val loader by lazy {
        ImageLoader.Builder(activity).components {
            if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
        }.build()
    }

    private var sequencer: ThemeOverlaySequencer? = null
    private val drawables = mutableMapOf<String, Drawable>()
    private val loads = mutableListOf<Disposable>()

    init {
        if (layer == null) Log.w(TAG, "DROP: native-overlay layer missing from the layout; setThemeOverlay will refuse")
        else gate.register(layer, NativeWidgetVisibilityGate.WidgetKind.OVERLAY_FULL_ONLY, dimmable = false)
        // A new page does not know this layer was drawing, so it will never send '' — clear on every load.
        gate.addTopLevelNavigationListener { clear("navigation") }
    }

    /**
     * From the bridge thread. True only when the draw is actually queued on the UI thread — JS withholds
     * the movers from the DOM on the strength of that true, so a true that cannot draw loses them.
     */
    fun submit(payload: ThemeOverlayPayload?): Boolean {
        if (layer == null || root == null) return false
        return handler.post { if (payload == null) clear("cleared by JS") else apply(payload) }
    }

    private fun apply(payload: ThemeOverlayPayload) {
        clear("replaced", log = false)
        Log.i(TAG, "NATIVE-OVERLAY apply family=${payload.family} elements=${payload.elements.keys}")
        for (el in payload.elements.values) {
            loads += loader.enqueue(ImageRequest.Builder(activity).data(el.src).target(
                onSuccess = { d -> drawables[el.id] = d },
                onError = { Log.w(TAG, "DROP: native-overlay ${payload.family} ${el.id} did not load (${el.src}); its turn is skipped") }
            ).build())
        }
        sequencer = ThemeOverlaySequencer(
            payload, handler,
            isLoaded = { it in drawables },
            canShow = { !isDark() && gate.shouldShowFull() && !gate.isDimmedNow() },
            show = ::showElement,
            onPauseChanged = { paused -> Log.i(TAG, "NATIVE-OVERLAY ${if (paused) "paused" else "resumed"} family=${payload.family}") }
        ).also { it.start() }
    }

    private fun showElement(el: ThemeOverlayPayload.Element): ThemeOverlaySequencer.Shown {
        val layer = layer!!
        val root = root!!
        val offset = sidebarOffsetPx().coerceIn(0, root.width)
        (layer.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            if (lp.leftMargin != offset) { lp.leftMargin = offset; layer.layoutParams = lp }
        }
        val geometry = OverlayGeometry(root.width, root.height, root.width - offset, root.height, activity.resources.displayMetrics.density)
        val mover = ThemeOverlayMover(layer, el, drawables.getValue(el.id), geometry)
        val (x, y) = mover.show()
        Log.i(TAG, "NATIVE-OVERLAY show id=${el.id} x=$x y=$y box=${geometry.boxW}x${geometry.boxH}+$offset gif=${mover.intrinsic}")
        handler.postDelayed({ Log.d(TAG, "NATIVE-OVERLAY probe id=${el.id} ${mover.probe()}") }, PROBE_MS)
        return ThemeOverlaySequencer.Shown { immediate -> mover.hide(immediate) }
    }

    /** Main thread. Stops the walk, cancels loads, empties the layer (which then goes GONE). */
    fun clear(reason: String, log: Boolean = true) {
        val was = sequencer != null
        sequencer?.stop()
        sequencer = null
        loads.forEach { it.dispose() }
        loads.clear()
        drawables.clear()
        layer?.removeAllViews()
        if (log && was) Log.i(TAG, "NATIVE-OVERLAY clear reason=$reason")
    }

    private companion object {
        const val TAG = "NativeThemeOverlay"
        const val PROBE_MS = 1000L
    }
}
