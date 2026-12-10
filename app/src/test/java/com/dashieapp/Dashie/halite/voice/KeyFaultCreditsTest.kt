package com.dashieapp.Dashie.halite.voice

import com.dashieapp.Dashie.halite.voice.tts.HaGeminiTtsClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * John 2026-10-12, "Yes - A": a household-key failure falls back to Dashie credits ONLY for a real key fault. An
 * outage, a timeout or an unparsed answer must not spend credits. Tablet side; this file is TTS (the STT half: KeyFaultSttTest). Every leg below has a
 * paying control beside the non-paying subject, so "never pays" cannot pass by never paying for anything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyFaultCreditsTest {

    // ── the policy (mirror of PILL_STATUSES, gated by lint:voice-options) ──

    @Test fun `only the key's own faults pay - an outage, a timeout, our bug, or no status never do`() {
        listOf("invalid_key", "forbidden", "rate_limited").forEach {
            assertTrue("$it is the key's fault", KeyFaultPolicy.paysWithCredits(it))
        }
        listOf("upstream_error", "timeout", "other", "mint_failed", "", null, "made_up").forEach {
            assertFalse("$it must not spend credits", KeyFaultPolicy.paysWithCredits(it))
        }
    }

    // ── TTS: the add-on's decline → pays or not ──

    @Test fun `TTS decline - provider_failed and an outage labelled key_failed are not the key's fault`() {
        fun d(code: Int, body: String) = HaGeminiTtsClient.parseDecline(code, body)
        assertTrue("new add-on (HV 8f151ac)", d(502, """{"reason":"provider_failed","provider":"gemini","status":"upstream_error"}""").notTheKeysFault)
        assertTrue("older add-on: 409 for every failure, status decides", d(409, """{"reason":"key_failed","provider":"gemini","status":"timeout"}""").notTheKeysFault)
        assertTrue("older still: no status at all", d(409, """{"reason":"key_failed","provider":"gemini"}""").notTheKeysFault)
        assertFalse("CONTROL: a real key fault still pays", d(409, """{"reason":"key_failed","provider":"gemini","status":"invalid_key"}""").notTheKeysFault)
        assertFalse("no key is the ordinary route, not a fault", d(409, """{"reason":"no_key"}""").notTheKeysFault)
        assertFalse("unreachable keeps today's behaviour", HaGeminiTtsClient.parseDecline(-1, null).notTheKeysFault)
    }

    // The router legs (an outage never reaches credits; a key fault does) moved to tts/CloudTtsLadderWalkTest
    // when the default voice became a ladder (John 2026-10-15): the same two rules, driven down every rung.

}
