package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * Light/Dark Mode (John 2026-11-16): switch to dark and back to light at set times, laid out like Sleep / Wake.
 *
 * ⚖️ SYNCED, DEVICE-SCOPED (John 2026-11-18, via O: "I think we do need to provide the ability to sync across devices
 * for these things like we do with sleep timer", then "no - i meant device scoped with a sync capability"). So the three
 * SETTINGS live beside the sleep keys in the WATCHED `dashie_lite_prefs`: SettingsSyncNotifier maps each to the
 * `display` category (user_devices.settings.display.darkSchedule*, SETTINGS_KEY_MAP), and a cloud or desktop edit comes
 * back through the `setDarkSchedule*` bridge setters (JsBridgeDarkScheduleDelegate). This is the promotion the v1 KDoc
 * named; v1 kept them in their own unwatched file so the two repos could land independently (a7e03f330).
 *   dark_schedule_enabled    boolean; absent = false (nothing takes over a tablet nobody opted in)
 *   dark_schedule_dark_at    'HH:mm', device local; absent = 19:00
 *   dark_schedule_light_at   'HH:mm', device local; absent = 07:00
 * The boundary marker (handled-at: runtime state, LOCAL) is NOT here: it is in
 * [DarkModeScheduleLocalPreferences], in the unwatched `dashie_dark_schedule_prefs`, so it can never sync. [handledAt]
 * only forwards to it.
 *
 * 🔴 `dashie_lite_prefs` HOLDS TOKENS. NEVER `cat` OR DUMP IT to debug a schedule - every sibling setting is in there and
 * so are credentials. Read the one key you need: `run-as <pkg> cat shared_prefs/dashie_lite_prefs.xml | grep -oE
 * 'name="dark_schedule_[a-z_]+"[^<]*(>[^<]*)?'`, or the `getDarkSchedule*` bridge getters. (O, 11-18: a condition of the
 * promotion.)
 *
 * MIGRATION (once): a tablet that set a schedule on a v1 build (vc489-vc497, internal) has it in the old file. On first
 * construction [DarkModeScheduleLocalPreferences.takeV1Settings] hands it over (and removes it there); it is kept only
 * when the watched file has none of the three yet. The copy is a watched write, so it also reaches the cloud.
 * `DARKSCHED: migrated …` / `DARKSCHED: dropped v1 copies …` once.
 *
 * Sign-out: KEEP, DEVICE scope, like the sleep schedule (LitePrefsScopeTable); the old file stays KEEP (SignOutScopeManifest).
 * This class only stores; what the mode should be right now is DarkModeScheduleState.
 */
class DarkModeSchedulePreferences(context: Context) {

    companion object {
        const val PREFS_NAME = "dashie_lite_prefs"
        const val KEY_ENABLED = "dark_schedule_enabled"
        const val KEY_DARK_AT = "dark_schedule_dark_at"
        const val KEY_LIGHT_AT = "dark_schedule_light_at"
        const val DEFAULT_DARK_AT = "19:00"
        const val DEFAULT_LIGHT_AT = "07:00"
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val local = DarkModeScheduleLocalPreferences(context)

    init { migrateFromV1() }

    private fun migrateFromV1() {
        val v1 = local.takeV1Settings() ?: return
        if (listOf(KEY_ENABLED, KEY_DARK_AT, KEY_LIGHT_AT).none { prefs.contains(it) }) {
            val e = prefs.edit()
            v1.enabled?.let { e.putBoolean(KEY_ENABLED, it) }
            v1.darkAt?.let { e.putString(KEY_DARK_AT, it) }
            v1.lightAt?.let { e.putString(KEY_LIGHT_AT, it) }
            e.commit()
            PersistentLog.info("DarkSchedule", "DARKSCHED: migrated ${v1.names} from ${DarkModeScheduleLocalPreferences.PREFS_NAME} to the synced settings")
        } else {
            PersistentLog.info("DarkSchedule", "DARKSCHED: dropped v1 copies of ${v1.names} - the synced settings already hold a schedule")
        }
    }

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_ENABLED, value).commit() }

    var darkAt: String
        get() = prefs.getString(KEY_DARK_AT, DEFAULT_DARK_AT) ?: DEFAULT_DARK_AT
        set(value) { prefs.edit().putString(KEY_DARK_AT, value).commit() }

    var lightAt: String
        get() = prefs.getString(KEY_LIGHT_AT, DEFAULT_LIGHT_AT) ?: DEFAULT_LIGHT_AT
        set(value) { prefs.edit().putString(KEY_LIGHT_AT, value).commit() }

    /** Forwarded to the LOCAL file - see [DarkModeScheduleLocalPreferences]. */
    var handledAt: Long
        get() = local.handledAt
        set(value) { local.handledAt = value }
}
