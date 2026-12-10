package com.dashieapp.Dashie.halite.smarthome.household

import android.content.Context
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeyStore
import org.json.JSONArray

/**
 * What the Settings device pages CALL a device and what they say about reaching it (HC 11-13). The ONE copy, read by
 * SmartHomeCategoryFragment (the list) and SmartHomeDeviceDetailFragment (the page).
 *
 * Kingtop 11-13, John: Lights & switches listed three HS220s as "TP-Link HS220(US)" / "Needs your account" while the
 * widget showed them by name and switched them. Two causes, both here:
 *  1. NAME. The household row carries the person's `user_name` (Kitchen 1, Kitchen 2, Family Room Lights, set from the
 *     phone), but HomeDeviceRecord.fromRow reads only `record`, and the merge prefers this tablet's scan anyway. The
 *     widget's order is user_name, then the device's own alias, then record.name (control-tile-model.js:139); the
 *     alias is a live read this page does not make, so here it is user_name, then record.name.
 *  2. STATUS. NEEDS_ACCOUNT is the scan's verdict on the MODEL (KLAP firmware needs TP-Link keys). It never asked
 *     whether this tablet HOLDS those keys. With [TplinkKeyStore] filled, the device works, so it says so.
 */
object DeviceLabels {
    const val SIGNED_IN = "Works with your TP-Link sign-in"

    /** device_key → the person's name for it, from this tablet's cached household list. */
    fun userNames(context: Context): Map<String, String> {
        val json = context.applicationContext.getSharedPreferences(HouseholdSync.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(HouseholdSync.KEY_JSON, null) ?: return emptyMap()
        val rows = runCatching { JSONArray(json) }.getOrElse { return emptyMap() }
        return (0 until rows.length()).mapNotNull { i ->
            val r = rows.optJSONObject(i) ?: return@mapNotNull null
            val name = r.optString("user_name").takeIf { !r.isNull("user_name") && it.isNotBlank() } ?: return@mapNotNull null
            r.optString("device_key").takeIf { it.isNotBlank() }?.let { it to name }
        }.toMap()
    }

    fun name(d: DiscoveredDevice, names: Map<String, String>): String = names[HomeDeviceRecord.key(d)] ?: d.name

    /** Does this tablet hold TP-Link keys? Read once per page build (it unseals the entry). */
    fun tplinkSignedIn(context: Context): Boolean = TplinkKeyStore(CredentialStore(context.applicationContext)).get() != null

    private fun signedInHere(d: DiscoveredDevice, tplinkKeys: Boolean) =
        d.access == LocalAccess.NEEDS_ACCOUNT && tplinkKeys && d.protocols.any { it.startsWith("tplink") }

    fun status(d: DiscoveredDevice, tplinkKeys: Boolean): String = if (signedInHere(d, tplinkKeys)) SIGNED_IN else d.access.label

    /** The detail page's note, or null to use the page's own per-access note. */
    fun note(d: DiscoveredDevice, tplinkKeys: Boolean): String? =
        if (signedInHere(d, tplinkKeys)) "This tablet has your TP-Link sign-in, so Dashie controls this directly on your network." else null
}
