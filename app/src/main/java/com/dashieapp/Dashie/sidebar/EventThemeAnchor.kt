package com.dashieapp.Dashie.sidebar

import android.graphics.Rect
import android.util.Log
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Where the header's game-day banner sits, as the webapp reports it when a household taps or D-pad-selects
 * the banner to open the Event Theme chooser (John via Y, 2026-09-13; joint A/Y structure approved by O).
 *
 * ── THE SHAPE (JS_KOTLIN_CONTRACTS; keys pinned by EventThemeAnchorTest and Y's JS test) ──
 * `{ left, top, width, height, dpr }` — the header slot's rect in CSS px, relative to the WebView, plus
 * `window.devicePixelRatio`. The method name `openEventThemeChooser` is gated by `lint:bridge-methods`.
 *
 * ── Why the web sends `dpr` rather than native assuming it ──
 * CSS px → window px is `css × dpr + the WebView's offset in the window`. Density and DPR agree on the
 * devices measured so far, but Display Size and the TV boost change native chrome, not the page, so
 * assuming would put the modal in the wrong place exactly on the non-default configurations O asked to be
 * proven. Taking both numbers from the page is the one conversion that cannot drift.
 */
data class EventThemeAnchor(
    val left: Double,
    val top: Double,
    val width: Double,
    val height: Double,
    val dpr: Double,
) {
    /** The banner's rect in WINDOW pixels, given the WebView's `getLocationInWindow`. */
    fun toWindowRect(webViewX: Int, webViewY: Int): Rect {
        val l = webViewX + (left * dpr).roundToInt()
        val t = webViewY + (top * dpr).roundToInt()
        return Rect(l, t, l + (width * dpr).roundToInt(), t + (height * dpr).roundToInt())
    }

    fun describe(): String = "{left=$left top=$top width=$width height=$height dpr=$dpr}"

    companion object {
        private const val TAG = "EventThemeAnchor"

        /** The keys the webapp sends. */
        val KEYS = listOf("left", "top", "width", "height", "dpr")

        /**
         * @return the anchor, or null with a named `DROP:` — a chooser placed from a guessed rect would open
         *   somewhere the household is not looking, which is worse than not opening.
         */
        fun fromJson(raw: String?): EventThemeAnchor? {
            val o = try {
                JSONObject(raw ?: "")
            } catch (e: Exception) {
                Log.w(TAG, "DROP: EVENTTHEME header anchor is not a JSON object ($raw) - chooser not opened")
                return null
            }
            fun num(key: String): Double? =
                if (!o.has(key) || o.isNull(key)) null
                else o.optDouble(key).takeIf { !it.isNaN() && !it.isInfinite() }
            val left = num("left")
            val top = num("top")
            val width = num("width")
            val height = num("height")
            val dpr = num("dpr")
            if (left == null || top == null || width == null || height == null || dpr == null ||
                width <= 0 || height <= 0 || dpr <= 0
            ) {
                Log.w(TAG, "DROP: EVENTTHEME header anchor has missing or invalid keys (need $KEYS, got $raw) - chooser not opened")
                return null
            }
            return EventThemeAnchor(left, top, width, height, dpr)
        }
    }
}
