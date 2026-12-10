package com.dashieapp.Dashie.sidebar

import android.util.Log
import org.json.JSONObject

/**
 * Today's holiday, for the "Change today's theme" list's holiday row (A, John 2026-11-18: "Holiday row + one 'off'"),
 * parsed off the theme payload the webapp already pushes (`theme-applier.js syncAndroidSidebarThemeColors` →
 * `DashieNative.setSidebarThemeColors`), beside [EventThemeState] and [EventThemeOccasion].
 *
 * ── THE PAYLOAD (contract row 14; gated by `lint:theme-payload`) ──
 * `holiday: { id, family, name, color, offToday, painted }` or `null`.
 *  - present while a holiday is SCHEDULED today, painted or not: held under a game day or a birthday, or turned off for
 *    today. So the row stays and the household can pick it back.
 *  - `painted` ⇒ it is what is on screen (the row's check). `offToday` ⇒ the household chose "No theme today".
 *  - `null`  ⇒ no holiday today (or holiday themes are off) ⇒ no row.
 *  - absent  ⇒ a web bundle older than this row ⇒ no row (the pre-feature behaviour).
 *
 * Native never decides: the row calls `window.dashieThemeToday.chooseHoliday()` (js/ui/themes/theme-today.js).
 */
data class EventThemeHoliday(
    val id: String,
    val family: String,
    /** "Thanksgiving" - the web's name for it. */
    val name: String,
    /** `#rrggbb` chip colour, or null. */
    val color: String?,
    val offToday: Boolean,
    val painted: Boolean,
) {
    companion object {
        private const val TAG = "EventThemeHoliday"
        const val PAYLOAD_KEY = "holiday"

        fun fromThemePayload(json: JSONObject): EventThemeHoliday? {
            if (!json.has(PAYLOAD_KEY) || json.isNull(PAYLOAD_KEY)) return null
            val o = json.optJSONObject(PAYLOAD_KEY)
            if (o == null) {
                Log.w(TAG, "DROP: THEMETODAY payload '$PAYLOAD_KEY' is not an object - no holiday row")
                return null
            }
            // ⚠️ isNull before optString: org.json returns the STRING "null" for a JSON null.
            fun str(k: String): String? = if (!o.has(k) || o.isNull(k)) null else o.optString(k).takeIf { it.isNotBlank() }
            val id = str("id")
            val family = str("family")
            if (id == null || family == null) {
                Log.w(TAG, "DROP: THEMETODAY payload '$PAYLOAD_KEY' has no id/family - no holiday row")
                return null
            }
            return EventThemeHoliday(
                id = id, family = family, name = str("name") ?: family.replaceFirstChar { it.uppercase() },
                color = str("color"), offToday = o.optBoolean("offToday", false), painted = o.optBoolean("painted", false),
            )
        }
    }
}
