package com.dashieapp.Dashie.halite.voice

import com.dashieapp.Dashie.halite.preferences.VoicePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The simple voice profile (John 2026-11-14): no HA + Advanced Tablet Controls off ⇒ Read & Display, Full Screen,
 * the personality's voice ladder (Dashie Cloud TTS), Dashie Cloud STT, the Dashie brain, never Live. Every test of
 * an override pairs with the INACTIVE control, which must return the stored value — so a green is not a constant.
 */
class SimpleVoiceProfileTest {

    // A household that chose everything the profile overrides: HA-Assist method, Gemini voice, a customized local
    // pipeline, notification cards, display-only replies.
    private val stored = SimpleVoiceProfile.Stored(
        responseHandling = { VoicePreferences.RESPONSE_HANDLING_DISPLAY_ONLY },
        displayFormat = { VoicePreferences.DISPLAY_FORMAT_NOTIFICATION },
        ttsProvider = { VoicePreferences.TTS_GEMINI },
        voiceControlMethod = { VoicePreferences.VOICE_METHOD_VOICE_ASSISTANT },
        customizePipeline = { true },
        voicePipelineMode = { VoicePreferences.VOICE_PIPELINE_MODE_HA },
    )

    @Test fun `trigger - signed in, HA off, advanced off`() {
        assertTrue(SimpleVoiceProfile.isActive(signedIn = true, haEnabled = false, advancedTabletControls = false))
        assertFalse(SimpleVoiceProfile.isActive(signedIn = true, haEnabled = true, advancedTabletControls = false))
        assertFalse(SimpleVoiceProfile.isActive(signedIn = true, haEnabled = false, advancedTabletControls = true))
        assertFalse(SimpleVoiceProfile.isActive(signedIn = false, haEnabled = false, advancedTabletControls = false))
    }

    // "Simple Cloud" (John 11-16): with HA on, the per-tablet opt-in decides, and it overrides Advanced Tablet Controls.
    @Test fun `trigger - HA on follows Simple Cloud, which overrides advanced`() {
        assertTrue(SimpleVoiceProfile.isActive(signedIn = true, haEnabled = true, advancedTabletControls = false, simpleCloud = true))
        assertTrue(SimpleVoiceProfile.isActive(signedIn = true, haEnabled = true, advancedTabletControls = true, simpleCloud = true))
        // Controls: opt-in off keeps the full profile with HA on, whatever advanced says.
        assertFalse(SimpleVoiceProfile.isActive(signedIn = true, haEnabled = true, advancedTabletControls = false, simpleCloud = false))
        assertFalse(SimpleVoiceProfile.isActive(signedIn = true, haEnabled = true, advancedTabletControls = true, simpleCloud = false))
        // Signed out never runs the profile, opt-in or not.
        assertFalse(SimpleVoiceProfile.isActive(signedIn = false, haEnabled = true, advancedTabletControls = false, simpleCloud = true))
    }

    @Test fun `trigger - HA off ignores Simple Cloud (it is only offered with HA on)`() {
        assertTrue(SimpleVoiceProfile.isActive(signedIn = true, haEnabled = false, advancedTabletControls = false, simpleCloud = true))
        assertFalse(SimpleVoiceProfile.isActive(signedIn = true, haEnabled = false, advancedTabletControls = true, simpleCloud = true))
    }

    @Test fun `active - the profile values win over every stored choice`() {
        val e = SimpleVoiceProfile.Effective(stored, active = true)
        assertEquals(VoicePreferences.RESPONSE_HANDLING_READ_AND_DISPLAY, e.responseHandling)
        assertTrue(e.showResponses)
        assertTrue(e.readResponsesAloud)
        assertEquals(VoicePreferences.DISPLAY_FORMAT_FULLSCREEN, e.displayFormat)
        assertEquals(VoicePreferences.TTS_DASHIE_CLOUD, e.ttsProvider)
        assertEquals(VoicePreferences.VOICE_METHOD_DASHIE_CLOUD, e.voiceControlMethod)
        assertFalse(e.customizePipeline)
        assertEquals(VoicePreferences.VOICE_PIPELINE_MODE_AI, e.voicePipelineMode)
        assertEquals("dialog", e.agentMode("live"))
        assertEquals("single", e.agentMode("single"))
        assertEquals("dialog", e.agentMode("dialog"))
    }

    @Test fun `CONTROL - inactive returns the stored values unchanged`() {
        val e = SimpleVoiceProfile.Effective(stored, active = false)
        assertEquals(VoicePreferences.RESPONSE_HANDLING_DISPLAY_ONLY, e.responseHandling)
        assertTrue(e.showResponses)
        assertFalse(e.readResponsesAloud)
        assertEquals(VoicePreferences.DISPLAY_FORMAT_NOTIFICATION, e.displayFormat)
        assertEquals(VoicePreferences.TTS_GEMINI, e.ttsProvider)
        assertEquals(VoicePreferences.VOICE_METHOD_VOICE_ASSISTANT, e.voiceControlMethod)
        assertTrue(e.customizePipeline)
        assertEquals(VoicePreferences.VOICE_PIPELINE_MODE_HA, e.voicePipelineMode)
        assertEquals("live", e.agentMode("live"))
    }

    @Test fun `active - STT resolves to Dashie Cloud through the real factory`() {
        val e = SimpleVoiceProfile.Effective(stored, active = true)
        assertEquals(VoicePreferences.STT_DASHIE_CLOUD,
            SttProviderFactory.resolveEffectiveStt(e.customizePipeline, "local_stt_url", e.voiceControlMethod))
        val off = SimpleVoiceProfile.Effective(stored, active = false)
        assertEquals("control: the stored customized engine", "local_stt_url",
            SttProviderFactory.resolveEffectiveStt(off.customizePipeline, "local_stt_url", off.voiceControlMethod))
    }

    @Test fun `active - TTS routes to the CLOUD engine (the personality ladder), not GEMINI`() {
        val e = SimpleVoiceProfile.Effective(stored, active = true)
        val route = TtsRoutePlan.resolve(e.ttsProvider, null, false, false, false)
        assertEquals(TtsRoutePlan.Engine.CLOUD, route.engine)
        val off = SimpleVoiceProfile.Effective(stored, active = false)
        assertEquals(TtsRoutePlan.Engine.GEMINI, TtsRoutePlan.resolve(off.ttsProvider, null, false, false, false).engine)
    }
}
