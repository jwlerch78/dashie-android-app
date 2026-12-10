package com.dashieapp.Dashie.halite.voice.tts

import com.dashieapp.Dashie.halite.voice.tts.TtsLadder.Rung
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The voice ladders John approved on 2026-10-15 (VH board card q4), as exact lists: every rung, in order.
 * Default: Gemini key → Inworld credits → ElevenLabs key → device. Inworld personality: Inworld credits →
 * its ElevenLabs alternate on the key → device. ElevenLabs personality: key → credits → device.
 */
class TtsLadderTest {
    private val bella = "EXAVITQu4vr4xnSDxMaL"
    private val butler = BrainVoice("Clive", "inworld", "cwo4ramDmreHdb4b1Jxz", "elevenlabs")

    @Test fun `default voice - all four rungs in John's order`() {
        assertEquals(listOf(Rung.GeminiKey("Aoede"), Rung.Credits("inworld", null), Rung.HouseholdKey("elevenlabs", bella), Rung.Device),
            TtsLadder.forGemini("Aoede", bella, keyPathPossible = true, creditsBlocked = false))
    }

    @Test fun `default voice - Gemini on CREDITS is never a rung`() {
        val all = TtsLadder.forGemini("Aoede", bella, keyPathPossible = true, creditsBlocked = false) +
            TtsLadder.forGemini("Aoede", bella, keyPathPossible = false, creditsBlocked = false)
        assertEquals(emptyList<Rung>(), all.filter { it is Rung.Credits && it.vendor != "inworld" })
    }

    @Test fun `default voice - no HA means credits then device, out of credits means keys then device`() {
        assertEquals(listOf(Rung.Credits("inworld", null), Rung.Device),
            TtsLadder.forGemini("Aoede", bella, keyPathPossible = false, creditsBlocked = false))
        assertEquals(listOf(Rung.GeminiKey("Aoede"), Rung.HouseholdKey("elevenlabs", bella), Rung.Device),
            TtsLadder.forGemini("Aoede", bella, keyPathPossible = true, creditsBlocked = true))
        assertEquals(listOf(Rung.Device), TtsLadder.forGemini("Aoede", bella, keyPathPossible = false, creditsBlocked = true))
    }

    @Test fun `Inworld personality - Inworld credits, then its ElevenLabs ALTERNATE on the key, then device`() {
        assertEquals(listOf(Rung.Credits("inworld", "Clive"), Rung.HouseholdKey("elevenlabs", "cwo4ramDmreHdb4b1Jxz"), Rung.Device),
            TtsLadder.forPersonality(butler, inworld = true, fallbackElevenLabsVoice = bella, keyPathPossible = true, creditsBlocked = false))
        assertEquals(listOf(Rung.HouseholdKey("elevenlabs", "cwo4ramDmreHdb4b1Jxz"), Rung.Device),
            TtsLadder.forPersonality(butler, inworld = true, fallbackElevenLabsVoice = bella, keyPathPossible = true, creditsBlocked = true))
    }

    @Test fun `Inworld personality with NO alternate (Princess until John picks) - never borrows another voice`() {
        val princess = BrainVoice("Hana", "inworld")
        assertEquals(listOf(Rung.Credits("inworld", "Hana"), Rung.Device),
            TtsLadder.forPersonality(princess, inworld = true, fallbackElevenLabsVoice = bella, keyPathPossible = true, creditsBlocked = false))
        // an alternate from a vendor this tablet has no key path for is not used either
        assertEquals(listOf(Rung.Device), TtsLadder.forPersonality(princess.copy(altId = "x", altProvider = "openai"),
            inworld = true, fallbackElevenLabsVoice = bella, keyPathPossible = true, creditsBlocked = true))
    }

    @Test fun `ElevenLabs personality - the household key first, then credits, then device`() {
        val wizard = BrainVoice("xKVZyzPbevL5aE4ZEkHJ", "elevenlabs")
        assertEquals(listOf(Rung.HouseholdKey("elevenlabs", wizard.id!!), Rung.Credits("elevenlabs", wizard.id), Rung.Device),
            TtsLadder.forPersonality(wizard, inworld = false, fallbackElevenLabsVoice = bella, keyPathPossible = true, creditsBlocked = false))
        assertEquals(listOf(Rung.Credits("elevenlabs", wizard.id), Rung.Device),
            TtsLadder.forPersonality(wizard, inworld = false, fallbackElevenLabsVoice = bella, keyPathPossible = false, creditsBlocked = false))
    }

    // ── voice_fixed (John 2026-11-13): a personality's own voice outranks the device's Gemini setting ──

    @Test fun `a fixed personality voice outranks the Gemini setting`() {
        assertEquals(true, TtsLadder.personalityOutranksGemini(BrainVoice("rHWSYoq8UlV0YIBKMryp", "elevenlabs", fixed = true)))
    }

    @Test fun `Dashie's preferred voice and an older brain keep the Gemini ladder`() {
        assertEquals(false, TtsLadder.personalityOutranksGemini(BrainVoice("21m00Tcm4TlvDq8ikWAM", "elevenlabs")))   // no voice_fixed
        assertEquals(false, TtsLadder.personalityOutranksGemini(BrainVoice.NONE))                                   // canned line
        assertEquals(false, TtsLadder.personalityOutranksGemini(BrainVoice("", "elevenlabs", fixed = true)))         // nothing to speak
    }

    @Test fun `the brain's voice_fixed reaches the BrainVoice the router gets`() {
        val turn = com.dashieapp.Dashie.halite.voice.BrainConverseClient.Result(
            voice = "Duuude.", text = null, action = null, voiceId = "rHWSYoq8UlV0YIBKMryp", voiceProvider = "elevenlabs", voiceFixed = true)
        assertEquals(BrainVoice("rHWSYoq8UlV0YIBKMryp", "elevenlabs", fixed = true), turn.brainVoice)
        assertEquals(false, turn.copy(voiceFixed = false).brainVoice.fixed)   // control: the flag is what moved
    }

    @Test fun `the provider literals are the brain's voice_provider values`() {
        assertEquals("inworld", TtsLadder.PROVIDER_INWORLD)
        assertEquals("elevenlabs", TtsLadder.PROVIDER_ELEVENLABS)
    }
}
