package com.dashieapp.Dashie.halite.smarthome.tplink

import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import org.json.JSONObject

/**
 * This tablet's TP-Link keys: ONE entry, [REF], in [CredentialStore] (sealed to this device's key at rest). Sign-out
 * clears it with the rest of `dashie_smart_home_credentials`, which SignOutScopeManifest already declares CLEAR, so no
 * new storage key exists (O condition 8: the declaration that covers it is that existing CLEAR row).
 * One entry, not one per person: the tablet holds one household, and the push that writes this is accepted only from a
 * signed owner/parent device of that household (TplinkKeysHandler). The widget's per-person `scope` arg does not select
 * keys here.
 * 🔴 `/logins` WITHHOLDS this ref, always (O ruling 10-26, LoginShareHandler says why): keys arrive only by push.
 */
class TplinkKeyStore(private val store: CredentialStore) {
    fun put(keys: TplinkKeys): Boolean {
        val secret = JSONObject().put("v", 1).put("klap1", keys.klap1.hex()).put("klap2", keys.klap2.hex()).toString().toByteArray()
        return try { store.put(REF, BRAND, KIND, secret) } finally { secret.fill(0) }
    }

    fun get(): TplinkKeys? {
        val raw = store.get(REF) ?: return null
        return try {
            val o = JSONObject(String(raw))
            if (o.optInt("v") != 1) null else TplinkKeys.fromHex(o.optString("klap1"), o.optString("klap2"))
        } catch (_: Exception) { null } finally { raw.fill(0) }
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    companion object {
        const val REF = "tplink:account"
        const val PREFIX = "tplink:"
        const val BRAND = "tplink"
        const val KIND = "klap"
    }
}
