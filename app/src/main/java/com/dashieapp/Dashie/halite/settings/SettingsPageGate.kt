package com.dashieapp.Dashie.halite.settings

import com.dashieapp.Dashie.halite.preferences.AlphaSurfaces

/**
 * Which deep-linked Settings pages this account may not open, decided BEFORE any fragment is built
 * (release gate, O -3d 2026-09-14).
 *
 * Separate from `SettingsActivity`'s `isHidden` map on purpose: that map FAILS OPEN — it refuses nothing until
 * JS syncs, and nothing after a sync that predates a feature's `feature_access` row — so it cannot gate an
 * alpha page. This takes only the access level and asks [AlphaSurfaces], the same decision as the Control
 * Center card that normally leads here.
 */
object SettingsPageGate {

    const val PAGE_SPORTS = "sports"
    const val PAGE_SMART_HOME = "smart_home"

    /**
     * Callers that don't know the tablet's HA state: assume HA IS configured, which REFUSES Smart Home — a caller
     * that forgets fails closed rather than open.
     */
    fun refusal(navigateTo: String, accessLevel: String): String? = refusal(navigateTo, accessLevel, haConfigured = true)

    /** @return why [navigateTo] is refused for [accessLevel] on a tablet whose HA state is [haConfigured], or null. */
    fun refusal(navigateTo: String, accessLevel: String, haConfigured: Boolean): String? = when (SettingsSubScreenLinks.pageOf(navigateTo)) {
        PAGE_SPORTS -> if (AlphaSurfaces.sports(accessLevel)) null
            else "Sports is alpha-only (access_level='$accessLevel')"
        PAGE_SMART_HOME -> if (AlphaSurfaces.smartHome(accessLevel, haConfigured)) null
            else "Smart Home is beta (access_level='$accessLevel', haConfigured=$haConfigured)"
        else -> null
    }
}
