package com.dashieapp.Dashie.halite.voice

import com.dashieapp.Dashie.halite.preferences.VoicePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `tts.available` — which TTS engines a DEVICE could actually speak with.
 *
 * ## What these legs are guarding (O's ruling, 2026-09-20)
 *
 * The console draws a per-device voice picker from this list, so the failure that matters is a
 * list that is **too long**: an engine offered on a device that cannot run it is a setting the
 * user picks and never hears. The discriminator is NOT any single count — it is that the list
 * shrinks when the device's configuration shrinks. A build that reported all five engines on
 * every device would pass a "non-empty" check and fail every leg here.
 *
 * ⚠️ **The counts are PER LANE, and this is the correction that mattered.** `haPipelineAvailable`
 * is true only where an `HaTtsSynthesizer` exists — the cascade lane, built by
 * `initializeVoicePipeline` — and false on HA-Assist ([TtsRoutePlan] `:49-51`). So a bare device
 * reports **two** ids on HA-Assist and **three** on cascade. The first draft of the acceptance
 * control said "two" universally; a leg written to it would have gone red on a healthy cascade
 * box and sent someone hunting a defect that does not exist.
 *
 * Pure JVM: [TtsRoutePlan] takes its facts as arguments, so none of this needs a device or
 * Robolectric. `NativeResponseTts.availableEngines()` supplies those facts and adds no policy.
 */
class TtsAvailableEnginesTest {

    private fun available(
        haEngine: Boolean = false,
        localUrl: Boolean = false,
        haPipeline: Boolean = false,
    ): List<String> = TtsRoutePlan.availableIds(
        haEngineConfigured = haEngine,
        localTtsUrlConfigured = localUrl,
        haPipelineAvailable = haPipeline,
    )

    // ── The two engines that need no configuration ────────────────────────────

    /**
     * 📌 CLOUD and DEVICE pass unconditionally BY DESIGN — neither needs per-device config, and
     * account affordability is deliberately the console's to intersect. If this leg ever looks
     * wrong, read the comment on [TtsRoutePlan.availableIds] before "fixing" the filter.
     */
    @Test
    fun `a bare HA-Assist device reports exactly cloud, gemini and device`() {
        // GEMINI needs no per-device config either: credits (gemini-tts) is always a source. The console
        // offers it only once ITS TTS list has a `gemini` row (offered ∩ available, devices-detail-modals.js).
        assertEquals(
            listOf(VoicePreferences.TTS_DASHIE_CLOUD, VoicePreferences.TTS_GEMINI, VoicePreferences.TTS_ANDROID_VOICE),
            available(),
        )
    }

    @Test
    fun `a bare cascade device adds the HA pipeline voice and nothing else`() {
        assertEquals(
            listOf(
                VoicePreferences.TTS_DASHIE_CLOUD,
                VoicePreferences.TTS_GEMINI,
                VoicePreferences.TTS_VA_DEFAULT,
                VoicePreferences.TTS_ANDROID_VOICE,
            ),
            available(haPipeline = true),
        )
    }

    // ── The list tracks configuration — the property the console depends on ───

    @Test
    fun `a local TTS url appears only once it is configured`() {
        assertTrue(VoicePreferences.TTS_LOCAL_URL !in available())
        assertTrue(VoicePreferences.TTS_LOCAL_URL in available(localUrl = true))
    }

    @Test
    fun `an HA engine appears only once it is configured`() {
        assertTrue(VoicePreferences.TTS_HA_ENGINE !in available())
        assertTrue(VoicePreferences.TTS_HA_ENGINE in available(haEngine = true))
    }

    @Test
    fun `a fully configured cascade device reports all six`() {
        assertEquals(
            listOf(
                VoicePreferences.TTS_DASHIE_CLOUD,
                VoicePreferences.TTS_GEMINI,
                VoicePreferences.TTS_LOCAL_URL,
                VoicePreferences.TTS_HA_ENGINE,
                VoicePreferences.TTS_VA_DEFAULT,
                VoicePreferences.TTS_ANDROID_VOICE,
            ),
            available(haEngine = true, localUrl = true, haPipeline = true),
        )
    }

    /**
     * The same device on the OTHER lane. Four, not five — the one absence is the whole point of
     * reporting per lane rather than per account.
     */
    @Test
    fun `a fully configured HA-Assist device reports five, without the pipeline voice`() {
        val ids = available(haEngine = true, localUrl = true, haPipeline = false)
        assertEquals(5, ids.size)
        assertTrue("va_default needs a synthesizer this lane does not build",
            VoicePreferences.TTS_VA_DEFAULT !in ids)
    }

    // ── The vocabulary and the candidate set ──────────────────────────────────

    /**
     * Ids must be the frozen `VoicePreferences.TTS_*` values the console speaks, never a Kotlin
     * enum name. A raw `Engine.name` would read as `HA_ENGINE` and match nothing console-side.
     */
    @Test
    fun `every id is a frozen setting value`() {
        val frozen = setOf(
            VoicePreferences.TTS_DASHIE_CLOUD, VoicePreferences.TTS_LOCAL_URL,
            VoicePreferences.TTS_HA_ENGINE, VoicePreferences.TTS_VA_DEFAULT,
            VoicePreferences.TTS_ANDROID_VOICE, VoicePreferences.TTS_GEMINI,
        )
        val all = available(haEngine = true, localUrl = true, haPipeline = true)
        assertTrue("unexpected ids: ${all - frozen}", frozen.containsAll(all))
    }

    /**
     * [TtsRoutePlan.TTS_CANDIDATES] is a hand-written constant rather than `Engine.values()`, so
     * that dropping an engine stays a one-line edit if the console turns out not to hold the
     * account's spend state. This leg buys back what `values()` would have given for free: a
     * sixth engine added to the enum cannot be silently left out of the enumeration.
     */
    @Test
    fun `the candidate set covers every engine`() {
        assertEquals(
            TtsRoutePlan.Engine.values().toSet(),
            TtsRoutePlan.TTS_CANDIDATES.toSet(),
        )
    }
}
