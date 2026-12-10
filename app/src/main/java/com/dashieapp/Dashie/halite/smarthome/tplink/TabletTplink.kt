package com.dashieapp.Dashie.halite.smarthome.tplink

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.kidboot.KidBootPreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import org.json.JSONObject

/**
 * The widget's TP-Link path on a tablet (HC 10-26), the gates in front of [TplinkControl], as [com.dashieapp.Dashie.halite.smarthome.ha.TabletHa]
 * is for HA. Reasons are the existing tile words (`kid_tablet`, `not_household`).
 *  1. A kid tablet controls nothing (the same bit TabletHa reads).
 *  2. 🔴 The IP must be a TP-Link device the HOUSEHOLD chose (this tablet's own pulled list), speaking the protocol the
 *     request names. The page can never make the tablet send a packet to an address nobody picked. A miss pulls the list
 *     once (blocking: the bridge worker) and looks again, as TabletHa does.
 *  3. Then TplinkControl, with this tablet's pushed keys ([TplinkKeyStore]).
 */
object TabletTplink {
    private const val TAG = "SmartHomeTplink"

    internal var household: (Context) -> List<DiscoveredDevice> = { HouseholdSync.cached(it) }
    internal var pullHousehold: (Context) -> Boolean = { HouseholdSync.pullNow(it) }
    internal var isKidTablet: (Context) -> Boolean = { KidBootPreferences(it).isKidTabletDevice }
    internal var control: (Context) -> TplinkControl = { ctx -> TplinkControl(keysFor = { TplinkKeyStore(CredentialStore(ctx)).get() }) }

    /** Blocking. [args] are the plugin's `perform` args. */
    fun perform(context: Context, args: JSONObject): JSONObject {
        if (isKidTablet(context)) return refused("kid_tablet", args)
        val ip = args.optString("ip"); val proto = "tplink-" + args.optString("via")
        fun chosen() = household(context).any { it.ip == ip && proto in it.protocols }
        if (!chosen()) {
            val pulled = pullHousehold(context)
            val found = chosen()
            Log.i(TAG, "SMARTHOME_HOUSEHOLD_PULL reason=tplink_perform_miss pulled=$pulled found=$found")
            if (!found) return refused("not_household", args)
        }
        val reply = control(context).perform(args, "widget")
        // A TAP (not a status read) on a device this tablet has no keys for: ask a sibling (John 11-11, one way for every login).
        if (reply.optString("reason") == "not_signed_in" && args.optString("action") != "read") tapped(context)
        return reply
    }

    /** The tile-tap pull; swappable in tests (no NSD there). */
    internal var tapped: (Context) -> Unit = { com.dashieapp.Dashie.halite.smarthome.share.LoginShareListener.tplinkTapped(it) }

    private fun refused(reason: String, args: JSONObject): JSONObject {
        Log.w(TAG, "DROP: SMARTHOME_TPLINK_CONTROL refused=$reason via=${args.optString("via").take(12)}")
        return JSONObject().put("ok", false).put("reason", reason)
    }
}
