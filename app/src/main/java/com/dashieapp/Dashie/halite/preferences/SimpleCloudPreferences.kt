package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences

/**
 * "Simple Cloud" — a PER-TABLET opt-in to the simple voice profile on a tablet that has Home Assistant ON.
 *
 * John 2026-11-16, verbatim: it overrides Advanced Tablet Controls ("Yes - it overrides that"); per tablet ("keep it
 * per tablet for testing purposes to start"); and it is a PRESET, not a toggle: "an option under the Voice & AI ->
 * Voice & AI setup alongside hybrid, cloud, local and HA Voice Assist. It would be the top option above cloud."
 *
 * 🔴 WHY THE PRESET IS NOT STORED AS A PRESET. The picker's key, `voice.pipelinePreset`, is household-wide (round-tripped
 * to user_settings). Writing "simple_cloud" there would move every tablet in the house and overwrite what the household
 * had. So the picker shows `simple_cloud` when [selected], and a pick goes through [applyPresetPick]: Simple Cloud
 * writes only this pref; any other preset clears it and writes the household preset as before.
 *
 * What reads [enabled] for behaviour: [com.dashieapp.Dashie.halite.voice.SimpleVoiceProfile.isActive] only.
 *
 * Own class for the same reason as [VoiceProfilePreferences]: [VoicePreferences] is far over its size budget. Same
 * SharedPreferences FILE, so [SettingsSyncNotifier] sees the write as a "voice" device key and it reaches
 * `user_devices.settings.voice.simpleCloud` (SETTINGS_KEY_MAP `simpleCloud`). Scope DEVICE (`LitePrefsScopeTable`).
 */
class SimpleCloudPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Default OFF: an HA tablet keeps its full Voice & AI page until someone picks Simple Cloud. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_SIMPLE_CLOUD, false)
        set(value) { prefs.edit().putBoolean(KEY_SIMPLE_CLOUD, value).commit() }

    companion object {
        private const val PREFS_NAME = "dashie_lite_prefs"
        const val KEY_SIMPLE_CLOUD = "voice_simple_cloud"
        /** = VoiceAiOptions.SIMPLE_CLOUD; repeated here only so this file has no settings-UI dependency. */
        const val PRESET_VALUE = "simple_cloud"

        /** Is Simple Cloud the preset the picker should show? Only offered with HA on, so HA off reads false. */
        fun selected(context: Context): Boolean =
            SimpleCloudPreferences(context).enabled && ConnectionPreferences(context).haEnabled

        /**
         * One preset pick. Pure over [wasSimple] / [storedPreset] so it is JVM-testable.
         * @return the pref change and whether the household preset must be written, plus [Pick.seed]:
         *  false when no stored voice choice changes (picking Simple Cloud, or leaving it for the preset the household
         *  already had) — then the caller must NOT re-seed the granular keys or round-trip the account preset,
         *  which is what keeps the household's own choices intact.
         */
        fun decide(picked: String, wasSimple: Boolean, storedPreset: String): Pick = when {
            picked == PRESET_VALUE -> Pick(simpleCloud = true, writePreset = null, seed = false)
            wasSimple && picked == storedPreset -> Pick(simpleCloud = false, writePreset = null, seed = false)
            else -> Pick(simpleCloud = false, writePreset = picked, seed = true)
        }

        data class Pick(val simpleCloud: Boolean, val writePreset: String?, val seed: Boolean)

        /** Set by [applyPresetPick] and read once by the preset-changed callback ([consumeNoSeed]). Process memory. */
        @Volatile private var noSeedPending = false

        fun applyPresetPick(context: Context, picked: String, writeHouseholdPreset: (String) -> Unit) {
            val pref = SimpleCloudPreferences(context)
            val pick = decide(picked, wasSimple = pref.enabled, storedPreset = VoicePreferences(context).pipelinePreset)
            pref.enabled = pick.simpleCloud
            pick.writePreset?.let(writeHouseholdPreset)
            noSeedPending = !pick.seed
        }

        /** True once after a pick that changed no stored voice choice. */
        fun consumeNoSeed(): Boolean { val v = noSeedPending; noSeedPending = false; return v }
    }
}
