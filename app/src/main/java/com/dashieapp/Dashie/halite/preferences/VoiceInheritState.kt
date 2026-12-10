package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences

/**
 * ONE mechanism for "is this device inheriting the household's value for <key>, and what is
 * that household value?" — the state behind every `"<name> (Default)"` row in Voice & AI.
 *
 * ── WHY THIS EXISTS (build plan 20260923_VOICE_PROFILES_SPEC_INPUTS.md §12.1) ────────
 *
 * Three keys had this as hand-written boolean pairs in [AiPreferences]: personalityId,
 * wakeWord, voiceKey. Per-device STT/TTS needs the same thing for five more, and writing
 * the 4th–8th copies of one concept is the bare hand-mirror standing rule 1 forbids. It is
 * also the shape T's refactoring assessment measured as the expensive one: 72% of the
 * duplication that costs sits in files already inside the line limits — hand-copied
 * concepts, not long files.
 *
 * So the concept lives here once, keyed by setting id, and key nine is free.
 *
 * ── 🔴 THE PREF SPELLINGS ARE LOAD-BEARING. DO NOT "TIDY" THEM ──────────────────────
 *
 * The three original ids keep the EXACT pref keys [AiPreferences] used before this file
 * existed (`ai_personality_inheriting`, …). [AiPreferences]'s properties are now thin
 * accessors over this class, so every existing call site — the pickers, the wiring, the JS
 * bridge — is untouched and every device keeps the state it already had. Renaming one of
 * those strings silently resets that device to "not inheriting", which renders a household
 * default as though the user had chosen it per-device: the exact confusion this whole
 * feature exists to remove.
 *
 * ── WHAT KOTLIN CANNOT DO ────────────────────────────────────────────────────────────
 *
 * Kotlin cannot COMPUTE inheritance. It holds only the effective value; whether that value
 * came from the household or from this device is known to the JS resolver
 * (`js/data/settings/override-resolution.js`), which pushes both halves down via
 * `setAiVoiceSettings` / `setVoiceSettings`. This class is storage and vocabulary, not a
 * second resolver — a second resolver is how the JS voice providers came to disagree with
 * Kotlin about the device's own TTS engine (D-118).
 *
 * Every key here is **runtime-state, local-only** and is listed as such in
 * [SettingsSyncNotifier]: an inherit hint is DERIVED from the account and the device's
 * override slot, so syncing it up would upload a conclusion as though it were a setting.
 */
