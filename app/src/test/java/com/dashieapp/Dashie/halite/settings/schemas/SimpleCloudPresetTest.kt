package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.preferences.SimpleCloudPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Simple Cloud" as a Voice & AI Setup preset (John 2026-11-16: "alongside hybrid, cloud, local and HA Voice Assist …
 * the top option above cloud"). Two properties matter: it heads the list only where offered, and a pick of it never
 * touches the HOUSEHOLD preset (voice.pipelinePreset is an account key) or re-seeds the household's stored choices.
 */
class SimpleCloudPresetTest {

    private fun values(offered: Boolean, ha: Boolean = true) =
        VoiceAiOptions.presetOptions(cloudAvailable = true, haEnabled = ha, offersMeteredCloud = true,
            hasAccount = true, simpleCloudOffered = offered).map { it.value }

    @Test fun `offered - Simple Cloud is the TOP option, above Cloud`() {
        assertEquals(listOf("simple_cloud", "cloud", "hybrid", "local", "ha_assist"), values(offered = true))
    }

    // John 11-16, verbatim: "Let's change "simple cloud" description to be: "Google Gemini with web search & pictures""
    @Test fun `the Simple Cloud row reads exactly as John worded it`() {
        val row = VoiceAiOptions.presetOptions(cloudAvailable = true, haEnabled = true, offersMeteredCloud = true,
            hasAccount = true, simpleCloudOffered = true).first()
        assertEquals("Simple Cloud", row.label)
        assertEquals("Google Gemini with web search & pictures", row.sublabel)
    }

    @Test fun `CONTROL - not offered, the list is unchanged`() {
        assertEquals(listOf("cloud", "hybrid", "local", "ha_assist"), values(offered = false))
    }

    @Test fun `the HA Voice header moves down one when Simple Cloud heads the list`() {
        assertEquals(4, VoiceAiOptions.presetSectionHeaders(haEnabled = true, simpleCloudOffered = true).last().second)
        assertEquals(3, VoiceAiOptions.presetSectionHeaders(haEnabled = true, simpleCloudOffered = false).last().second)
    }

    @Test fun `picking Simple Cloud sets only the per-tablet pref and seeds nothing`() {
        val p = SimpleCloudPreferences.decide("simple_cloud", wasSimple = false, storedPreset = "hybrid")
        assertTrue(p.simpleCloud)
        assertNull(p.writePreset)          // the household preset is NOT written
        assertFalse(p.seed)
    }

    @Test fun `leaving Simple Cloud for the preset the household had keeps its choices`() {
        val p = SimpleCloudPreferences.decide("hybrid", wasSimple = true, storedPreset = "hybrid")
        assertFalse(p.simpleCloud)
        assertNull(p.writePreset)
        assertFalse(p.seed)                // no re-seed: the custom Hybrid engines survive
    }

    @Test fun `CONTROL - leaving Simple Cloud for a DIFFERENT preset is an ordinary pick`() {
        val p = SimpleCloudPreferences.decide("cloud", wasSimple = true, storedPreset = "hybrid")
        assertFalse(p.simpleCloud)
        assertEquals("cloud", p.writePreset)
        assertTrue(p.seed)
    }

    @Test fun `CONTROL - an ordinary pick with Simple Cloud off is unchanged`() {
        val p = SimpleCloudPreferences.decide("hybrid", wasSimple = false, storedPreset = "hybrid")
        assertEquals("hybrid", p.writePreset)
        assertTrue(p.seed)
    }
}
