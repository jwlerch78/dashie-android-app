package com.dashieapp.Dashie.halite.settings.fragments

import android.content.Context
import android.widget.Toast
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.settings.items.SettingsItem
import com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.ha.HaLink
import com.dashieapp.Dashie.halite.smarthome.ha.HaSource
import com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeyStore

/**
 * Settings → Smart Home → **Connections** (HC 11-11; John: "Home assistant should show up as a connections page on the
 * smart home tab like it does on the mobile app. I don't want the user to have to enable home assistant fully").
 *
 *  - TP-Link: shared from a phone (one way for every login, John 11-11). A tap asks a sibling again.
 *  - Home Assistant: opens its own page, [SmartHomeHaFragment] (HC 11-12: Connect / Disconnect and the moved "Enable Home
 *    Assistant" toggle live there). The host fragment navigates on [ROW_HA]; this class has no back stack.
 * No row carries a subtext (John 11-12: "Let's remove the subtext under Home Assistant … Remove the 'tap to disconnect'
 * subtext too").
 */
class SmartHomeConnections(private val context: () -> Context?) {

    /** @return true when [id] was the TP-Link row (handled here). [ROW_HA] is the host's: it navigates. */
    fun handleClick(id: String): Boolean {
        val ctx = context() ?: return false
        if (id != ROW_TPLINK) return false
        com.dashieapp.Dashie.halite.smarthome.share.LoginShareListener.syncAsync(ctx, "connections_row")
        Toast.makeText(ctx, "Asking your other Dashie devices for the TP-Link sign-in…", Toast.LENGTH_SHORT).show()
        return true
    }

    companion object {
        const val ROW_TPLINK = "conn_tplink"
        const val ROW_HA = "conn_ha"

        /** Pure: the Connections rows for what this tablet holds. A kid tablet gets none. */
        fun rows(kidTablet: Boolean, tplinkHeld: Boolean, ha: HaSource.Kind): List<SettingsItem> =
            if (kidTablet) emptyList() else listOf(
                SettingsItem.SectionHeader("connections", "Connections"),
                SettingsItem.Navigation(ROW_TPLINK, "TP-Link Kasa & Tapo", value = if (tplinkHeld) "Shared from your phone" else "Not signed in"),
                SettingsItem.Navigation(ROW_HA, "Home Assistant", value = when (ha) {
                    HaSource.Kind.FULL -> "Dashboard"
                    HaSource.Kind.LINK -> "Connected"
                    HaSource.Kind.NONE -> "Not connected"
                }),
            )

        fun rows(ctx: Context): List<SettingsItem> = rows(
            kidTablet = com.dashieapp.Dashie.halite.kidboot.KidBootPreferences(ctx).isKidTabletDevice,
            // Presence only: list() reads names, never opens a sealed secret.
            tplinkHeld = com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore(ctx).list().any { it.ref == TplinkKeyStore.REF },
            ha = HaSource.kind(ConnectionPreferences(ctx), HaLink(ctx)),
        )

        /** The Home Assistant this tablet's scan found, as an address to start from ("" when none). */
        fun suggestedAddress(devices: List<DiscoveredDevice>): String =
            devices.firstOrNull { it.kind == DeviceKind.HUB && it.brand == "Home Assistant" && it.ip.isNotBlank() }
                ?.let { "http://${it.ip}:8123" } ?: ""
    }
}
