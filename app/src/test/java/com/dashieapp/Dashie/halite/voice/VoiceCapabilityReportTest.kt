package com.dashieapp.Dashie.halite.voice

import com.dashieapp.Dashie.halite.voice.stt.SttProviderManager.ProviderType
import com.dashieapp.Dashie.halite.voice.stt.SttProviderManager.Capability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The per-device VOICE CAPABILITY record published for Thread B's console device card.
 *
 * 🔴 **The defect this type exists to prevent is S's row 54: a capability record validated
 * against the PICKER's vocabulary instead of the RUNNING stack.** `resolvePriority` will name a
 * provider that was never registered on this hardware, so a record built from it reads as
 * "android_voice available" on a Fire HD that has no `RecognitionService` and "sherpa available"
 * on a 32-bit box that ships no `.so`. Those are the exact devices a per-device override exists
 * for, so the record would be wrong precisely where it is load-bearing.
 *
 * The tests below pin the three properties that keep it honest: registered ≠ available,
 * an unnameable type is REPORTED rather than dropped, and "no stack up" is a distinct answer
 * from "supports nothing".
 */
class VoiceCapabilityReportTest {

    /** The real translator is `SttProviderFactory.settingValueOf` (derived from the resolver's own
     *  table, CONTRACT #16). Stubbed here so the test pins the REPORT's behaviour, not the table's. */
    private val ids: (ProviderType) -> String? = { t ->
        when (t) {
            ProviderType.SHERPA_MOONSHINE_BASE -> "sherpa_moonshine_base"
            ProviderType.SHERPA_MOONSHINE_TINY -> "sherpa_moonshine_tiny"
            ProviderType.ANDROID_NATIVE -> "android_voice"
            ProviderType.HA_ASSIST -> "va_default"
            ProviderType.HA_ENGINE -> "ha_engine"
            ProviderType.DEEPGRAM -> "dashie_cloud"
            ProviderType.LOCAL_WHISPER -> "local_stt_url"
            ProviderType.GEMINI_VIA_HA -> "gemini"
            ProviderType.GEMINI_CLOUD -> "dashie_cloud"
            ProviderType.GEMINI_STREAM -> "dashie_cloud"
            ProviderType.GEMINI_BYOK_STREAM -> "gemini"
        }
    }

    @Test
    fun `registered and available are reported separately`() {
        // The Fire HD case: sherpa registered and usable, the Android recognizer registered by the
        // factory but not actually available (no RecognitionService). Collapsing these two lists
        // into one is the row-54 defect.
        val report = VoiceCapabilityReport.build(
            lane = VoiceCapabilityReport.LANE_HA_ASSIST,
            capability = Capability(
                registered = listOf(ProviderType.SHERPA_MOONSHINE_BASE, ProviderType.ANDROID_NATIVE),
                available = listOf(ProviderType.SHERPA_MOONSHINE_BASE),
                priority = listOf(ProviderType.SHERPA_MOONSHINE_BASE, ProviderType.ANDROID_NATIVE),
                running = ProviderType.SHERPA_MOONSHINE_BASE,
            ),
            idOf = ids, ttsResolved = "ha_engine: tts.piper",
        )
        assertEquals(listOf("sherpa_moonshine_base", "android_voice"), report.sttRegistered)
        assertEquals("the gap between these two lists IS the finding", listOf("sherpa_moonshine_base"), report.sttAvailable)
        assertEquals("sherpa_moonshine_base", report.sttRunning)
        assertTrue(report.stackUp)
    }

    @Test
    fun `the running engine may be an id the console no longer OFFERS`() {
        // sherpa_moonshine_tiny is retired and deliberately absent from STT_PROVIDER_IDS (the
        // OFFERED rows), but a device with tiny installed and base not still RUNS it via the
        // retirement bridge. A publisher of what-ran that could not say so would report the
        // running engine as unknown on exactly the devices the bridge protects.
        val report = VoiceCapabilityReport.build(
            lane = VoiceCapabilityReport.LANE_HA_ASSIST,
            capability = Capability(
                registered = listOf(ProviderType.SHERPA_MOONSHINE_TINY),
                available = listOf(ProviderType.SHERPA_MOONSHINE_TINY),
                priority = listOf(ProviderType.SHERPA_MOONSHINE_TINY),
                running = ProviderType.SHERPA_MOONSHINE_TINY,
            ),
            idOf = ids, ttsResolved = null,
        )
        assertEquals("runs and is-offered are different questions", "sherpa_moonshine_tiny", report.sttRunning)
        assertTrue(report.unmappedTypes.isEmpty())
    }

    @Test
    fun `a type with no frozen id is reported, never silently dropped`() {
        // Standing rule 2. A shorter list reads as "this device has fewer engines" — a wrong
        // answer rather than a missing one, and invisible to whoever reads the record.
        val report = VoiceCapabilityReport.build(
            lane = VoiceCapabilityReport.LANE_CASCADE,
            capability = Capability(
                registered = listOf(ProviderType.SHERPA_MOONSHINE_BASE, ProviderType.HA_ENGINE),
                available = listOf(ProviderType.HA_ENGINE),
                priority = listOf(ProviderType.HA_ENGINE),
                running = ProviderType.HA_ENGINE,
            ),
            idOf = { t -> if (t == ProviderType.SHERPA_MOONSHINE_BASE) null else ids(t) },
            ttsResolved = null,
        )
        assertEquals(listOf("ha_engine"), report.sttRegistered)
        assertEquals(listOf("SHERPA_MOONSHINE_BASE"), report.unmappedTypes)
    }

    @Test
    fun `no stack up is a DIFFERENT answer from supports nothing`() {
        val report = VoiceCapabilityReport.build(
            lane = VoiceCapabilityReport.LANE_NONE, capability = null, idOf = ids, ttsResolved = null,
        )
        assertFalse("a consumer must not cache this as a capability record", report.stackUp)
        assertTrue(report.sttRegistered.isEmpty())
        assertNull(report.sttRunning)
    }

    @Test
    fun `the lane is carried, because the two lanes have DIFFERENT managers`() {
        // VoicePipelineCoordinator and HaLocalSttStage each own an SttProviderManager. A report
        // that did not name which one it read would be ambiguous exactly where it matters — and
        // reading only the cascade's (sttManagerForBench) reports empty for the whole shipped
        // fleet, which is HA-Assist-locked.
        val cap = Capability(listOf(ProviderType.HA_ASSIST), listOf(ProviderType.HA_ASSIST),
            listOf(ProviderType.HA_ASSIST), ProviderType.HA_ASSIST)
        assertEquals(VoiceCapabilityReport.LANE_HA_ASSIST,
            VoiceCapabilityReport.build(VoiceCapabilityReport.LANE_HA_ASSIST, cap, ids, null).lane)
        assertEquals(VoiceCapabilityReport.LANE_CASCADE,
            VoiceCapabilityReport.build(VoiceCapabilityReport.LANE_CASCADE, cap, ids, null).lane)
    }

    @Test
    fun `the resolved TTS engine rides along`() {
        // Sourced from the row-73 router (TtsRoutePlan), not re-derived — re-deriving the TTS
        // decision in a second place is what defect 63 was.
        val report = VoiceCapabilityReport.build(
            VoiceCapabilityReport.LANE_HA_ASSIST, null, ids, "ha_engine: tts.piper/en_US-danny-low")
        assertEquals("ha_engine: tts.piper/en_US-danny-low", report.ttsResolved)
    }
}
