package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences

/**
 * Light/Dark Mode's LOCAL state (A, 11-18), split from the synced [DarkModeSchedulePreferences] so the two can never mix.
 * Lives in the UNWATCHED `dashie_dark_schedule_prefs` (SignOutScopeManifest: wholeFile KEEP):
 *   dark_schedule_handled_at  epoch ms of the last boundary the schedule applied. RUNTIME state: it lets a sun-icon tap
 *                             hold until the NEXT switch. Never synced - another screen's tap is not this screen's.
 *
 * 🔑 Why its own file: the settings lints attribute every key a class names to every prefs file that class opens. In the
 * synced class this key read as an unclassified `dashie_lite_prefs` key (lint:settings F′b, lint:signout-scope) - a
 * SYNC_EXEMPT row or a sign-out row for a key that is not in that file at all. Here it is plainly what it is.
 *
 * It also hands over a v1 schedule (vc489-vc497 kept the three SETTINGS here too) exactly once: [takeV1Settings].
 */
class DarkModeScheduleLocalPreferences(context: Context) {

    companion object {
        const val PREFS_NAME = "dashie_dark_schedule_prefs"
        const val KEY_HANDLED_AT = "dark_schedule_handled_at"
        /** The v1 names of the three settings, as they were stored in this file before 11-18. */
        private val V1_SETTINGS = listOf("dark_schedule_enabled", "dark_schedule_dark_at", "dark_schedule_light_at")
    }

    /** A v1 schedule found in this file: null fields were never set there. */
    data class V1(val enabled: Boolean?, val darkAt: String?, val lightAt: String?) {
        val names get() = listOfNotNull("enabled".takeIf { enabled != null }, "darkAt".takeIf { darkAt != null }, "lightAt".takeIf { lightAt != null })
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var handledAt: Long
        get() = prefs.getLong(KEY_HANDLED_AT, 0L)
        set(value) { prefs.edit().putLong(KEY_HANDLED_AT, value).commit() }

    /** The v1 settings, REMOVED from this file as they are returned; null when there were none. */
    fun takeV1Settings(): V1? {
        val present = V1_SETTINGS.filter { prefs.contains(it) }
        if (present.isEmpty()) return null
        val v = V1(
            enabled = if (prefs.contains(V1_SETTINGS[0])) prefs.getBoolean(V1_SETTINGS[0], false) else null,
            darkAt = if (prefs.contains(V1_SETTINGS[1])) prefs.getString(V1_SETTINGS[1], null) else null,
            lightAt = if (prefs.contains(V1_SETTINGS[2])) prefs.getString(V1_SETTINGS[2], null) else null,
        )
        prefs.edit().apply { present.forEach { remove(it) } }.commit()
        return v
    }
}
