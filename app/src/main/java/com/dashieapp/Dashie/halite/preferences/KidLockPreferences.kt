package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONTokener

/**
 * The kid tablet's lock settings (kid tablet MVP A2/B2, KS; keys approved by John 2026-10-08; contracts row 194).
 * The phone's Devices page writes them as `display.kidLock*` (device scope, perScreen); the settings sync pushes them
 * here through the `setKidLock*` bridge setters, and a write made ON the tablet (Unlock for…, Lock again now) syncs
 * back up through SettingsSyncNotifier (PREF_KEY_TO_CATEGORY -> display), so the phone sees what the tablet did.
 *
 * Stored in `dashie_lite_prefs` (watched). Wire shapes, exactly as SETTINGS_KEY_MAP documents them:
 *   kid_lock_mode        'never' | 'always' | 'scheduled'; absent or unknown = 'never'
 *   kid_lock_at / kid_unlock_at   'HH:mm', used only when 'scheduled'
 *   kid_lock_days        JSON array of 'sun'..'sat' (sent with nativeJson); "" = absent = every day (read fallback
 *                        for rows predating the key); "[]" = no days
 *   kid_lock_take_back   boolean; absent = true
 *   kid_unlocked_until   ISO-8601 UTC, or "" for none ("Lock again now"); a past instant means locked
 *
 * Sign-out: CLEAR, DEVICE scope (John 2026-10-09: they belong to that household's device row). LitePrefsScopeTable.
 * This class only stores; whether the tablet is locked right now is KidLockState (B2 step 3), not here.
 */
class KidLockPreferences(context: Context) {

    companion object {
        private const val PREFS_NAME = "dashie_lite_prefs"
        const val KEY_MODE = "kid_lock_mode"
        const val KEY_LOCK_AT = "kid_lock_at"
        const val KEY_UNLOCK_AT = "kid_unlock_at"
        const val KEY_DAYS = "kid_lock_days"
        const val KEY_TAKE_BACK = "kid_lock_take_back"
        const val KEY_UNLOCKED_UNTIL = "kid_unlocked_until"
        val ALL_KEYS = listOf(KEY_MODE, KEY_LOCK_AT, KEY_UNLOCK_AT, KEY_DAYS, KEY_TAKE_BACK, KEY_UNLOCKED_UNTIL)

        val MODES = setOf("never", "always", "scheduled")

        /** A nativeJson push: "" = null; otherwise the JSON text of the value. Returns the decoded value, or null. */
        fun decodeJson(json: String): Any? = if (json.isBlank()) null else try {
            JSONTokener(json).nextValue().takeUnless { it == org.json.JSONObject.NULL }
        } catch (e: Exception) {
            null
        }
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var mode: String
        get() = prefs.getString(KEY_MODE, "never")?.takeIf { it in MODES } ?: "never"
        set(value) { prefs.edit().putString(KEY_MODE, value).commit() }

    var lockAt: String
        get() = prefs.getString(KEY_LOCK_AT, "") ?: ""
        set(value) { prefs.edit().putString(KEY_LOCK_AT, value).commit() }

    var unlockAt: String
        get() = prefs.getString(KEY_UNLOCK_AT, "") ?: ""
        set(value) { prefs.edit().putString(KEY_UNLOCK_AT, value).commit() }

    /** The stored JSON array text, or "" when absent (= every day). */
    var daysJson: String
        get() = prefs.getString(KEY_DAYS, "") ?: ""
        set(value) { prefs.edit().putString(KEY_DAYS, value).commit() }

    /** Day names, or null when absent (= every day, DailyWindow.parseDays(null)). */
    val days: List<String>?
        get() = (decodeJson(daysJson) as? JSONArray)?.let { a -> (0 until a.length()).map { a.optString(it) } }

    var takeBack: Boolean
        get() = prefs.getBoolean(KEY_TAKE_BACK, true)
        set(value) { prefs.edit().putBoolean(KEY_TAKE_BACK, value).commit() }

    /** ISO-8601 UTC, or "" for none. */
    var unlockedUntil: String
        get() = prefs.getString(KEY_UNLOCKED_UNTIL, "") ?: ""
        set(value) { prefs.edit().putString(KEY_UNLOCKED_UNTIL, value).commit() }

    /** One line for a log: what the tablet holds. */
    fun describe(): String =
        "mode=$mode ${if (mode == "scheduled") "$lockAt-$unlockAt days=${days?.joinToString(",") ?: "all"} " else ""}" +
            "takeBack=$takeBack until=${unlockedUntil.ifEmpty { "none" }}"
}
