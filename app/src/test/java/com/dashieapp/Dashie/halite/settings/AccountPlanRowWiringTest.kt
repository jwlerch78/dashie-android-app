package com.dashieapp.Dashie.halite.settings

import android.app.Activity
import com.dashieapp.Dashie.controlcenter.SubscriptionStateProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences
import com.dashieapp.Dashie.halite.settings.schema.HaliteSettingsValueProvider
import com.dashieapp.Dashie.halite.settings.schema.wiring.ConnectionSettingsWiring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * **P0 WAS FIXED IN A FUNCTION THE ACCOUNT PAGE DOES NOT CALL.**
 *
 * ## What John saw, 2026-09-08
 *
 * Signed in as `charlielerch12@gmail.com` — `active` on staging with plan `DashieCoreAmazon_term`
 * — the Account page's **DASHIE PLAN → Plan** row read **"—"**. Not "None", which is what the
 * P0 test suite asserts against, and not "Dashie subscription", which is what P0 fixed it to.
 * A third string, from a fourth site nobody had looked at.
 *
 * ## Why every existing test passed
 *
 * `SubscriptionPlanDisplayTest` exercises `SubscriptionStateProvider.getPlanDisplay()` and is
 * green. But the Account row is an `Info` item with `valueKey = "subscription.planDisplay"`
 * (`AccountBillingSections.kt:141`), and that key was registered by
 * `ConnectionSettingsWiring.registerSubscriptionDisplayKeys` with **its own second copy** of the
 * plan→label map, ending `else -> "—"`. The provider was never consulted.
 *
 * 🔴 **`planDisplay()` had ZERO callers.** Declared in `SubscriptionState` (src/main), implemented
 * in both `EditionSeams` (dashie → the provider; chickadeeStub → ""), and invoked by nothing.
 * So P0 landed in dead code while the live copy sat one file away, free to disagree — and it did,
 * in the one direction that matters: an entitled customer reading a dash.
 *
 * This is standing rule 1 (the seam test: SHARE the first copy, never hand-mirror) and standing
 * rule 3 (done = observed on the target runtime) in one defect. The unit tests were correct, the
 * function was correct, and the screen was wrong.
 *
 * ## What this file guards that the P0 suite structurally cannot
 *
 * Every assertion here reads through **`HaliteSettingsValueProvider.getString(...)`** — the exact
 * call `SchemaSettingsFragment` makes when it renders the row (`:313`). A test that calls
 * `getPlanDisplay()` directly can never catch a wiring that does not call it; this one fails the
 * moment the two disagree, whichever of them is wrong.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountPlanRowWiringTest {

    private lateinit var activity: Activity
    private lateinit var subs: SubscriptionPreferences
    private lateinit var vp: HaliteSettingsValueProvider

    /** Amazon's own string, off the tablet. Matches neither SKU constant, by construction. */
    private val AMAZON_TERM_SKU = "DashieCoreAmazon_term"

    private fun planRow(): String? = vp.getString("subscription.planDisplay")

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        subs = SubscriptionPreferences(activity)
        vp = HaliteSettingsValueProvider(HalitePreferences(activity))
        ConnectionSettingsWiring.registerSubscriptionDisplayKeys(vp, activity)
    }

    // ── ① THE DEFECT, as rendered ───────────────────────────────────────────────────

    @Test fun `an entitled customer on an unrecognised plan never sees a dash`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE
        subs.subscriptionPlan = AMAZON_TERM_SKU

        assertNotEquals(
            "THE DEFECT John read on the tablet. The wiring's own `else -> \"—\"` overrules " +
                "subscription_status = active, so a paying customer's plan renders as nothing. " +
                "Same contradiction as 'Plan: None', different character — and invisible to the " +
                "P0 suite, which never reads through this key.",
            "—", planRow(),
        )
        assertEquals(
            "the rendered row must degrade to a truthful generic: detail lost, status intact",
            "Dashie subscription", planRow(),
        )
    }

    // ── ② THE STRUCTURAL GUARD — the row and the provider may never disagree ────────

    @Test fun `the rendered row is the provider's answer, not a second copy of it`() {
        val provider = SubscriptionStateProvider(activity)
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE

        for (plan in listOf(AMAZON_TERM_SKU, "dashie_monthly", "dashie_annual", "", "null")) {
            subs.subscriptionPlan = plan
            assertEquals(
                "the Account row and getPlanDisplay() disagreed for plan='$plan'. That is the " +
                    "hand-mirror re-forming: whichever is right, two copies WILL drift, and the " +
                    "screen is the one the customer reads.",
                provider.getPlanDisplay(), planRow(),
            )
        }
    }

    // ── ③ OVER-CORRECTION GUARD: absent really is None, through the row ─────────────

    @Test fun `a genuinely absent plan still renders None`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_HA_ONLY
        subs.subscriptionPlan = ""

        assertEquals(
            "'None' is CORRECT for someone with no plan and must survive. A blanket generic " +
                "would tell a non-customer they are paying — the same contradiction, inverted.",
            "None", planRow(),
        )
    }

    // ── ④ NO REGRESSION: the trial keeps its own words ──────────────────────────────

    @Test fun `a trialing account still reads Free Trial rather than None`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_TRIALING
        subs.subscriptionPlan = ""

        assertEquals(
            "'Free Trial' is what this row showed BEFORE the fix and it is better than 'None' " +
                "for someone mid-trial. Delegating to the provider must not quietly lose it — " +
                "that would be a regression smuggled in under a bug fix.",
            "Free Trial", planRow(),
        )
    }

    // ── ⑤ OVER-CORRECTION GUARD: the org.json literal "null" is not a plan ──────────

    @Test fun `the literal string null renders None, not a subscription`() {
        // PRECONDITION, pinned so this guard cannot pass for the wrong reason: importFromJson
        // reads through org.json's optString, which turns a JSON null into the LITERAL "null",
        // and buildCancelPatch sends subscription_plan: null on cancellation. So a CANCELLED
        // customer's device holds exactly this value. If that upstream bug is ever fixed, this
        // assertion should be re-pointed rather than deleted.
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_CANCELED
        subs.subscriptionPlan = "null"

        assertEquals(
            "telling someone who has just cancelled that they still have a subscription is the " +
                "mirror-image of the bug being fixed",
            "None", planRow(),
        )
    }
}
