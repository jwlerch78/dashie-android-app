package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import android.content.SharedPreferences

/**
 * AI-related preferences for Dashie.
 *
 * Manages settings that were previously only in JS localStorage (SettingsStore):
 * - AI enabled state, model selection
 * - Web search, picture retrieval
 * - Conversation memory settings
 * - Personality selection
 * - "Always use AI for chores" flag
 *
 * Uses the same SharedPreferences file as HalitePreferences for consistency.
 * Values are synced to JS via native-settings-listener.js.
 */
class AiPreferences(context: Context) {

    companion object {
        private const val PREFS_NAME = "dashie_lite_prefs"

        private const val KEY_AI_MODEL = "ai_model"
        private const val KEY_WEB_SEARCH_ENABLED = "ai_web_search_enabled"
        private const val KEY_RETRIEVE_PICTURES_ENABLED = "ai_retrieve_pictures_enabled"
        private const val KEY_PICTURE_SOURCE = "ai_picture_source"
        /** ai.pictureSource wire values (John 10-13). Mirror: image_search.choosePictureSource (brain). */
        const val PICTURE_SOURCE_FREE = "free"
        const val PICTURE_SOURCE_GOOGLE = "google"
        private const val KEY_PROMPT_FOR_FEEDBACK = "ai_prompt_for_feedback"
        private const val KEY_CONVERSATION_CONTEXT_ENABLED = "ai_conversation_context_enabled"
        private const val KEY_CONVERSATION_TIMEOUT = "ai_conversation_timeout"
        private const val KEY_PERSONALITY_ID = "ai_personality_id"
        private const val KEY_PERSONALITY_DISPLAY_NAME = "ai_personality_display_name"
        // 🔴 The five inherit-state pref spellings are NOT here. Their single owner is
        // VoiceInheritState.SLOTS, and the properties below delegate to it.
        // They were briefly left here as "documentation" and that was wrong: an unused
        // constant holding a live pref key is precisely what a future edit re-points a
        // property at, which silently reopens the second copy §12.1 closed. A dead string
        // beside a live one is not documentation, it is a loaded footgun.
        private const val KEY_ALWAYS_USE_AI = "voice_always_use_ai"

        const val DEFAULT_AI_MODEL = "claude-sonnet-4-6"
        const val DEFAULT_PERSONALITY_ID = "dashie"
        const val DEFAULT_CONVERSATION_TIMEOUT = 30
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * The ONE holder of inherit state (§12.1). The five properties below are thin accessors
     * over it — same pref keys, same call sites, one mechanism instead of eight booleans.
     * Same prefs FILE, so this is a re-spelling of where the logic lives, not a data move.
     */
    private val inherit = VoiceInheritState(context)

    /** AI assistant enabled (default: true) */
    /** AI model ID (e.g. "claude-sonnet-4-5-20250929") */
    var aiModel: String
        get() = prefs.getString(KEY_AI_MODEL, DEFAULT_AI_MODEL) ?: DEFAULT_AI_MODEL
        set(value) {
            val old = prefs.getString(KEY_AI_MODEL, DEFAULT_AI_MODEL) ?: DEFAULT_AI_MODEL
            prefs.edit().putString(KEY_AI_MODEL, value).commit()
            // Same underlying key ("ai_model" in dashie_lite_prefs) as VoicePreferences.aiModel —
            // both writers must keep the brain-route cache honest. See AiModelChangeGuard.
            AiModelChangeGuard.noteAiModelChanged(prefs, old, value)
        }

    /** Web search enabled for AI responses (default: true) */
    var webSearchEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEB_SEARCH_ENABLED, true)
        set(value) { prefs.edit().putBoolean(KEY_WEB_SEARCH_ENABLED, value).commit() }

