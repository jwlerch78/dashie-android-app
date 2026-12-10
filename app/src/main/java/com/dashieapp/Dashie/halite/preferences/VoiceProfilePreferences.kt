package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences

/**
 * Which household voice profile this device follows (CONTRACTS #148).
 *
 * ── WHY ITS OWN FILE ────────────────────────────────────────────────────────────────
 *
 * It is one device setting and would naturally sit in [VoicePreferences] — but that file
 * is 1,172 lines and exactly at its size budget, so adding anything there means raising a
 * ceiling on a file already four times the codebase's stated maximum. That is the ratchet
 * the gate exists to stop, and "it is only sixteen lines" is how a file gets to 1,172.
 * So this follows [VoiceInheritState]: one concept, its own file, and the next key here
 * costs nothing.
 *
 * It writes the SAME SharedPreferences file [VoicePreferences] does, so
 * [SettingsSyncNotifier] — which watches the file and classifies by key — sees this write
 * exactly as it would any other voice key. Splitting the CLASS does not split the storage.
 *
 * ── 🔴 ONE CONTRACT, THREE SPELLINGS ────────────────────────────────────────────────
 *
 * This pref key, `user_devices.settings.voice.profileId`, and the webapp's localStorage
 * mirror `dashie-device-profile-id` (voice-profiles.js `ACTIVE_PROFILE_LS`) are ONE
 * contract written down three times. `lint:profile-keys` asserts they agree.
 *
 * A one-character difference does not error anywhere. The console reads a key nothing
 * writes, finds nothing, and reports "no devices follow this profile" — which is exactly
 * what a household with no assignments looks like. That already happened once
 * (build plan 20260923_VOICE_PROFILES_SPEC_INPUTS.md §12.8, finding 1).
 *
 * ── SCOPE ───────────────────────────────────────────────────────────────────────────
 *
 * ⚠️ A plain device SETTING, not inherit state — deliberately NOT in [VoiceInheritState],
 * which holds values DERIVED from the account and must never sync upward. This one MUST
 * sync: it is the only way the console can ever say which device follows which profile.
 *
 * Cleared on sign-out as HOUSEHOLD scope (`LitePrefsScopeTable`): the pointer is
 * per-device, but what it points AT lives in one household's `user_settings`.
 */
class VoiceProfilePreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * The profile this device follows. Empty = the seeded `default`
     * (voice-profiles.js `DEFAULT_PROFILE_ID`), which is what every device resolves to
     * before it has ever chosen one.
     */
    var profileId: String
        get() = prefs.getString(KEY_PROFILE_ID, "") ?: ""
        set(value) { prefs.edit().putString(KEY_PROFILE_ID, value).commit() }

    companion object {
        private const val PREFS_NAME = "dashie_lite_prefs"
        /** 🔴 Load-bearing spelling — see the class comment. Gated by `lint:profile-keys`. */
        const val KEY_PROFILE_ID = "voice_profile_id"
    }
}
