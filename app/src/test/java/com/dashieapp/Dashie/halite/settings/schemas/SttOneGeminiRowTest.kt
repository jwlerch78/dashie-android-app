package com.dashieapp.Dashie.halite.settings.schemas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S2 (John D1: "voice input is one Gemini option for the engine and key first then credits"): with the alias and an
 * account, ONE "Gemini" row replaces "Cloud STT" + "Gemini (your key)". The row carries the value the device already
 * stores, so selecting it never rewrites the wire value an older APK reads.
 */
class SttOneGeminiRowTest {
    private fun rows(cloud: Boolean, ha: Boolean = true, stored: String = "", alias: Boolean = true) =
        VoiceAiOptions.sttOptions(hasAccount = cloud, cloudAvailable = cloud, haEnabled = ha, storedStt = stored, geminiAlias = alias)
            .filter { it.value == "dashie_cloud" || it.value == "gemini" }
            .map { it.value to it.label }

    @Test fun `signed in - one Gemini row, carrying dashie_cloud unless gemini is what is stored`() {
        assertEquals(listOf("dashie_cloud" to "Gemini"), rows(cloud = true, stored = "dashie_cloud"))
        assertEquals(listOf("dashie_cloud" to "Gemini"), rows(cloud = true, stored = "sherpa_moonshine_base"))
        assertEquals(listOf("gemini" to "Gemini"), rows(cloud = true, stored = "gemini"))
    }

    @Test fun `signed out with HA - the key-only row stays (D3)`() {
        assertEquals(listOf("dashie_cloud" to "Cloud STT", "gemini" to "Gemini (your key)"), rows(cloud = false))
    }

    @Test fun `CONTROL - alias off (prod) - the pre-S2 two rows, unchanged`() {
        assertEquals(listOf("dashie_cloud" to "Cloud STT", "gemini" to "Gemini (your key)"), rows(cloud = true, alias = false))
    }

    @Test fun `John's D6 copy, verbatim, on the one row`() {
        val row = VoiceAiOptions.sttOptions(true, true, haEnabled = true, geminiAlias = true).first { it.label == "Gemini" }
        assertEquals("Your key if you've added one, otherwise your Dashie credits. Audio goes to Google.", row.sublabel)
    }

    /** ⚠️ KNOWN CASE, pinned so it is visible rather than latent (O 2026-10-12): the row that carries `dashie_cloud`
     *  promises Google, but if its chain falls to GEMINI_VIA_HA and the add-on has an operator stt_url, the add-on
     *  serves the OPERATOR's box (sttRoute keeps that precedence for dashie_cloud; a stored `gemini` skips it). The
     *  label reads the stored value, not the served lane. General fix: B's S3. If this test is changed, that is the
     *  moment the case was fixed or re-ruled: say which. */
    @Test fun `KNOWN CASE - the dashie_cloud-carrying row says Google whatever the add-on's operator stt_url`() {
        val row = VoiceAiOptions.sttOptions(true, true, haEnabled = true, storedStt = "dashie_cloud", geminiAlias = true)
            .first { it.label == "Gemini" }
        assertEquals("dashie_cloud", row.value)
        assertTrue(row.sublabel!!.endsWith("Audio goes to Google."))
    }
}
