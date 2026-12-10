package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import com.dashieapp.Dashie.halite.kidboot.KidBootPreferences
import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync
import com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeyStore

/**
 * The TP-Link half of "which logins is this tablet missing" (John 11-11: camera and light logins move the same way). The
 * camera half stays [LoginShareListener.missingCameraLogins], unchanged. [LoginShareListener.sync] asks both and runs ONE
 * sibling pull, which brings back every login this tablet [LoginPolicy] admits.
 *
 * This tablet wants the TP-Link keys only when it would USE them: its household has a KLAP device (the cached list, so
 * no network here), it does not hold the keys already, and it is not a kid tablet (TabletTplink refuses `kid_tablet`
 * before any key is read). A tablet that would not actuate does not ask. That is the requester half of D-589.
 */
object MissingLogins {
    internal var household: (Context) -> List<DiscoveredDevice> = { HouseholdSync.cached(it) }
    internal var isKidTablet: (Context) -> Boolean = { KidBootPreferences(it).isKidTabletDevice }

    /** Pure: the decision, given what the tablet knows. */
    internal fun tplinkMissing(household: List<DiscoveredDevice>, storedRefs: Set<String>, kidTablet: Boolean): Boolean =
        !kidTablet && TplinkKeyStore.REF !in storedRefs && household.any { "tplink-klap" in it.protocols }

    fun tplinkMissing(context: Context, storedRefs: Set<String>): Boolean =
        tplinkMissing(household(context), storedRefs, isKidTablet(context))
}
