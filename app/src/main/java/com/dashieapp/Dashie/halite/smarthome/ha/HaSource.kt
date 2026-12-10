package com.dashieapp.Dashie.halite.smarthome.ha

import android.content.Context
import com.dashieapp.Dashie.halite.HaTokenExtractor
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.HaConfigured
import com.dashieapp.Dashie.halite.HalitePreferences

/**
 * "Can this tablet talk to a Home Assistant at all, and with which sign-in?" (HC 11-11, Part B, O-approved).
 *
 * ⚠️ NOT [HaConfigured]. That one means FULL HA: this tablet shows the HA dashboard (widget mode, the Smart Home gate,
 * boot, feeds all read it, unchanged). This one also counts a [HaLink], an HA connection made from Smart Home with full
 * HA off. They are different questions, so they are two predicates; read this KDoc before reaching for either.
 *
 * Precedence (O 11-11, condition 3):
 *  - full HA ⇒ the dashboard's sign-in ([HaTokenExtractor]), and any link is CLEARED (no live token without a reader);
 *  - else a link ⇒ the link's sign-in;
 *  - else nothing.
 */
object HaSource {
    enum class Kind { FULL, LINK, NONE }

    fun kind(conn: ConnectionPreferences, link: HaLink): Kind = when {
        HaConfigured.of(conn) -> Kind.FULL
        link.signedIn -> Kind.LINK
        else -> Kind.NONE
    }

    fun available(conn: ConnectionPreferences, link: HaLink): Boolean = kind(conn, link) != Kind.NONE

    /**
     * Is HA a source of devices inside Smart Home on this tablet? Whenever the tablet has an HA sign-in: a link, OR full HA.
     * HC 11-13, John: Smart Home and the HA dashboard are "independently able to be turned on and off in full dashie mode",
     * so a full-HA tablet's Smart Home controls its HA rows with the dashboard's sign-in (precedence above). This replaces
     * HC 11-12's link-only rule, under which every Pool 2 set on the full-HA Kingtop was refused not_connection_mode.
     * The other gates in TabletHa (kid tablet, household-chosen rows only, same HA install) are unchanged.
     */
    fun connectionMode(kind: Kind): Boolean = kind != Kind.NONE

    fun connectionMode(conn: ConnectionPreferences, link: HaLink): Boolean = connectionMode(kind(conn, link))

    /** Blocking. (baseUrl, accessToken) for this tablet's HA, by the precedence above. */
    fun credentials(
        context: Context,
        conn: ConnectionPreferences = ConnectionPreferences(context),
        link: HaLink = HaLink(context),
        full: () -> Pair<String, String>? = { HaTokenExtractor.getValidCredentialsSync(HalitePreferences(context)) },
    ): Pair<String, String>? = when (kind(conn, link)) {
        Kind.FULL -> { link.clear("full_ha_on"); full() }
        Kind.LINK -> link.credentialsSync()
        Kind.NONE -> null
    }
}
