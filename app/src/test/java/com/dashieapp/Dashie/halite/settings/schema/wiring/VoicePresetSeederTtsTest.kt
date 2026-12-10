package com.dashieapp.Dashie.halite.settings.schema.wiring

import com.dashieapp.Dashie.halite.preferences.AiPreferences
import com.dashieapp.Dashie.halite.preferences.VoicePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The Cloud preset's voice (John 2026-10-14: Gemini TTS is the default). Before, the seeder knew only
 * `dashie_cloud` as a cloud voice, so picking Cloud OVERWROTE a chosen Gemini with Dashie Cloud TTS.
 * Each "seeds X" leg sits beside a "keeps Y" leg, so a seeder that always writes one value fails one of them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoicePresetSeederTtsTest {

    private lateinit var voice: VoicePreferences
    private lateinit var ai: AiPreferences

    @Before fun setup() {
        val app = RuntimeEnvironment.getApplication()
        voice = VoicePreferences(app)
        ai = AiPreferences(app)
    }

    @Test fun `cloud preset seeds gemini over a local voice`() {
        voice.ttsProvider = VoicePreferences.TTS_ANDROID_VOICE
        VoicePresetSeeder.applyPreset(voice, ai, "cloud")
        assertEquals(VoicePreferences.TTS_GEMINI, voice.ttsProvider)
    }

    @Test fun `cloud preset keeps a chosen gemini - the overwrite bug`() {
        voice.ttsProvider = VoicePreferences.TTS_GEMINI
        VoicePresetSeeder.applyPreset(voice, ai, "cloud")
        assertEquals(VoicePreferences.TTS_GEMINI, voice.ttsProvider)
    }

    @Test fun `CONTROL - cloud preset keeps a chosen dashie cloud tts`() {
        voice.ttsProvider = VoicePreferences.TTS_DASHIE_CLOUD
        VoicePresetSeeder.applyPreset(voice, ai, "cloud")
        assertEquals(VoicePreferences.TTS_DASHIE_CLOUD, voice.ttsProvider)
    }

    @Test fun `revoked cloud access takes gemini off the cloud too`() {
        voice.ttsProvider = VoicePreferences.TTS_GEMINI
        VoicePresetSeeder.revertOffCloud(voice)
        assertEquals(VoicePreferences.TTS_ANDROID_VOICE, voice.ttsProvider)
    }

    @Test fun `gemini voice is billable`() {
        voice.voiceEnabled = true
        voice.voiceControlMethod = VoicePreferences.VOICE_METHOD_VOICE_ASSISTANT
        voice.sttProvider = VoicePreferences.STT_VA_DEFAULT
        voice.aiModel = VoicePreferences.AI_MODEL_HOME_ASSISTANT
        voice.ttsProvider = VoicePreferences.TTS_GEMINI
        assertTrue(voice.isBillableVoice)
    }
}
