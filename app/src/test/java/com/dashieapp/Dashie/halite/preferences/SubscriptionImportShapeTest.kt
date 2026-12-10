package com.dashieapp.Dashie.halite.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Row 196 — `importFromJson` is the **one** writer of `dashie_subscription_prefs`, and row 196 is
 * about to give it a **second caller** (the native Amazon `Granted` path, handing over the server's
 * entitlement JSON). Before that lands, the writer has to be honest about the shape it receives.
 *
 * ## The latent defect, found while designing the second caller
 *
 * Today the only caller is JS, and it **converts** before handing over —
 * `subscription-sync.js:239`: `tier_expires_at: new Date(state.tier_expires_at).getTime()`. So the
 * writer has only ever seen **epoch millis**. But the SERVER
 * (`check-subscription/index.ts:257`) returns `tier_expires_at` as an **ISO timestamp string**, and
 * `importFromJson` reads it with `optLong("tier_expires_at", 0L)` — which on a string silently
 * yields **0**.
 *
 * ⚠️ **And 0 is not a neutral miss: it is a documented sentinel.** `tierExpiresAt`'s own KDoc says
 * *"0 = no expiry"*. So an expiring trial does not read as *expired* — it reads as **never
 * expires**, and `trialDaysRemaining` (`:96`) returns **-1 / unknown** for an account that has a
 * real deadline. Wrong in the direction that looks fine.
 *
 * That is why this leg exists **before** the tolerance and before the second caller: the moment
 * anything hands the writer the server's own shape, this is a live bug, and the transform that
 * currently protects us lives in a different language in a different repo.
 *
 * ## What is asserted
 *
 * That the **writer** is correct for both shapes it can be handed — not that its callers remember
 * to convert. Putting the tolerance in the single writer is the "eliminate" tier of the contracts
 * rule: no caller carries the transform, so there is no mirror to register and nothing to drift.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubscriptionImportShapeTest {

    private lateinit var subs: SubscriptionPreferences

    @Before fun setup() {
        subs = SubscriptionPreferences(RuntimeEnvironment.getApplication())
    }

    private fun importWith(expires: String) = subs.importFromJson(
        """{"subscription_status":"trialing","tier":"core","tier_expires_at":$expires,
            "trial_reason":"signup","subscription_plan":"DashieCoreAmazon_term",
            "stripe_customer_id":"","has_voice_license":false}"""
    )

    @Test fun `epoch millis still import unchanged — the JS caller must not regress`() {
        // The negative control, and it is load-bearing: the fix must not break the shape the only
        // existing caller has always sent. If this ever goes red the tolerance is over-reaching.
        importWith("1788722548026")

        assertEquals("millis must import as-is", 1788722548026L, subs.tierExpiresAt)
        assertEquals("trialing", subs.subscriptionStatus)
    }

    @Test fun `an ISO timestamp — the SERVER's own shape — must import as millis, not zero`() {
        // 🔴 THE DEFECT. This is exactly what check-subscription returns
        // (index.ts:257 `tier_expires_at: profile.tier_expires_at`), so it is what the native
        // second caller will hand over.
        importWith("\"2026-10-01T12:00:00.000Z\"")

        assertTrue(
            "THE DEFECT (row 196). The server's ISO string fell through optLong to 0 — and 0 is " +
                "the documented \"no expiry\" sentinel, so an expiring trial now reads as never " +
                "expiring and trialDaysRemaining returns -1 for an account with a real deadline. " +
                "got tierExpiresAt=${subs.tierExpiresAt}",
            subs.tierExpiresAt > 0L
        )
        assertEquals(
            "and it must be the RIGHT instant, not merely non-zero — 2026-10-01T12:00:00Z",
            1790856000000L, subs.tierExpiresAt
        )
    }

    @Test fun `a null or absent expiry stays 0 — no expiry, which is a real state`() {
        // The server sends null for accounts with no expiry (check-subscription:111). That must
        // remain 0, or the tolerance turns a legitimate "no expiry" into a parse failure.
        importWith("null")

        assertEquals("null expiry must stay 0 (= no expiry)", 0L, subs.tierExpiresAt)
    }
}
