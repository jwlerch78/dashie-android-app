package com.dashieapp.Dashie.halite.smarthome.share

import com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder
import com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeyStore

/**
 * Which household device may receive which stored login over `/logins`. ONE rule for every login type (John 11-11:
 * *"Camera accounts shouldn't be different than light accounts"*; HC-STRUCTURE-20261111_UNIFIED_LOGIN_PULL.md, O-approved
 * with conditions). It replaced CameraLoginPolicy and the hard TP-Link refusal that was in LoginShareHandler.
 *
 *  - `cam:` (a camera login): only an Android DISPLAY key (unchanged). John 10-15, decision 4 B/C: the phone never holds
 *    a camera credential. ⚠️ The alg is a proxy that cannot refuse an ANDROID PHONE (same alg, the Android app's Keystore key).
 *  - `tplink:` (the TP-Link actuation keys): an Android display key AND a `household_role` of owner or parent. A null role
 *    (an old server, or no active member) refuses. Child and guest refuse.
 *    🔴 Because the alg proxy above does NOT stop an Android phone, THE ROLE LEG IS LOAD-BEARING on its own for TP-Link.
 *    `household_role` is the server's (smart-home-household-keys.ts), derived from the key's family_member_id →
 *    family_members.relationship. A null family_member_id reads as owner. O 11-11 accepted that because only the owner's
 *    own credential can register one: register_device_key is SELF_SCOPED (member-scope.ts).
 *  - `garage:`: every key, exactly as before (it reaches every `auto` key today, the iPhone included; LoginShareRoundTripTest).
 *    Narrowing it is its own change, not part of this refactor (O 11-11).
 *  - 🔴 ANY OTHER PREFIX IS REFUSED (O 11-11). A new credential type is shared with nobody until someone adds it HERE,
 *    on purpose, with its own rule. Without this, prefix N+1 would be household-wide by default and nobody would notice.
 *
 * Known and accepted (O 11-11, tracked as D-589): the role names who REGISTERED the key, not the device's current mode.
 * An owner-registered tablet later put in kid mode still reads owner. That exposure already exists for `cam:` and is
 * newly extended to `tplink:` here. It is bounded by that tablet's own gates: it does not actuate (TabletTplink,
 * kid_tablet) and does not ask (MissingLogins).
 * Temporary divergence (O 11-11, tracked as D-588): `tplink:` refuses guests, while `cam:` does not distinguish guests yet.
 */
object LoginPolicy {
    private val DISPLAY_ALGS = setOf("RSA_OAEP_2048")
    private val TPLINK_ROLES = setOf("owner", "parent")
    private const val GARAGE_PREFIX = "garage:"   // allowlisted as shipped; see the header

    fun isCameraRef(ref: String) = ref.startsWith(FeedCredentialSeeder.PREFIX)
    fun isTplinkRef(ref: String) = ref.startsWith(TplinkKeyStore.PREFIX)

    /** Null when [to] may receive [ref]; otherwise the reason, as logged. */
    fun refusal(ref: String, to: HouseholdKeyList.Key): String? = when {
        isCameraRef(ref) -> if (to.alg in DISPLAY_ALGS) null else "camera_login_not_for_this_device"
        isTplinkRef(ref) -> when {
            to.alg !in DISPLAY_ALGS -> "tplink_not_a_display"
            to.householdRole == null -> "tplink_role_unknown"
            to.householdRole !in TPLINK_ROLES -> "tplink_role_${to.householdRole}"
            else -> null
        }
        ref.startsWith(GARAGE_PREFIX) -> null
        else -> "unknown_login_type"
    }

    fun mayReceive(ref: String, to: HouseholdKeyList.Key): Boolean = refusal(ref, to) == null
}
