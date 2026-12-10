package com.dashieapp.Dashie.halite.voice

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "Voice key error" pill (John 2026-10-12). The list comes from get_credit_balance.key_health
 * (HV's signal); the dismissal is per (provider, episode_started_at), the auto-refill pill's shape.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyHealthTest {
    @Before fun setUp() = CreditStateHolder.reset()
    @After fun tearDown() = CreditStateHolder.reset()

    private fun row(provider: String, status: String, ep: String, state: String = "failing") =
        JSONObject().put("provider", provider).put("state", state).put("last_status", status).put("episode_started_at", ep)

    @Test fun `parse keeps failing rows and drops malformed ones, never throws`() {
        val arr = JSONArray()
            .put(row("gemini", "invalid_key", "2026-10-12T01:00:00Z"))
            .put(row("elevenlabs", "invalid_key", "x", state = "ok"))       // not failing
            .put(JSONObject().put("state", "failing").put("episode_started_at", "y"))  // no provider
            .put(row("inworld", "forbidden", ""))                            // no episode
            .put("garbage")
        assertEquals(listOf(KeyFailure("gemini", "invalid_key", "2026-10-12T01:00:00Z")), KeyHealth.parse(arr))
        assertEquals(emptyList<KeyFailure>(), KeyHealth.parse(null))   // an older server sends no field
    }

    @Test fun `detail names the provider and tells the truth about the fallback`() {
        val f = KeyFailure("gemini", "invalid_key", "e1")
        assertEquals("Your Gemini key isn't working. Using your Dashie credits for now. Check the key in Dashie → API Keys.",
            KeyHealth.detail(f, creditsSpendable = true))
        assertEquals("Your Gemini key isn't working. Check the key in Dashie → API Keys.",
            KeyHealth.detail(f, creditsSpendable = false))
        assertEquals("Your Gemini key has hit its usage limit. Check the key in Dashie → API Keys.",
            KeyHealth.detail(f.copy(status = "rate_limited"), creditsSpendable = false))
        assertTrue(KeyHealth.detail(f.copy(status = "rate_limited"), true).startsWith("Your Gemini key has hit its usage limit."))
    }

    @Test fun `dismissal holds for the episode, a NEW episode re-shows`() {
        val e1 = KeyFailure("gemini", "invalid_key", "e1")
        CreditStateHolder.updateKeyHealth(listOf(e1))
        assertEquals(e1, CreditStateHolder.keyErrorToShow)
        CreditStateHolder.dismissKeyErrorPill()
        assertNull("dismissed for this episode", CreditStateHolder.keyErrorToShow)
        CreditStateHolder.updateKeyHealth(listOf(e1))            // the same episode re-read
        assertNull(CreditStateHolder.keyErrorToShow)
        val e2 = e1.copy(episodeStartedAt = "e2")
        CreditStateHolder.updateKeyHealth(listOf(e2))            // the key broke AGAIN
        assertEquals(e2, CreditStateHolder.keyErrorToShow)
    }

    @Test fun `a fixed key clears the pill and forgets the dismissal`() {
        val e1 = KeyFailure("gemini", "invalid_key", "e1")
        CreditStateHolder.updateKeyHealth(listOf(e1))
        CreditStateHolder.dismissKeyErrorPill()
        CreditStateHolder.updateKeyHealth(emptyList())           // fixed: no failing row
        assertNull(CreditStateHolder.keyErrorToShow)
        CreditStateHolder.updateKeyHealth(listOf(e1))            // same timestamp seen again after a fix
        assertEquals("a fixed-then-broken key shows again", e1, CreditStateHolder.keyErrorToShow)
    }

    @Test fun `dismissing one provider leaves another provider's failure showing`() {
        val g = KeyFailure("gemini", "invalid_key", "e1")
        val el = KeyFailure("elevenlabs", "forbidden", "e9")
        CreditStateHolder.updateKeyHealth(listOf(g, el))
        CreditStateHolder.dismissKeyErrorPill()
        assertEquals(el, CreditStateHolder.keyErrorToShow)
    }
}
