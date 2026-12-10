package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SchemaPickerOption
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * STT preset filtering reads ONE notion of locality (VoiceAiOptions.STT_LOCALITY, a gated mirror of the
 * canonical STT_PROVIDER_LOCALITY) and keeps the metered edition gate separate (O, 2026-10-08).
 */
class VoiceAiPresetLocalityTest {

    private val stt = listOf("dashie_cloud", "sherpa_moonshine_base", "android_voice", "ha_engine", "va_default", "gemini")
        .map { SchemaPickerOption(it, it) }

    private fun ids(preset: String, metered: Boolean, locality: Map<String, String>? = VoiceAiOptions.STT_LOCALITY) =
        VoiceAiOptions.filterByPreset(preset, stt, metered, locality).map { it.value }

    @Test
    fun `byok gemini is never offered under local or ha voice assist`() {
        for (metered in listOf(true, false)) for (p in listOf("local", "ha_assist")) {
            assertEquals("$p metered=$metered",
                listOf("sherpa_moonshine_base", "android_voice", "ha_engine", "va_default"), ids(p, metered))
        }
    }

    @Test
    fun `hybrid offers gemini, and dashie cloud only when metered cloud is offered`() {
        assertEquals(stt.map { it.value }, ids("hybrid", metered = true))
        assertEquals("the edition gate must hold in EVERY branch, hybrid included",
            listOf("sherpa_moonshine_base", "android_voice", "ha_engine", "va_default", "gemini"),
            ids("hybrid", metered = false))
    }

    @Test
    fun `cloud preset is the cloud-located rows, minus metered ones on a no-metered edition`() {
        assertEquals(listOf("dashie_cloud", "gemini"), ids("cloud", metered = true))
        assertEquals(listOf("gemini"), ids("cloud", metered = false))
    }

    @Test
    fun `without a locality map (TTS) the metered-only rule is unchanged`() {
        val tts = listOf("dashie_cloud", "android_voice", "ha_engine").map { SchemaPickerOption(it, it) }
        fun t(p: String, m: Boolean) = VoiceAiOptions.filterByPreset(p, tts, m).map { it.value }
        assertEquals(listOf("android_voice", "ha_engine"), t("local", true))
        assertEquals(listOf("dashie_cloud"), t("cloud", true))
        assertEquals(listOf("dashie_cloud", "android_voice", "ha_engine"), t("hybrid", true))
        assertEquals(listOf("android_voice", "ha_engine"), t("hybrid", false))
        assertEquals(listOf("android_voice", "ha_engine"), t("cloud", false))
    }

    // ── TTS: the Gemini default voice (John 2026-10-14) ──
    private val ttsAll = listOf("gemini", "dashie_cloud", "android_voice", "ha_engine", "va_default", "local_url")
        .map { SchemaPickerOption(it, it) }
    private fun tts(p: String, m: Boolean) =
        VoiceAiOptions.filterByPreset(p, ttsAll, m, VoiceAiOptions.TTS_LOCALITY).map { it.value }

    @Test
    fun `tts cloud preset offers gemini, and dashie cloud only when metered`() {
        assertEquals(listOf("gemini", "dashie_cloud"), tts("cloud", true))
        assertEquals(listOf("gemini"), tts("cloud", false))
    }

    @Test
    fun `tts gemini is never offered under local or ha voice assist`() {
        for (m in listOf(true, false)) for (p in listOf("local", "ha_assist"))
            assertEquals("$p metered=$m", listOf("android_voice", "ha_engine", "va_default", "local_url"), tts(p, m))
    }

    @Test
    fun `the tts picker offers gemini first and its id is the TTS_GEMINI wire value`() {
        val ids = VoiceAiOptions.ttsOptions(hasAccount = false).map { it.value }
        assertEquals(com.dashieapp.Dashie.halite.preferences.VoicePreferences.TTS_GEMINI, ids.first())
        assertEquals("every offered fixed id has a locality", emptyList<String>(),
            ids.filter { it !in VoiceAiOptions.TTS_LOCALITY })
    }

    @Test
    fun `isCloudTts covers both cloud voices and nothing local`() {
        val vp = com.dashieapp.Dashie.halite.preferences.VoicePreferences
        assertEquals(listOf(true, true, false, false, false, false),
            listOf("gemini", "dashie_cloud", "android_voice", "ha_engine", "va_default", "local_url").map { vp.isCloudTts(it) })
    }
}
