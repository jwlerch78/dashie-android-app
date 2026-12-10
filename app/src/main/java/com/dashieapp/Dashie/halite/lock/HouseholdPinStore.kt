package com.dashieapp.Dashie.halite.lock

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.security.MessageDigest

/**
 * The household PIN on this tablet (kid tablet MVP A1/B1, KS 2026-10-09; contracts row 194).
 *
 * A parent sets the PIN on the phone (`js/data/settings/household-pin.js`). It is stored once for the household in
 * `user_settings` as `family.householdPin` = `{hash, salt, length, updatedAt}`, hash = hex SHA-256 of salt + pin
 * (UTF-8). The webapp's settings sync pushes that object here as JSON (`SETTINGS_KEY_MAP.family.householdPin`,
 * `native: 'setHouseholdPin'`, at both account push sites). `""` means "no PIN" (Turn off PIN writes null).
 *
 * Only the hash is held; the PIN never is. Household scope, CLEAR on sign-out (LitePrefsScopeTable): it
 * belongs to the household that left, like `home_address`.
 *
 * THREE states, not two (D-307, KS-STRUCTURE-d307-android-pin-tristate-20261018.md, O accepted 10-18) - [state]:
 * the key ABSENT = [PinState.NOT_RECEIVED] (never told, this install or since sign-out), `""` = [PinState.NONE] (a
 * cloud read said the household has no PIN - the JS sends "" only after one, U's accountFromCloudThisSession guard),
 * a record = [PinState.SET]. Before 10-18 an absent key and "" were one state and `set("")` onto an absent key wrote
 * nothing, so a no-PIN tablet stayed "never told" forever: that early return was the root of D-307.
 */
class HouseholdPinStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** The record as pushed (JSON), or "" when no PIN is set. */
    fun set(json: String) {
        val clean = if (parse(json) != null) json else ""
        // contains(): "" onto an ABSENT key must be written - it turns NOT_RECEIVED into NONE (D-307 root cause).
        if (prefs.contains(KEY) && (prefs.getString(KEY, "") ?: "") == clean) return
        prefs.edit().putString(KEY, clean).commit()
        if (clean.isEmpty() && json.isNotBlank()) Log.w(TAG, "DROP: HHPIN unreadable record pushed - treated as no PIN")
        Log.i(TAG, "HHPIN: native ${if (clean.isEmpty()) "cleared" else "set v=${parse(clean)?.optString("updatedAt")}"} state=${state().wire}")
    }

    /** Never told / told none / a PIN. Wire and log spelling: [PinState.wire]. */
    fun state(): PinState = when {
        !prefs.contains(KEY) -> PinState.NOT_RECEIVED
        parse(prefs.getString(KEY, "") ?: "") != null -> PinState.SET
        else -> PinState.NONE
    }

    /** A PIN is set. Unchanged meaning for its readers (D-307 §4): NOT_RECEIVED and NONE both read false. */
    val hasPin: Boolean get() = state() == PinState.SET

    /** The PIN's length (4 to 8), so the pad knows when the last digit is in; 0 when none is set. */
    val length: Int get() = parse(prefs.getString(KEY, "") ?: "")?.optInt("length", 0) ?: 0

    /** Does [pin] match the household PIN? Nothing matches when no PIN is set. */
    fun verify(pin: String): Boolean = verify(pin, prefs.getString(KEY, "") ?: "")

    companion object {
        private const val TAG = "HouseholdPin"
        private const val PREFS_NAME = "dashie_lite_prefs"
        const val KEY = "household_pin"
        private val PIN_RE = Regex("^\\d{4,8}$")

        /** hex SHA-256 of salt + pin (UTF-8). Must equal `hashPin` in household-pin.js (the shared vector test). */
        fun hash(pin: String, salt: String): String =
            MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        /** Same rules as `verifyPin` in household-pin.js: a malformed record or an invalid PIN matches nothing. */
        fun verify(pin: String, recordJson: String): Boolean {
            val rec = parse(recordJson) ?: return false
            if (!PIN_RE.matches(pin)) return false
            return hash(pin, rec.getString("salt")) == rec.getString("hash").lowercase()
        }

        private fun parse(json: String): JSONObject? = try {
            if (json.isBlank()) null
            else JSONObject(json).takeIf { it.optString("hash").isNotEmpty() && it.optString("salt").isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }
}

/** One state set for both platforms (U's iOS logs use the same [wire] words). */
enum class PinState(val wire: String) { NOT_RECEIVED("notReceived"), NONE("none"), SET("set") }
