package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.ConditionEvaluator
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsValueProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The household's ONE Gemini voice row (`voice.liveVoiceName` → conversationVoice) must be reachable whenever that
 * voice speaks: Live mode AND the straight Gemini TTS engine (the default since John 2026-10-14). It used to show only
 * for Live, so a Gemini-TTS household could not change its voice. Evaluated through the real ConditionEvaluator.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GeminiVoiceRowTest {

    private class Fake(val s: Map<String, String>, val b: Map<String, Boolean>) : SettingsValueProvider {
        override fun getBoolean(key: String) = b[key] ?: false
        override fun getString(key: String) = s[key]
        override fun getInt(key: String) = 0
        override fun setBoolean(key: String, value: Boolean) {}
        override fun setString(key: String, value: String) {}
        override fun setInt(key: String, value: Int) {}
    }

    private val row = VoiceAiPageSchema.create(hasAccount = true, cloudAvailable = true, haEnabled = true)
        .sections.flatMap { it.items }.first { it.id == "live_voice" } as SchemaItem.Picker

    private fun shown(agentMode: String, tts: String, customizing: Boolean = true) =
        ConditionEvaluator(Fake(
            mapOf("voice.agentMode" to agentMode, "voice.ttsSelection" to tts, "voice.ttsProvider" to tts),
            mapOf("voice.enabled" to true, "voiceEnabled" to true, "voice.voiceEnabled" to true, "voice.customizePipeline" to customizing),
        )).evaluate(row.visibleWhen)

    @Test fun `shown for the Gemini TTS engine without Live - the hidden-control bug`() {
        assertTrue(shown(agentMode = "dialog", tts = "gemini"))
    }

    @Test fun `CONTROL - still shown in Live mode`() {
        assertTrue(shown(agentMode = "live", tts = "dashie_cloud"))
    }

    @Test fun `NEGATIVE CONTROL - hidden when neither Live nor Gemini speaks`() {
        assertFalse(shown(agentMode = "dialog", tts = "dashie_cloud"))
        assertFalse(shown(agentMode = "dialog", tts = "android_voice"))
    }

    @Test fun `hidden with the pipeline uncustomized, like every pipeline row`() {
        assertFalse(shown(agentMode = "dialog", tts = "gemini", customizing = false))
    }

    @Test fun `labelled Gemini Voice and writes the one Gemini voice key`() {
        assertEquals("Gemini Voice", row.label)
        assertEquals("voice.liveVoiceName", row.settingKey)
    }
}