class VoiceInheritState(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Where one setting's inherit state lives.
     *
     * @param inheritingKey pref holding "this device is following the household"
     * @param defaultKey    pref holding the household's value, so a picker can render
     *                      "Default (Rachel)" even while this device OVERRIDES it. Null for
     *                      ids whose default name is resolved another way (personalityId's
     *                      comes from the personality catalogue).
     */
    data class Slot(val inheritingKey: String, val defaultKey: String?)

    companion object {
        private const val TAG = "VoiceInheritState"
        private const val PREFS_NAME = "dashie_lite_prefs"

        // ── The three ORIGINAL ids: pref spellings preserved byte-for-byte ──────────
        const val PERSONALITY_ID = "personalityId"
        const val WAKE_WORD = "wakeWord"
        const val VOICE_KEY = "voiceKey"

        // ── The five pipeline ids, new here ────────────────────────────────────────
        const val STT_PROVIDER = "sttProvider"
        const val TTS_PROVIDER = "ttsProvider"
        const val HA_STT_ENGINE_ID = "haSttEngineId"
        const val HA_TTS_ENGINE_ID = "haTtsEngineId"
        const val HA_TTS_VOICE_ID = "haTtsVoiceId"

        // ── The pref spellings, as NAMED constants in the file that owns them ──────
        //
        // 🔴 These are `const val KEY_*` rather than bare literals inside Slot(...) for a
        // reason that is not style: `lint:signout-scope` enumerates a file's pref keys from
        // `const val KEY_* = "..."` declarations and from read/write-shaped calls. A literal
        // that appears ONLY as a constructor argument is invisible to it — the gate then
        // reports the sign-out declarations in LitePrefsScopeTable as STALE and instructs
        // you to delete them, which would leave five live prefs on the device at sign-out
        // (the D-108 family). That is a far worse defect than the duplication §12.1 removed.
        //
        // The five ai_* spellings are the ORIGINAL shipped ones (see the class header): they
        // moved here from AiPreferences, they did not change.
        private const val KEY_PERSONALITY_INHERITING = "ai_personality_inheriting"
        private const val KEY_WAKE_WORD_INHERITING = "ai_wake_word_inheriting"
        private const val KEY_WAKE_WORD_DEFAULT_ID = "ai_wake_word_default_id"
        private const val KEY_VOICE_KEY_INHERITING = "ai_voice_key_inheriting"
        private const val KEY_VOICE_KEY_DEFAULT_KEY = "ai_voice_key_default_key"
        private const val KEY_STT_PROVIDER_INHERITING = "voice_stt_provider_inheriting"
        private const val KEY_STT_PROVIDER_DEFAULT = "voice_stt_provider_default"
        private const val KEY_TTS_PROVIDER_INHERITING = "voice_tts_provider_inheriting"
        private const val KEY_TTS_PROVIDER_DEFAULT = "voice_tts_provider_default"
        private const val KEY_HA_STT_ENGINE_INHERITING = "voice_ha_stt_engine_inheriting"
        private const val KEY_HA_STT_ENGINE_DEFAULT = "voice_ha_stt_engine_default"
        private const val KEY_HA_TTS_ENGINE_INHERITING = "voice_ha_tts_engine_inheriting"
        private const val KEY_HA_TTS_ENGINE_DEFAULT = "voice_ha_tts_engine_default"
        private const val KEY_HA_TTS_VOICE_INHERITING = "voice_ha_tts_voice_inheriting"
        private const val KEY_HA_TTS_VOICE_DEFAULT = "voice_ha_tts_voice_default"

        /**
         * id → storage. The ids match `OVERRIDE_SPECS` in
         * `js/data/settings/override-resolution.js` exactly, because the JS push names them
         * — see contract row 148 and the seam rule: one spelling, not two.
         */
        val SLOTS: Map<String, Slot> = mapOf(
            PERSONALITY_ID to Slot(KEY_PERSONALITY_INHERITING, null),
            WAKE_WORD to Slot(KEY_WAKE_WORD_INHERITING, KEY_WAKE_WORD_DEFAULT_ID),
            VOICE_KEY to Slot(KEY_VOICE_KEY_INHERITING, KEY_VOICE_KEY_DEFAULT_KEY),
            STT_PROVIDER to Slot(KEY_STT_PROVIDER_INHERITING, KEY_STT_PROVIDER_DEFAULT),
            TTS_PROVIDER to Slot(KEY_TTS_PROVIDER_INHERITING, KEY_TTS_PROVIDER_DEFAULT),
            HA_STT_ENGINE_ID to Slot(KEY_HA_STT_ENGINE_INHERITING, KEY_HA_STT_ENGINE_DEFAULT),
            HA_TTS_ENGINE_ID to Slot(KEY_HA_TTS_ENGINE_INHERITING, KEY_HA_TTS_ENGINE_DEFAULT),
            HA_TTS_VOICE_ID to Slot(KEY_HA_TTS_VOICE_INHERITING, KEY_HA_TTS_VOICE_DEFAULT)
        )

        /**
         * The ids carried on the `setVoiceSettings` blob. The other three ride
         * `setAiVoiceSettings`, because that is the blob their VALUES already travel on —
         * splitting a setting's value from its inherit flag across two bridge calls would
         * make them arrive at different times, and a flag applied against a stale value
         * renders "(Default)" beside something the user just chose.
         *
         * 🔴 Must equal `OVERRIDE_SPECS.voice`'s key set in the webapp
         * (js/data/settings/override-resolution.js). `lint:inherit-state` asserts it —
         * a key here with no JS sender is storage nothing writes, and a JS sender with no
         * key here is a field the delegate silently drops.
         */
        val VOICE_IDS: List<String> =
            listOf(STT_PROVIDER, TTS_PROVIDER, HA_STT_ENGINE_ID, HA_TTS_ENGINE_ID, HA_TTS_VOICE_ID)

        /**
         * THE LABEL CONVENTION, in exactly one place: `"<name> (Default)"` when inheriting,
         * the bare name otherwise, and never a lone "(Default)" with nothing in front of it.
         *
         * Pure and static so the settings FRAGMENT can apply it too. The fragment is the only
         * layer holding a picker's resolved label — the wiring would have to rebuild the whole
         * option list to know it — but it must not own a second spelling of the convention.
         * The console matched this form (0.9.41); three surfaces, one string.
         */
        fun decorate(name: String, inheriting: Boolean): String =
            if (name.isBlank() || !inheriting) name else "$name (Default)"

        /** Every pref key this class owns — for [SettingsSyncNotifier]'s exempt list. */
        val ALL_PREF_KEYS: List<String> =
            SLOTS.values.flatMap { listOfNotNull(it.inheritingKey, it.defaultKey) }
    }

    private fun slot(id: String): Slot? {
        val s = SLOTS[id]
        if (s == null) {
            // Standing rule 2: a registry miss is loud. Silently returning "not inheriting"
            // would render a household default as a per-device choice, which looks correct.
            android.util.Log.w(TAG, "DROP: no inherit slot for '$id' — treated as NOT inheriting")
        }
        return s
    }

    /** True when this device follows the household's value for [id]. Default false: an
     *  unknown state must not claim the value is inherited. */
    fun isInheriting(id: String): Boolean =
        slot(id)?.let { prefs.getBoolean(it.inheritingKey, false) } ?: false

    fun setInheriting(id: String, value: Boolean) {
        slot(id)?.let { prefs.edit().putBoolean(it.inheritingKey, value).commit() }
    }

    /** The household's value for [id] ("" when unknown or the id has no default slot). */
    fun defaultValue(id: String): String {
        val s = slot(id) ?: return ""
        val k = s.defaultKey ?: return ""
        return prefs.getString(k, "") ?: ""
    }

    fun setDefaultValue(id: String, value: String) {
        val s = slot(id) ?: return
        val k = s.defaultKey
        if (k == null) {
            android.util.Log.w(TAG, "DROP: '$id' has no default-value slot — '$value' not stored")
            return
        }
        prefs.edit().putString(k, value).commit()
    }

    /**
     * The household's label convention, in one place: `"<name> (Default)"` when this device
     * is inheriting, otherwise the bare name.
     *
     * 🔴 The trailing-suffix form is the TABLET's convention and the console was changed to
     * match it (console 0.9.41), not the other way round. Two surfaces spelling the same
     * relationship differently is how a user learns to distrust both.
     */
    fun label(id: String, name: String): String = decorate(name, isInheriting(id))
}
