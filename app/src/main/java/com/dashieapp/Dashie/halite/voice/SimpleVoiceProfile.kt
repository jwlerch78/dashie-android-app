package com.dashieapp.Dashie.halite.voice

import android.content.Context
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.SimpleCloudPreferences
import com.dashieapp.Dashie.halite.preferences.VoicePreferences

/**
 * The SIMPLE VOICE PROFILE — the tablet half (John 2026-11-14).
 *
 * John, verbatim: "for non-HA households without advanced controls turned on … standardize on a single
 * ai model (Google Gemini) in full screen display mode with photos on and web search on. No selection of
 * voices beyond the one the personality selects. No selection of the TTS or STT engines." 11-14 answers:
 * "advanced" = the existing Advanced Tablet Controls toggle; the voice is "our preferred option for each
 * personality here leveraging all available services"; stored choices are KEPT, so turning advanced on
 * brings them back.
 *
 * Two halves, one flag (contract row 265):
 *  - the BRAIN half (model, web search, pictures, the personality's voice) is `simple-profile.ts`; the
 *    tablet only sends [WIRE] on the brain request;
 *  - the DEVICE half is [Effective] below: what the voice PIPELINE reads instead of the stored value.
 *
 * 🔴 WHY AN OVERLAY AND NOT A REWRITE OF THE STORED PREFS — and why only the pipeline reads it.
 * The stored values are household settings: `voice.ttsProvider` etc. are ACCOUNT keys, and the JS bridge
 * reads the VoicePreferences getters back and saves differences (JsBridgeVoiceDelegate). Forcing the
 * getters, or writing the simple values, would upload them to the account and reach the household's other
 * tablets, and decision 4 (keep what they had) would be lost. So settings, sync, bridge and diagnostics
 * keep reading the stored getters; only the pipeline decision points read `prefs.voice.effective`.
 */
object SimpleVoiceProfile {

    /** The `voice_profile` value on the brain request (`types.ts` VoiceRequest.voice_profile). */
    const val WIRE = "simple"

    /**
     * The trigger, signed in only:
     *  - HA OFF: Advanced Tablet Controls off (John 11-14);
     *  - HA ON: the per-tablet "Simple Cloud" opt-in (John 11-16), which OVERRIDES Advanced Tablet Controls
     *    ("Yes - it overrides that"). The opt-in is only offered with HA on, so with HA off it is ignored.
     */
    fun isActive(signedIn: Boolean, haEnabled: Boolean, advancedTabletControls: Boolean, simpleCloud: Boolean = false): Boolean =
        signedIn && (if (haEnabled) simpleCloud else !advancedTabletControls)

    fun isActive(conn: ConnectionPreferences, simpleCloud: Boolean): Boolean =
        isActive(conn.hasSupabaseJwt, conn.haEnabled, conn.advancedTabletControlsEnabled, simpleCloud)

    /** The one call every runtime site makes: reads both prefs files. */
    fun isActive(context: Context): Boolean =
        isActive(ConnectionPreferences(context), SimpleCloudPreferences(context).enabled)

    /**
     * What the voice pipeline runs. With [active] false every property is the stored value, unchanged.
     * Pure over [stored], so it is JVM-testable without SharedPreferences.
     */
    class Effective(private val stored: Stored, val active: Boolean) {
        /** Read & Display — the reply is spoken AND shown. */
        val responseHandling: String
            get() = if (active) VoicePreferences.RESPONSE_HANDLING_READ_AND_DISPLAY else stored.responseHandling()
        val showResponses: Boolean
            get() = responseHandling == VoicePreferences.RESPONSE_HANDLING_READ_AND_DISPLAY ||
                responseHandling == VoicePreferences.RESPONSE_HANDLING_DISPLAY_ONLY
        val readResponsesAloud: Boolean
            get() = responseHandling == VoicePreferences.RESPONSE_HANDLING_READ_AND_DISPLAY ||
                responseHandling == VoicePreferences.RESPONSE_HANDLING_READ_ONLY
        /** Full Screen. */
        val displayFormat: String
            get() = if (active) VoicePreferences.DISPLAY_FORMAT_FULLSCREEN else stored.displayFormat()
        /** Dashie Cloud speech: the personality's own voice, walked down its ladder (TtsLadder.forPersonality). */
        val ttsProvider: String
            get() = if (active) VoicePreferences.TTS_DASHIE_CLOUD else stored.ttsProvider()
        /** The Dashie brain, never HA's conversation agent. */
        val voiceControlMethod: String
            get() = if (active) VoicePreferences.VOICE_METHOD_DASHIE_CLOUD else stored.voiceControlMethod()
        /** No customized pipeline: STT resolves to Dashie Cloud from [voiceControlMethod] (SttProviderFactory). */
        val customizePipeline: Boolean
            get() = if (active) false else stored.customizePipeline()
        val voicePipelineMode: String
            get() = if (active) VoicePreferences.VOICE_PIPELINE_MODE_AI else stored.voicePipelineMode()
        /** One AI model ⇒ never Gemini Live; a household that had Live keeps a conversation (dialog). */
        fun agentMode(storedMode: String): String = if (active && storedMode == "live") "dialog" else storedMode
    }

    /** The stored values, read lazily (each getter hits SharedPreferences). */
    class Stored(
        val responseHandling: () -> String,
        val displayFormat: () -> String,
        val ttsProvider: () -> String,
        val voiceControlMethod: () -> String,
        val customizePipeline: () -> Boolean,
        val voicePipelineMode: () -> String,
    )
}
