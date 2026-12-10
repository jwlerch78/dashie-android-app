package com.dashieapp.Dashie.halite.preferences

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The access-level ladder that gates alpha-only native surfaces.
 *
 * These assertions exist because the OBVIOUS mechanism for John's "alpha gate the sports
 * functionality … so it only shows for my test accounts" is wrong in a way that only shows up
 * on a cold boot. [FeatureVisibilityPreferences.isHidden] FAILS OPEN by design — it hides a
 * feature only once JS has explicitly said to — so a card gated on `!isHidden("sports")` alone
 * is VISIBLE in every non-alpha household for the window between process start and the first
 * feature-access sync. The positive check pinned here closes that window, and the case that
 * matters most is [ALPHA_GATE_EMPTY]: the un-synced default must be false, not true.
 *
 * Pure by construction so this runs as a plain JVM test — no Robolectric, no Context, no
 * SharedPreferences. That is why the decision lives in the companion object and the instance
 * methods delegate to it.
 *
 * Shown RED before being trusted (2026-09-06, Thread I): with
 * [FeatureVisibilityPreferences.grantsAlphaAccess] mutated to the natural-looking
 * `accessLevel != ACCESS_LEVEL_STANDARD` — i.e. "anything but a standard user is alpha", which
 * reads as reasonable and is how a fail-open gate would be written — this class fails **3** of its
 * 9 cases: ALPHA_GATE_EMPTY, ALPHA_GATE_BETA and ALPHA_GATE_UNKNOWN. Those are exactly the three
 * inputs that must never be treated as alpha: the household whose sync has not landed, the default
 * beta cohort, and a value we do not recognise. The other 6 stay green, so the mutation is
 * discriminating rather than merely destructive. Restored from a file copy, not git (rule-9
 * addendum).
 *
 * ✏️ This paragraph originally said "fails 2 … ALPHA_GATE_EMPTY and ALPHA_GATE_BETA", written
 * before the injection was run. It is 3 — ALPHA_GATE_UNKNOWN fails too, because "superuser" is
 * also `!= "standard"`. Corrected in place rather than by quietly swapping in a mutation that
 * matches the sentence: a recorded injection is a measurement, and this one had been predicted.
 */
class FeatureVisibilityAlphaGateTest {

    // ── The alpha gate: only 'alpha' passes ─────────────────────────

    @Test
    fun `ALPHA_GATE_ALPHA - an admin-promoted alpha account passes`() {
        assertTrue(
            "special_access='alpha' is the cohort the gate exists to admit",
            FeatureVisibilityPreferences.grantsAlphaAccess(
                FeatureVisibilityPreferences.ACCESS_LEVEL_ALPHA
            )
        )
    }

    @Test
    fun `ALPHA_GATE_EMPTY - an unsynced cold boot does NOT pass`() {
        // The whole reason this gate is positive rather than !isHidden(). accessLevel is ""
        // from process start until JS calls syncFeatureVisibility(); if that window admits
        // anyone, the alpha feature flashes visible in every non-alpha household on every boot.
        assertFalse(
            "accessLevel is empty until JS syncs — the gate must be CLOSED in that window",
            FeatureVisibilityPreferences.grantsAlphaAccess("")
        )
    }

    @Test
    fun `ALPHA_GATE_BETA - the default beta cohort does NOT pass`() {
        // Every new signup defaults to beta. If beta passed, "only my test accounts" would mean
        // "every user", which is the opposite of what was asked for.
        assertFalse(
            "beta is the DEFAULT cohort — alpha must be strictly above it",
            FeatureVisibilityPreferences.grantsAlphaAccess(
                FeatureVisibilityPreferences.ACCESS_LEVEL_BETA
            )
        )
    }

    @Test
    fun `ALPHA_GATE_STANDARD - a standard account does NOT pass`() {
        assertFalse(
            "standard is the lowest rung",
            FeatureVisibilityPreferences.grantsAlphaAccess(
                FeatureVisibilityPreferences.ACCESS_LEVEL_STANDARD
            )
        )
    }

    @Test
    fun `ALPHA_GATE_UNKNOWN - an unrecognised value does NOT pass`() {
        // A value we do not recognise is not evidence of entitlement. Pins the gate against a
        // future rung being added to the JS side and silently reading as alpha here.
        assertFalse(
            "an unknown access level must not be treated as alpha",
            FeatureVisibilityPreferences.grantsAlphaAccess("superuser")
        )
    }

    // ── The beta gate is INCLUSIVE UPWARD, and stays that way ───────
    // Pinned here because the two gates sit next to each other and read almost identically;
    // the difference (beta admits alpha, alpha does not admit beta) is the whole ladder.

    @Test
    fun `BETA_GATE_ALPHA - beta surfaces admit an alpha account (ladder is inclusive upward)`() {
        assertTrue(
            "standard < beta < alpha — an alpha account sees everything beta sees",
            FeatureVisibilityPreferences.grantsBetaAccess(
                FeatureVisibilityPreferences.ACCESS_LEVEL_ALPHA
            )
        )
    }

    @Test
    fun `BETA_GATE_BETA - beta surfaces admit a beta account`() {
        assertTrue(
            FeatureVisibilityPreferences.grantsBetaAccess(
                FeatureVisibilityPreferences.ACCESS_LEVEL_BETA
            )
        )
    }

    @Test
    fun `BETA_GATE_EMPTY - an unsynced cold boot does NOT pass the beta gate either`() {
        assertFalse(
            "the same cold-boot window applies to the beta surfaces (Voice & AI)",
            FeatureVisibilityPreferences.grantsBetaAccess("")
        )
    }

    @Test
    fun `BETA_GATE_STANDARD - a standard account does NOT pass the beta gate`() {
        assertFalse(
            FeatureVisibilityPreferences.grantsBetaAccess(
                FeatureVisibilityPreferences.ACCESS_LEVEL_STANDARD
            )
        )
    }
}
