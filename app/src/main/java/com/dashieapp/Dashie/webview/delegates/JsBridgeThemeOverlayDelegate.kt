package com.dashieapp.Dashie.webview.delegates

import android.util.Log
import com.dashieapp.Dashie.halite.theming.overlay.ThemeOverlayPayload

/**
 * `DashieNative.setThemeOverlay(json)` — the theme overlay's moving GIFs handed to the native layer
 * (contract row 184; JS caller `theme-overlay-native-payload.js` `handToNative`).
 *
 * 🔴 THE RETURN VALUE IS THE CONTRACT. JS takes the movers out of the DOM only when this returns `true`,
 * so `true` means "parsed AND the draw is queued" — never "received". Every other outcome is `false` and
 * the WebView keeps drawing the family exactly as before. `''` clears.
 */
class JsBridgeThemeOverlayDelegate {

    /** Set by ThemeOverlayWiring per bridge. Returns whether the payload (null = clear) was queued. */
    var onSetThemeOverlay: ((ThemeOverlayPayload?) -> Boolean)? = null

    fun setThemeOverlay(json: String): Boolean {
        val handler = onSetThemeOverlay ?: run {
            Log.w(TAG, "DROP: native-overlay setThemeOverlay before wiring; JS keeps drawing in the WebView")
            return false
        }
        if (json.isBlank()) return handler(null)
        val payload = ThemeOverlayPayload.parse(json) ?: return false   // parse() logged the DROP
        return handler(payload).also { queued ->
            if (!queued) Log.w(TAG, "DROP: native-overlay ${payload.family} could not be queued; JS keeps drawing it")
        }
    }

    private companion object {
        const val TAG = "NativeThemeOverlay"
    }
}
