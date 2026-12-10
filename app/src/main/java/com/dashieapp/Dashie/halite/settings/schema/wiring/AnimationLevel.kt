package com.dashieapp.Dashie.halite.settings.schema.wiring

import android.content.Context
import android.content.res.Configuration

/**
 * The theme ANIMATION LEVEL as native Settings shows it: `high`, `low`, or `still`.
 *
 * ⚖️ John, 2026-11-20 (Fire TV, animations slowing it down): "still pictures on TVs". `still` = no movers AND every
 * picture drawn as its still (`<name>.still.webp`). The dashboard draws it — js/ui/themes/overlay-stills.js — and a TV
 * that has never chosen a level gets `still` there. This is the SAME default, so the Settings row names the level the
 * dashboard is drawing instead of "High" over a still dashboard.
 *
 * ⚠️ Two instruments for "is this a TV": the web reads the user agent (device-capabilities.js#isTV), this reads the UI
 * mode (the same test as `device.isTv`, DisplaySettingsWiring.registerDeviceInfo). They can disagree on an odd
 * device; once the household picks a level both read the stored value. Named in both files, not discovered later.
 *
 * Nothing here WRITES a default: an unchosen level stays unwritten, so a TV and the web keep deriving it, and a choice
 * is the only thing that ever lands in the pref.
 */
object AnimationLevel {
    const val PREFS = "dashie_theme_prefs"
    const val KEY = "animation_level"
    val VALUES = listOf("still", "low", "high")

    fun isTv(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION

    /** The stored choice if it is one we know, else the device default. */
    fun resolve(stored: String?, isTv: Boolean): String =
        stored?.takeIf { it in VALUES } ?: if (isTv) "still" else "high"

    fun read(context: Context): String =
        resolve(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null), isTv(context))

    fun label(level: String): String = when (level) {
        "still" -> "Still"
        "low" -> "Low"
        else -> "High"
    }
}
