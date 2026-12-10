package com.dashieapp.Dashie.halite.theming.overlay

import android.animation.ObjectAnimator
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayload.Element
import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayload.Length
import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayloadKeys.MovementType
import kotlin.random.Random

/**
 * The sizes a payload length is resolved against — the same boxes the CSS uses.
 * `vw`/`vh` are the WebView viewport (the root); `pct` is the overlay BOX's own axis, which starts at the
 * pinned sidebar's edge (`.theme-overlay { left: var(--native-sidebar-offset) }`); `px` is a CSS px = dp.
 */
data class OverlayGeometry(
    val viewportW: Int, val viewportH: Int,
    val boxW: Int, val boxH: Int,
    val density: Float
) {
    fun resolve(l: Length, boxAxis: Int): Float =
        (l.vw * viewportW / 100 + l.vh * viewportH / 100 + l.pct * boxAxis / 100 + l.px * density).toFloat()
}

/**
 * One shown GIF: an ImageView in the overlay layer, faded in, translated once, faded out, removed.
 * A port of `theme-overlay-element-creator.js` (applyPosition / applyMovement) and the show/hide half of
 * `showRotationElement`: a 0.5 s opacity fade each way, a one-shot movement that holds its end position,
 * and a variable axis re-rolled on every show. Never clickable or focusable — taps and d-pad pass through.
 */
class ThemeOverlayMover(
    private val layer: FrameLayout,
    private val element: Element,
    /** Named `gif`, NOT `drawable`: inside `ImageView(...).apply {}` a bare `drawable` is the ImageView's OWN
     *  (null) property, which is how vc328-vc330 attached an empty view on every show. */
    private val gif: Drawable,
    private val geometry: OverlayGeometry
) {
    private var view: ImageView? = null
    private var movement: ObjectAnimator? = null

    /** The drawable's reported intrinsic size at the last show ("-1x-1" = it reported none), for the marker. */
    var intrinsic: String = "?"
        private set

    /** Adds the view and starts it. Returns the resolved top-left, for the show marker. */
    fun show(): Pair<Int, Int> {
        val g = geometry
        val p = element.position
        val x = p.xRange?.let { (randomIn(it.min, it.max) * g.boxW / 100).toFloat() } ?: g.resolve(p.x!!, g.boxW)
        val y = p.yRange?.let { (randomIn(it.min, it.max) * g.boxH / 100).toFloat() } ?: g.resolve(p.y!!, g.boxH)
        val width = g.resolve(element.width, g.boxW).toInt().coerceAtLeast(1)
        // Height from the GIF's own aspect, explicitly. NOT adjustViewBounds + WRAP_CONTENT: on the Fire TV
        // (API 25, Coil's GifDecoder) that measured 92 x 0 — the marker fired and nothing was visible.
        // A drawable that reports no size gets a square box rather than a zero one.
        val iw = gif.intrinsicWidth
        val ih = gif.intrinsicHeight
        val height = if (iw > 0 && ih > 0) (width.toLong() * ih / iw).toInt().coerceAtLeast(1) else width
        intrinsic = "${iw}x$ih"

        val iv = ImageView(layer.context).apply {
            setImageDrawable(gif)
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = 0f
        }
        layer.addView(iv, FrameLayout.LayoutParams(width, height).apply {
            leftMargin = x.toInt()
            topMargin = y.toInt()
        })
        view = iv
        (gif as? Animatable)?.start()
        iv.animate().alpha(1f).setStartDelay(FADE_IN_DELAY_MS).setDuration(FADE_MS).start()

        val m = element.movement
        if (m.type != MovementType.NONE && m.distance != null) {
            val horizontal = m.type == MovementType.LEFT || m.type == MovementType.RIGHT
            val distance = g.resolve(m.distance, if (horizontal) g.boxW else g.boxH)
            val signed = if (m.type == MovementType.LEFT || m.type == MovementType.UP) -distance else distance
            movement = ObjectAnimator.ofFloat(iv, if (horizontal) View.TRANSLATION_X else View.TRANSLATION_Y, 0f, signed).apply {
                duration = (m.durationS * 1000).toLong()
                interpolator = m.bezier?.let { PathInterpolator(it[0], it[1], it[2], it[3]) } ?: LinearInterpolator()
                start()
            }
        }
        return x.toInt() to y.toInt()
    }

    /** Fade out where it stands, then remove. [immediate] skips the fade (clear / teardown). */
    fun hide(immediate: Boolean = false) {
        val iv = view ?: return
        view = null
        val finish = {
            movement?.cancel()
            (gif as? Animatable)?.stop()
            layer.removeView(iv)
        }
        iv.animate().cancel()
        if (immediate) finish() else iv.animate().alpha(0f).setStartDelay(0).setDuration(FADE_MS).withEndAction(finish).start()
    }

    /** What is actually on screen, for the `NATIVE-OVERLAY probe` line a second into a show — the marker
     *  alone said "shown" on the Fire TV while nothing was visible, so the draw state is logged too. */
    fun probe(): String {
        val iv = view ?: return "gone"
        val d = iv.drawable
        return "alpha=${iv.alpha} shown=${iv.isShown} attached=${iv.isAttachedToWindow} view=${iv.width}x${iv.height} " +
            "drawable=${d?.javaClass?.simpleName} bounds=${d?.bounds?.toShortString()} running=${(d as? Animatable)?.isRunning} " +
            "layer=${layer.visibility}/${layer.alpha}/${layer.width}x${layer.height} hw=${iv.isHardwareAccelerated}"
    }

    private fun randomIn(min: Double, max: Double) = if (max > min) Random.nextDouble(min, max) else min

    private companion object {
        const val FADE_MS = 500L
        const val FADE_IN_DELAY_MS = 10L
    }
}
