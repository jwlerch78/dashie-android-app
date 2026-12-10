package com.dashieapp.Dashie.sidebar

import android.util.Log
import org.json.JSONObject

/**
 * The birthday the Event Theme chooser can clear (John, 2026-10-08: "Clear birthday theme" in the drop-down), parsed off
 * the theme payload the webapp already pushes (`theme-applier.js syncAndroidSidebarThemeColors` →
 * `DashieNative.setSidebarThemeColors`), beside [EventThemeState].
 *
 * ── THE PAYLOAD (contract row 14; gated by `lint:theme-payload`) ──
 * `occasion: { family, names: [..] }` or `null`.
 *  - `null`  ⇒ no occasion birthday is PAINTED (none today, already cleared, or a hand-picked Birthday theme) ⇒ no row.
 *  - absent  ⇒ a web bundle older than this control ⇒ no row (the pre-feature behaviour).
 *
 * Native never decides what clearing means: the row calls `window.dashieOccasion.clearToday()` and the web controller
 * removes or skips (`occasion-theme-controller.js clearToday`), repaints, and pushes a payload with `occasion: null`.
 *
 * BUNDLE-EXEMPT: dashieOccasion — full-mode only. The kiosk bundle ships no birthday code, so its payload never carries
 * `occasion` and the row never shows there.
 */
data class EventThemeOccasion(
    /** e.g. `birthday-pink`. */
    val family: String,
    /** Whose birthday, latest touch first — the web's order; possibly empty. */
    val names: List<String>,
) {
    companion object {
        private const val TAG = "EventThemeOccasion"
        const val PAYLOAD_KEY = "occasion"

        fun fromThemePayload(json: JSONObject): EventThemeOccasion? {
            if (!json.has(PAYLOAD_KEY) || json.isNull(PAYLOAD_KEY)) return null
            val o = json.optJSONObject(PAYLOAD_KEY)
            if (o == null) {
                Log.w(TAG, "DROP: EVENTTHEME payload '$PAYLOAD_KEY' is not an object - no Clear birthday row")
                return null
            }
            // ⚠️ isNull before optString: org.json returns the STRING "null" for a JSON null.
            val family = if (o.isNull("family")) null else o.optString("family").takeIf { it.isNotBlank() }
            if (family == null) {
                Log.w(TAG, "DROP: EVENTTHEME payload '$PAYLOAD_KEY' has no family - no Clear birthday row")
                return null
            }
            val names = mutableListOf<String>()
            o.optJSONArray("names")?.let { arr ->
                for (i in 0 until arr.length()) {
                    if (!arr.isNull(i)) arr.optString(i).takeIf { it.isNotBlank() }?.let(names::add)
                }
            }
            return EventThemeOccasion(family, names)
        }
    }
}
