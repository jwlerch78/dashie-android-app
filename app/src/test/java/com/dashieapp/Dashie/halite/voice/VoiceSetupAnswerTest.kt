package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The `dashie_setup` answer — "what are you using for speech?" — composed from resolved runtime
 * state. These cover the composition; `IntentVectorsTest` covers the classification.
 *
 * 🔻 **Verification bound, stated rather than buried:** the interesting branches (a degraded
 * substitution, an unconfigured HA engine falling back, no working recogniser) are exactly the
 * ones a healthy bench device cannot produce on demand. This is structural + fault-injection
 * coverage; the device leg is one spoken phrase and belongs to T's round.
 *
 * ⚠️ Every assertion was fault-injected before being trusted. The injection is named on the test.
 *
 * Robolectric is required only because the unknown-id path calls `android.util.Log` to emit its
 * `DROP:` marker; the composition itself is pure. Same reason, same shape, as
 * [KotlinIntentPatternsTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceSetupAnswerTest {

    private fun report(
        lane: String = VoiceCapabilityReport.LANE_HA_ASSIST,
        running: String? = "sherpa_moonshine_base",
        tts: String? = "android_voice",
        stackUp: Boolean = true,
    ) = VoiceCapabilityReport.Report(
        lane = lane,
        sttRegistered = listOfNotNull(running),
        sttAvailable = listOfNotNull(running),
        sttPriority = listOfNotNull(running),
        sttRunning = running,
        ttsResolved = tts,
        ttsAvailable = listOfNotNull(tts),
        unmappedTypes = emptyList(),
        stackUp = stackUp,
    )

    // ── The ordinary answer ───────────────────────────────────────────────────

    /**
     * Fault-injected: dropping the lane clause, or naming the PRIORITY head instead of
     * `sttRunning`, fails this.
     */
    @Test
    fun `names the running engine, the lane and the voice`() {
        val a = VoiceSetupAnswer.compose(report(), "android_voice")
        assertTrue(a, a.contains("the on-device Moonshine model"))
        assertTrue(a, a.contains("Home Assistant's Assist pipeline"))
        assertTrue(a, a.contains("this device's built-in voice"))
        assertTrue("an honoured choice earns no excuse clause: $a", !a.contains("because"))
    }

    /**
     * 🔴 The property the whole feature rests on: **no raw provider id may ever be spoken.**
     * A user hearing "sherpa underscore moonshine underscore base" is the failure mode this
     * object exists to prevent, and it is the one a future provider id would reintroduce.
     *
     * Fault-injected: making the unknown-id path fall back to the id itself fails this.
     */
    @Test
    fun `never speaks a raw provider id`() {
        val known = VoiceSetupAnswer.compose(report(), "android_voice")
        val unknown = VoiceSetupAnswer.compose(report(running = "some_new_engine_2027"), "also_new")
        listOf(known, unknown).forEach {
            assertFalse("raw id leaked into speech: $it", it.contains("_"))
        }
        // …and the unknown case still answers something true rather than nothing.
        assertTrue(unknown, unknown.isNotBlank() && unknown.endsWith("."))
    }

    // ── The states a bench device cannot produce ──────────────────────────────

    /**
     * "Stack not up" is NOT "this device supports nothing" — the record draws that distinction
     * deliberately and the answer must not collapse it into a confident empty claim.
     *
     * Fault-injected: treating `stackUp = false` as an ordinary compose emits "I'm listening
     * with …" while nothing is registered, and fails this.
     */
    @Test
    fun `says it cannot answer yet when the stack is not up`() {
        val a = VoiceSetupAnswer.compose(report(stackUp = false), null)
        assertTrue(a, a.contains("isn't up yet"))
        assertFalse(a, a.contains("I'm listening with"))
    }

    /**
     * Stack up and nothing can transcribe is a real state (a Fire with no `RecognitionService`
     * and no sherpa model). The honest answer says so instead of silently omitting the clause.
     *
     * Fault-injected: skipping the null-STT branch produces an answer that opens with the lane
     * clause and never mentions the recogniser, which fails this.
     */
    @Test
    fun `says so when nothing can transcribe`() {
        val a = VoiceSetupAnswer.compose(report(running = null), "android_voice")
        assertTrue(a, a.contains("don't have a working speech recognizer"))
    }

    // ── 🔴 The contract with TtsRoutePlan, driven through the REAL producer ────

    /**
     * The parse of `describeResolvedEngine()` is a contract with another object, so it is pinned
     * by driving **`TtsRoutePlan` itself** rather than a string this test invented. If
     * `describe()`'s format moves, this fails — which is the whole point: the alternative is an
     * answer that quietly loses its reason clause and still sounds confident.
     *
     * Fault-injected: splitting on ":" before " —" (the obvious ordering) mis-parses the
     * HA-engine detail form and fails the first assertion.
     */
    @Test
    fun `engine id survives the real describe() output`() {
        val haEngine = TtsRoutePlan.describe(
            route = TtsRoutePlan.resolve(
                configuredProvider = "ha_engine", degradedOverride = null,
                haEngineConfigured = true, localTtsUrlConfigured = false,
                haPipelineAvailable = false,
            ),
            haEngineId = "tts.piper", haVoiceId = "en_US-lessac-medium",
            localTtsUrl = null, deviceEngineId = null,
        )
        assertEquals("ha_engine", VoiceSetupAnswer.engineIdOf(haEngine))

        val device = TtsRoutePlan.describe(
            route = TtsRoutePlan.resolve(
                configuredProvider = "android_voice", degradedOverride = null,
                haEngineConfigured = false, localTtsUrlConfigured = false,
                haPipelineAvailable = false,
            ),
            haEngineId = null, haVoiceId = null,
            localTtsUrl = null, deviceEngineId = "com.google.android.tts",
        )
        assertEquals("android_voice", VoiceSetupAnswer.engineIdOf(device))
    }

    /**
     * 🔴 The clause that makes the feature truthful rather than a confident half-truth: when the
     * picked engine is unconfigured the device is speaking with its built-in voice RIGHT NOW,
     * and a config-derived answer would have said "Piper". Driven through the real producer for
     * the same reason as above.
     *
     * Fault-injected: dropping `reasonClause` leaves an answer that names the built-in voice and
     * never says why — it passes every other test here, which is exactly why this one exists.
     */
    @Test
    fun `explains a fallback instead of just naming the substitute`() {
        val fellBack = TtsRoutePlan.describe(
            route = TtsRoutePlan.resolve(
                configuredProvider = "ha_engine", degradedOverride = null,
                haEngineConfigured = false,   // picked Piper, never configured it
                localTtsUrlConfigured = false, haPipelineAvailable = false,
            ),
            haEngineId = null, haVoiceId = null, localTtsUrl = null, deviceEngineId = null,
        )
        val a = VoiceSetupAnswer.compose(report(tts = fellBack), fellBack)
        assertTrue("should speak with the device voice: $a", a.contains("built-in voice"))
        assertTrue("and should say why: $a", a.contains("Piper on Home Assistant isn't set up"))
    }

    /**
     * A degraded substitution is the money reason and outranks the fallback wording.
     *
     * Fault-injected: checking "falling back" before "SUBSTITUTED" reports a configuration
     * problem for what is actually an empty balance, and fails this.
     */
    @Test
    fun `names the credit reason for a degraded substitution`() {
        val degraded = TtsRoutePlan.describe(
            route = TtsRoutePlan.resolve(
                configuredProvider = "dashie_cloud", degradedOverride = "android_voice",
                haEngineConfigured = false, localTtsUrlConfigured = false,
                haPipelineAvailable = false,
            ),
            haEngineId = null, haVoiceId = null, localTtsUrl = null, deviceEngineId = null,
        )
        val a = VoiceSetupAnswer.compose(report(tts = degraded), degraded)
        assertTrue(a, a.contains("out of credits"))
        assertFalse("a paid-out account is not a configuration problem: $a",
            a.contains("isn't set up"))
    }
}