    /** Retrieve pictures in AI responses (default: false) */
    var retrievePicturesEnabled: Boolean
        get() = prefs.getBoolean(KEY_RETRIEVE_PICTURES_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_RETRIEVE_PICTURES_ENABLED, value).commit() }

    /** Where pictures come from (John 10-13): "free" (Wikipedia, Commons, Pexels: the default; unset = free) or
     *  "google" (Google Images via Serper, billed; only when the household has credits, else the brain uses free).
     *  Account-scoped like [retrievePicturesEnabled]: round-trips to user_settings.ai.pictureSource. */
    var pictureSource: String
        get() = prefs.getString(KEY_PICTURE_SOURCE, PICTURE_SOURCE_FREE) ?: PICTURE_SOURCE_FREE
        set(value) { prefs.edit().putString(KEY_PICTURE_SOURCE, value).commit() }

    /** Prompt for thumbs up/down feedback after voice responses (default: true; the
     *  feature itself is alpha-gated via feature_access 'voice_feedback'). Account-scoped. */
    var promptForFeedback: Boolean
        get() = prefs.getBoolean(KEY_PROMPT_FOR_FEEDBACK, true)
        set(value) { prefs.edit().putBoolean(KEY_PROMPT_FOR_FEEDBACK, value).commit() }

    /** Conversation memory enabled (default: false) */
    var conversationContextEnabled: Boolean
        get() = prefs.getBoolean(KEY_CONVERSATION_CONTEXT_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_CONVERSATION_CONTEXT_ENABLED, value).commit() }

    /** Conversation memory timeout in minutes (0 = never expire, default: 30) */
    var conversationTimeout: Int
        get() = prefs.getInt(KEY_CONVERSATION_TIMEOUT, DEFAULT_CONVERSATION_TIMEOUT)
        set(value) { prefs.edit().putInt(KEY_CONVERSATION_TIMEOUT, value).commit() }

    /** Active personality ID (default: "dashie") */
    var personalityId: String
        get() = prefs.getString(KEY_PERSONALITY_ID, DEFAULT_PERSONALITY_ID) ?: DEFAULT_PERSONALITY_ID
        set(value) { prefs.edit().putString(KEY_PERSONALITY_ID, value).commit() }

    /** Cached display name for the active personality (avoids hardcoded mapping) */
    var personalityDisplayName: String
        get() = prefs.getString(KEY_PERSONALITY_DISPLAY_NAME, "Dashie") ?: "Dashie"
        set(value) { prefs.edit().putString(KEY_PERSONALITY_DISPLAY_NAME, value).commit() }

    /** GAP-2: true when the device is INHERITING the account default personality (no per-device
     *  override), so the Voice & AI summary can render "Default (<name>)". Kotlin can't compute
     *  this (it only holds the effective value); JS pushes it via setAiVoiceSettings. */
    var personalityInheriting: Boolean
        get() = inherit.isInheriting(VoiceInheritState.PERSONALITY_ID)
        set(value) { inherit.setInheriting(VoiceInheritState.PERSONALITY_ID, value) }

    /** GAP-2: true when the device is INHERITING the account default WAKE WORD (no per-device
     *  override), so the Voice & AI summary / picker can render "Default (<name>)". JS pushes it. */
    var wakeWordInheriting: Boolean
        get() = inherit.isInheriting(VoiceInheritState.WAKE_WORD)
        set(value) { inherit.setInheriting(VoiceInheritState.WAKE_WORD, value) }

    /** GAP-2: the account default wake-word MODEL ID (e.g. "hey_dashie"), pushed by JS. The picker
     *  maps it to a friendly name for the "Default (X)" row even while the device overrides. */
    var wakeWordDefaultId: String
        get() = inherit.defaultValue(VoiceInheritState.WAKE_WORD)
        set(value) { inherit.setDefaultValue(VoiceInheritState.WAKE_WORD, value) }

    /** GAP-2 Piece B: true when the device is INHERITING the account default CLOUD VOICE
     *  (ai.defaultVoiceKey — no per-device override). Seeds the personality picker's Voice
     *  line instantly; JS pushes it via setAiVoiceSettings. */
    var voiceKeyInheriting: Boolean
        get() = inherit.isInheriting(VoiceInheritState.VOICE_KEY)
        set(value) { inherit.setInheriting(VoiceInheritState.VOICE_KEY, value) }

    /** GAP-2 Piece B: the account default cloud voice KEY (e.g. "AMY"), pushed by JS. The
     *  picker prettifies it for the "Default (X)" seed render; the async bridge fetch
     *  (voiceKeyDefaultStateForNative) replaces it with the exact DB name. */
    var voiceKeyDefaultKey: String
        get() = inherit.defaultValue(VoiceInheritState.VOICE_KEY)
        set(value) { inherit.setDefaultValue(VoiceInheritState.VOICE_KEY, value) }

    /** Always route chore completions through AI (bypasses fast path, default: false) */
    var alwaysUseAI: Boolean
        get() = prefs.getBoolean(KEY_ALWAYS_USE_AI, false)
        set(value) { prefs.edit().putBoolean(KEY_ALWAYS_USE_AI, value).commit() }
}
