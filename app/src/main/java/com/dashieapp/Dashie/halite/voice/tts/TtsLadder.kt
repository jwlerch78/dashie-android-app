package com.dashieapp.Dashie.halite.voice.tts

import com.dashieapp.Dashie.halite.preferences.VoicePreferences

/**
 * The brain's voice for one reply: the personality's voice + its owning vendor, and the voice's optional
 * ALTERNATE (tts_voices.alt_*), spoken on the household's own key when the primary vendor cannot.
 * Wire: voice_id / voice_provider / voice_alt_id / voice_alt_provider (BrainConverseClient). All nullable:
 * an older brain sends no alternate, and a canned line sends nothing at all.
 */
data class BrainVoice(
    val id: String? = null,
    val provider: String? = null,
    val altId: String? = null,
    val altProvider: String? = null,
    /** The brain's `voice_fixed`: [id] is the personality's OWN voice (voice_mode='fixed'). */
    val fixed: Boolean = false,
) {
    companion object { val NONE = BrainVoice() }
}

/**
 * WHICH SOURCES speak a reply, in order (John 2026-10-15, approved verbatim on VH's board card q4). Pure: the
 * router ([CloudTtsRouter]) walks the list and moves to the next rung when one cannot speak.
 *
 *   Default voice (voice.ttsProvider = gemini):  Gemini on the household key → Inworld (Ashley) on credits →
 *                                                ElevenLabs on the household key → device voice.
 *                                                (Gemini on CREDITS is not a rung: it would always beat Inworld.)
 *   Inworld personality (Butler, Pirate, …):     Inworld on credits → its ElevenLabs ALTERNATE on the household
 *                                                key → device voice.
 *   ElevenLabs personality (Wizard, …):          ElevenLabs on the household key → ElevenLabs on credits → device.
 *
 * Credits rungs are left out when credits are exhausted ([creditsBlocked]); key rungs when this tablet has no HA
 * to ask ([keyPathPossible]). The walk adds Ruling A (John 10-12): after a key failure that is NOT the key's
 * fault, no credits rung speaks.
 */
object TtsLadder {
    /** The brain's voice_provider values this tablet speaks. One producer: the tts_voices provider CHECK
     *  (JS_KOTLIN_CONTRACTS row "voice_provider", gated by staging lint:voice-options). */
    const val PROVIDER_INWORLD = "inworld"
    const val PROVIDER_ELEVENLABS = "elevenlabs"

    sealed class Rung {
        /** The household's Gemini key, via HA → add-on (no voice_provider on the wire: the add-on's Gemini lane). */
        data class GeminiKey(val voiceName: String) : Rung()
        /** Dashie's edge fn on credits. [voiceId] null = that vendor's default (Inworld Ashley / ElevenLabs Bella). */
        data class Credits(val vendor: String, val voiceId: String?) : Rung()
        /** The household's own key for [provider], via HA → add-on, speaking [voiceId]. */
        data class HouseholdKey(val provider: String, val voiceId: String) : Rung()
        object Device : Rung() { override fun toString() = "Device" }
    }

    /** The default (Gemini) voice. [elevenLabsVoice] = this device's ElevenLabs voice, or Bella. */
    fun forGemini(geminiVoice: String, elevenLabsVoice: String, keyPathPossible: Boolean, creditsBlocked: Boolean): List<Rung> =
        listOfNotNull(
            Rung.GeminiKey(geminiVoice).takeIf { keyPathPossible },
            Rung.Credits(PROVIDER_INWORLD, null).takeIf { !creditsBlocked },
            Rung.HouseholdKey(PROVIDER_ELEVENLABS, elevenLabsVoice).takeIf { keyPathPossible && elevenLabsVoice.isNotBlank() },
            Rung.Device,
        )

    /** A personality's voice ([VoicePreferences.TTS_DASHIE_CLOUD]). [inworld] = [CloudTtsRouter.brainVendor]'s pick. */
    fun forPersonality(voice: BrainVoice, inworld: Boolean, fallbackElevenLabsVoice: String,
                       keyPathPossible: Boolean, creditsBlocked: Boolean): List<Rung> {
        val id = voice.id?.takeIf { it.isNotBlank() }
        if (inworld) {
            val alt = voice.altId?.takeIf { it.isNotBlank() && voice.altProvider?.lowercase() == PROVIDER_ELEVENLABS }
            return listOfNotNull(
                Rung.Credits(PROVIDER_INWORLD, id).takeIf { !creditsBlocked },
                alt?.let { Rung.HouseholdKey(PROVIDER_ELEVENLABS, it) }?.takeIf { keyPathPossible },
                Rung.Device,
            )
        }
        val elVoice = id ?: fallbackElevenLabsVoice
        return listOfNotNull(
            Rung.HouseholdKey(PROVIDER_ELEVENLABS, elVoice).takeIf { keyPathPossible && elVoice.isNotBlank() },
            Rung.Credits(PROVIDER_ELEVENLABS, elVoice.takeIf { it.isNotBlank() }).takeIf { !creditsBlocked },
            Rung.Device,
        )
    }

    /**
     * Does this reply take the personality's ladder even though the device's voice setting is Gemini?
     * Yes when the brain says the voice is the personality's own (Surfer, Pirate, Butler, …): John
     * 2026-11-13, "we had designed a ladder for each personality". Field: a Kingtop on Surfer Dude spoke
     * Gemini Leda every turn once Gemini became the default setting. Dashie (a preferred voice) and an
     * older brain (no voice_fixed) keep the Gemini ladder.
     */
    fun personalityOutranksGemini(voice: BrainVoice): Boolean = voice.fixed && !voice.id.isNullOrBlank()

    /** The engine id a rung reports to voice_turn_timing.tts_engine (device rungs report the device engine). */
    fun engineOf(r: Rung): String = when (r) {
        is Rung.GeminiKey -> VoicePreferences.TTS_GEMINI
        is Rung.Credits -> r.vendor
        is Rung.HouseholdKey -> r.provider
        Rung.Device -> "device"
    }
}
