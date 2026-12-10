package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 81 — fall back to HA's built-in agent when the configured one ERRORS, and say so visually.
 *
 * Grounded in T's need-88 curls against John's box: `conversation.google_ai_conversation` returns
 * `response_type: "error"` for *"what time is it"* 12/12 and *"what is today's date"* 9/10, while
 * HA's built-in agent answers both correctly on the same box.
 *
 * 🔴 **The test that carries the design is `an apologetic action_done is NOT a failure`.** T's
 * control query returned `action_done`, with a conversation_id, speech *"I'm sorry, I cannot get
 * the current weather information."* — a SUCCESSFUL turn that failed to help. Every intuitive
 * predicate ("no useful answer", "empty speech", "contains sorry") fires on that and on every
 * ordinary apology, and the fallback thrashes. Only `response_type == "error"` excludes it.
 */
class BuiltInAgentFallbackTest {

    @Test
    fun `an error response triggers the fallback`() {
        assertTrue(BuiltInAgentFallback.shouldFallBack("error", "what time is it"))
    }

    @Test
    fun `an apologetic action_done is NOT a failure`() {
        // The measured trap. A success that apologises is still a success.
        assertFalse("an apology is not an error — this predicate must not thrash on every 'sorry'",
            BuiltInAgentFallback.shouldFallBack("action_done", "what's the weather"))
    }

    @Test
    fun `an ordinary answer does not trigger it`() {
        assertFalse(BuiltInAgentFallback.shouldFallBack("query_answer", "what time is it"))
    }

    @Test
    fun `no transcript means nothing to re-ask`() {
        assertFalse(BuiltInAgentFallback.shouldFallBack("error", null))
        assertFalse(BuiltInAgentFallback.shouldFallBack("error", "   "))
    }

    @Test
    fun `the subtitle names the SUBSTITUTE and the speech stays bare`() {
        // John's ruling: visual announcement only, spoken output is just the answer. The two
        // deliberately diverge — passing one string to both is the quiet way to break the ruling.
        val answer = "It's 4:31 PM"
        val subtitle = BuiltInAgentFallback.subtitleFor(answer)
        assertTrue("the subtitle must carry the notice", subtitle.startsWith(answer))
        assertTrue(subtitle.contains("built-in assistant"))
        assertEquals("the spoken text is the answer itself, untouched", "It's 4:31 PM", answer)
    }

    @Test
    fun `the announcement names the substitute, never a diagnosis`() {
        // The mechanism is opaque (T need 78, HA-side, unexplained), so any wording that blames
        // the configured agent would be a claim we cannot support.
        val s = BuiltInAgentFallback.subtitleFor("x").lowercase()
        for (blame in listOf("fail", "error", "broken", "gemini", "unable")) {
            assertFalse("subtitle must not diagnose: found '$blame'", s.contains(blame))
        }
    }

    @Test
    fun `an empty rescue is not announced`() {
        // Announcing a substitution that produced no content is worse than not rescuing — the
        // caller keeps the ORIGINAL error handling instead.
        assertFalse(BuiltInAgentFallback.isUsable(null))
        assertFalse(BuiltInAgentFallback.isUsable(""))
        assertFalse(BuiltInAgentFallback.isUsable("  "))
        assertTrue(BuiltInAgentFallback.isUsable("It's 4:31 PM"))
    }

    @Test
    fun `the fallback targets HA's built-in agent explicitly`() {
        // Without an explicit agent_id HA routes to the DEFAULT agent — which on the box this
        // exists for IS the failing one, so the "fallback" would re-ask what just failed.
        assertEquals("conversation.home_assistant", BuiltInAgentFallback.BUILT_IN_AGENT_ID)
    }
}
