package com.dashieapp.Dashie.halite.voice.tts

import com.dashieapp.Dashie.halite.preferences.VoicePreferences
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The brain's voice_provider → cloud vendor. Before 2026-10-11 the rule was "anything not
 * elevenlabs is Inworld", so an unknown provider (e.g. a Gemini voice) reached inworld-tts with a
 * voice it does not have and failed as SILENCE. Unknown still speaks Inworld, but is now named.
 */
class CloudTtsRouterVendorTest {
    private val auto = VoicePreferences.CLOUD_TTS_AUTO
    private fun pick(p: String?) = CloudTtsRouter.brainVendor(auto, p)

    @Test fun `known providers route as before`() {
        assertEquals(CloudTtsRouter.VendorPick(inworld = true), pick("inworld"))
        assertEquals(CloudTtsRouter.VendorPick(inworld = false), pick("elevenlabs"))
        assertEquals(CloudTtsRouter.VendorPick(inworld = false), pick("ElevenLabs"))
    }

    @Test fun `no provider (a follow-up) is the Inworld default, not an unknown`() {
        assertEquals(CloudTtsRouter.VendorPick(inworld = true), pick(null))
        assertEquals(CloudTtsRouter.VendorPick(inworld = true), pick(""))
    }

    @Test fun `an unknown provider still speaks Inworld but is NAMED`() {
        assertEquals(CloudTtsRouter.VendorPick(inworld = true, unknown = "gemini"), pick("gemini"))
    }

    @Test fun `the dev override wins over the brain`() {
        assertEquals(CloudTtsRouter.VendorPick(inworld = true), CloudTtsRouter.brainVendor(VoicePreferences.CLOUD_TTS_INWORLD, "elevenlabs"))
        assertEquals(CloudTtsRouter.VendorPick(inworld = false), CloudTtsRouter.brainVendor(VoicePreferences.CLOUD_TTS_ELEVENLABS, "inworld"))
    }
}
