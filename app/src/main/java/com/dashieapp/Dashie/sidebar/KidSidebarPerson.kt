package com.dashieapp.Dashie.sidebar

import android.util.Log
import org.json.JSONObject

/**
 * Who is acting on a kid tablet, as the sidebar's avatar shows it (John, 2026-10-07: "use the kid's avatar in the
 * top left (their color and initial) with their name written below it").
 *
 * Built ONLY from JS's `DashieNative.setKidSidebarPerson(json)` (contract row 190): js/shared/kid-tablet/
 * kid-sidebar-person.js sends `{name, initial, color, ink}` computed by kid-avatar.js, the same values every web
 * avatar uses. Nothing here derives a color or an ink, so the native circle cannot drift from the web ones.
 */
data class KidSidebarPerson(val name: String, val initial: String, val color: Int, val ink: Int) {
    companion object {
        private const val TAG = "KidSidebarPerson"

        /** null for an empty person (nobody acting: the generic icon) or anything unreadable (logged DROP). */
        fun parse(json: String?): KidSidebarPerson? {
            if (json.isNullOrBlank()) return null
            return try {
                val o = JSONObject(json)
                val initial = o.optString("initial", "")
                val color = o.optString("color", "")
                if (initial.isEmpty() || color.isEmpty()) return null
                KidSidebarPerson(
                    name = o.optString("name", ""),
                    initial = initial,
                    color = android.graphics.Color.parseColor(color),
                    ink = android.graphics.Color.parseColor(o.optString("ink", "#FFFFFF").ifEmpty { "#FFFFFF" })
                )
            } catch (e: Exception) {
                Log.w(TAG, "DROP: KIDSIDEBAR unreadable person '$json' - keeping the generic icon (${e.message})")
                null
            }
        }
    }
}
