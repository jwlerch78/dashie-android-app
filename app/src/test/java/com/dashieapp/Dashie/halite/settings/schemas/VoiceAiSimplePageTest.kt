package com.dashieapp.Dashie.halite.settings.schemas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Voice & AI on a simple-profile tablet (John 11-14): Personality stays; every model/engine/voice/format row goes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceAiSimplePageTest {

    private fun ids(simple: Boolean) = VoiceAiPageSchema.create(hasAccount = true, cloudAvailable = true, haEnabled = false,
        simple = simple).sections.flatMap { it.items }.map { it.id }.toSet()

    private val removed = setOf("pipeline_preset", "customize_pipeline", "ai_model", "live_voice", "stt_provider",
        "stt_provider_live", "tts_provider", "response_format", "display_format", "web_search_source",
        "retrieve_pictures", "picture_source")

    @Test fun `simple page keeps the household rows`() {
        val s = ids(simple = true)
        for (id in listOf("voice_enabled", "wake_word", "personality", "dialog_mode", "confirmation_sound", "sample_collection"))
            assertTrue("missing $id", id in s)
    }

    @Test fun `simple page drops every model, engine, voice and format row`() {
        assertEquals(emptySet<String>(), ids(simple = true) intersect removed)
    }

    @Test fun `CONTROL - the full page still has them`() {
        val full = ids(simple = false)
        for (id in listOf("pipeline_preset", "ai_model", "stt_provider", "tts_provider", "response_format", "retrieve_pictures"))
            assertTrue("full page lost $id", id in full)
    }
}
