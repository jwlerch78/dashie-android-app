package com.dashieapp.Dashie.sidebar

import android.util.Log
import org.json.JSONObject

/**
 * The weather under the kid sidebar's clock (R5, John 2026-10-11: "put the weather down below the time at the top of
 * the sidebar, but possibly it needs to be a little smaller").
 *
 * Built ONLY from JS's `DashieNative.setKidSidebarWeather(json)` (contract row "KID SIDEBAR WEATHER"):
 * js/shared/kid-tablet/kid-sidebar-weather.js sends `{temp, icon}` - THE SAME reading the web's weather chip shows
 * (kid-weather-chip.js). One source, so the sidebar and a page can never show two temperatures; the screensaver's
 * own WeatherDataProvider is deliberately not used here.
 */
data class KidSidebarWeather(val temp: Int, val icon: String) {
    /** "61°". The icon is drawn on its own line below, larger (John 10-13), so it is not part of this text. */
    fun tempText(): String = "$temp°"

    companion object {
        private const val TAG = "KidSidebarWeather"

        /** null for an empty payload (no weather: the line hides) or anything unreadable (logged DROP). */
        fun parse(json: String?): KidSidebarWeather? {
            if (json.isNullOrBlank()) return null
            return try {
                val o = JSONObject(json)
                val t = o.optDouble("temp", Double.NaN)
                if (t.isNaN() || t.isInfinite()) {
                    Log.w(TAG, "DROP: KIDSIDEBAR weather without a temperature '$json' - the line hides")
                    return null
                }
                KidSidebarWeather(Math.round(t).toInt(), o.optString("icon", "").take(4))
            } catch (e: Exception) {
                Log.w(TAG, "DROP: KIDSIDEBAR unreadable weather '$json' - the line hides (${e.message})")
                null
            }
        }
    }
}
