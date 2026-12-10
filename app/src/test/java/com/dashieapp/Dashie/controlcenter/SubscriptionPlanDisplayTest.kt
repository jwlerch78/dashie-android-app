package com.dashieapp.Dashie.controlcenter

import android.app.Activity
import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.halite.billing.SubscriptionPlanPrices
import com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * **"Plan: None" — a paying Amazon customer's Account page tells them they have no plan.**
 *
 * ## What John saw
 *
 * Minutes after the 13:05 purchase walk passed on every machine-checkable observable — the log
 * chain, the device prefs (`ha_only → active`), the server row (`active`/`amazon`), the paywall
 * gone — he opened the Account page himself and read **DASHIE PLAN: None** on an account that had
 * just been charged. Every gate was green and the one surface a customer opens to answer *"what am
 * I paying for?"* said they were not paying.
 *
 * ## The rule this file enforces
 *
 * > **A plan label may lose DETAIL; it must never CONTRADICT the status.**
 *
 * `subscription_status` is the authority on *whether* the customer is paying. The plan label is
 * detail about *what*. `else -> "None"` inverts that: it lets a display fallback overrule the
 * authoritative field, and it does so **silently** — a paying customer and a non-customer render
 * **identically**, which is why a passing purchase walk could not see it.
 *
 * This is not a new policy. `database-operations/handlers/credits.ts:708` already falls back to a
 * truthful generic (`'Subscription'`). Three sites did not follow an existing convention.
 *
 * ## Why the plan id is not ours to enumerate
 *
 * On the Amazon line the stored plan is the **RVS `termSku`** — Amazon's string, returned by their
 * Receipt Verification Service (`amazon-iap-verify/index.ts:118` → `buildActivatePatch`), not one
 * of our SKU constants. Observed: `DashieCoreAmazon_term`, which matches **neither**
 * `SKU_MONTHLY` nor `SKU_ANNUAL`. It therefore cannot be enumerated from our own source, and a
 * client-side map can never be complete by construction. That is what makes the FALLBACK — not the
 * key list — the thing worth testing.
 *
 * ## The two over-correction guards, which are the point of the file
 *
 * A naive fix (`else -> "Dashie subscription"`) introduces the **mirror-image bug**, and one of
 * them is live today: `importFromJson` uses `org.json`'s `optString`, which turns a JSON `null`
 * into the **literal string `"null"`** (open board item: the same defect writes `"null"` into
 * `stripe_customer_id`/`trial_reason`). `buildCancelPatch` sets `subscription_plan: null` on
 * cancellation — so a **cancelled** customer's device holds `plan == "null"`, which is neither
 * blank nor a known key. Told to treat every unrecognised id as a subscription, we would tell
 * someone who has cancelled that they still have one. Cases ③ and ⑤ exist to keep the fix from
 * trading one contradiction for another.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubscriptionPlanDisplayTest {

    private lateinit var activity: Activity
    private lateinit var subs: SubscriptionPreferences
    private lateinit var provider: SubscriptionStateProvider

    /** The plan id N read off the tablet after the 13:05 purchase. Amazon's string, not ours. */
    private val AMAZON_TERM_SKU = "DashieCoreAmazon_term"

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        subs = SubscriptionPreferences(activity)
        provider = SubscriptionStateProvider(activity)
    }

    // ── ① THE DEFECT ────────────────────────────────────────────────────────────────

    @Test fun `a paying customer on an unrecognised plan is never told they have none`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE
        subs.subscriptionPlan = AMAZON_TERM_SKU

        assertNotEquals(
            "THE DEFECT. getPlanDisplay()'s `else -> \"None\"` overrules subscription_status " +
                "= active, so a customer who has just been charged reads 'Plan: None' — " +
                "rendering IDENTICALLY to someone who never subscribed.",
            "None", provider.getPlanDisplay(),
        )
        assertEquals(
            "an unknown plan id must degrade to a truthful generic: detail lost, status intact",
            "Dashie subscription", provider.getPlanDisplay(),
        )
    }

    // ── ② The known keys must not regress ───────────────────────────────────────────

    @Test fun `the two Stripe plans keep their exact labels`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE

        subs.subscriptionPlan = "dashie_monthly"
        assertEquals("Dashie Monthly", provider.getPlanDisplay())

        subs.subscriptionPlan = "dashie_annual"
        assertEquals("Dashie Annual", provider.getPlanDisplay())
    }

    // ── ③ OVER-CORRECTION GUARD: absent really is None ──────────────────────────────

    @Test fun `a genuinely absent plan still reads None`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_HA_ONLY
        subs.subscriptionPlan = ""

        assertEquals(
            "'None' is CORRECT here and must survive the fix. A blanket 'Dashie subscription' " +
                "would tell a non-customer they are paying — the same contradiction, inverted.",
            "None", provider.getPlanDisplay(),
        )
    }

    // ── ④ getStatusDisplay must not INVENT a price ──────────────────────────────────

    @Test fun `an unknown plan yields Active with no price, never a guessed one`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE
        subs.subscriptionPlan = AMAZON_TERM_SKU

        assertEquals(
            "'Active' alone LOSES DETAIL but does not contradict, so it is already correct and " +
                "is deliberately left alone. The device stores only a plan id — no price, no " +
                "label — so any number here would be invented. The Amazon price is not known to " +
                "any Dashie-side store; it lives in the Amazon Console.",
            "Active", provider.getStatusDisplay(paymentForbidden = false),
        )
    }

    // ⚠️ THIS TEST WENT RED BY DESIGN when F3 landed, and that was the test WORKING.
    // It asserted the price unconditionally, which is exactly the behaviour F3 changes. It is
    // extended into a MATRIX over both build modes rather than having its assertion flipped —
    // flipping would have preserved the count and lost the coverage.

    // ── THE SEAM THESE LEGS NOW READ THROUGH (A s193, AR s1 F3 ③) ────────────────
    //
    // 🔴 The price literals moved OUT of SubscriptionStateProvider into
    // `halite/billing/SubscriptionPlanPrices`, real in src/subscribeWebImpl and EMPTY in
    // src/subscribeWebStub — because F3's runtime gate stopped the price RENDERING but left
    // it PRESENT in the amazon dex (measured on a real assembleAmazonRelease, 2026-09-10),
    // and vc195 was rejected on artifact CONTENT.
    //
    // ⇒ These legs must be VARIANT-AWARE, or they assert a string that this variant is
    // correctly built without. `testAmazonDebugUnitTest` compiles the stub;
    // `testStagingDebugUnitTest` compiles the impl. Each asserts the behaviour that is
    // right for the artifact it is running against — and the flavour pin below is what
    // stops "variant-aware" quietly becoming "asserts nothing on amazon".
    private val monthlyPrice get() = SubscriptionPlanPrices.priceFor("dashie_monthly")
    private val annualPrice get() = SubscriptionPlanPrices.priceFor("dashie_annual")
    private val priceIsCompiledIn get() = monthlyPrice.isNotEmpty()

    @Test fun `the price seam is present off-amazon and ABSENT on amazon`() {
        // The artifact half of F3, pinned directly rather than inferred from a rendered
        // string. Both directions, so neither variant's leg can be vacuous: on amazon the
        // absence IS the requirement, everywhere else the presence is.
        // The stub flavors are amazon AND both Dashie Kids flavors (D-516, e91556138: Kids takes amazon's payment stubs,
        // app/build.gradle.kts `flavor == "amazon" || flavor in kidsFlavors`). This leg knew only amazon, so it red on
        // dashieKids* from 10-25 until KS 11-21.
        if (BuildConfig.FLAVOR == "amazon" || BuildConfig.KIDS_APP) {
            assertEquals(
                "The amazon and Dashie Kids flavors must compile src/subscribeWebStub, so the Stripe price is " +
                    "not in the artifact at all — not merely unrendered.",
                "", monthlyPrice,
            )
            assertEquals("", annualPrice)
        } else {
            assertEquals("\$2.99/month", monthlyPrice)
            assertEquals("\$29.99/year", annualPrice)
        }
    }

    @Test fun `where payment is allowed the Stripe price still renders, unchanged`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE
        subs.subscriptionPlan = "dashie_monthly"

        val expected = if (priceIsCompiledIn) "Active — $monthlyPrice" else "Active — Monthly"
        assertEquals(
            "Play/sideload/local behaviour must not move: this is byte-identical to the string " +
                "rendered before F3. On amazon the price is not compiled in at all, so the NAME " +
                "is the correct fallback even with payment nominally allowed.",
            expected, provider.getStatusDisplay(paymentForbidden = false),
        )
    }

    @Test fun `where payment is forbidden the price is suppressed but the plan NAME survives`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE
        subs.subscriptionPlan = "dashie_monthly"

        assertEquals(
            "The price is an INDUCEMENT and is suppressed; the plan name is a FACT about an " +
                "account the user already pays for and survives. Losing the name too would tell " +
                "a paying Amazon customer less about their own subscription than we know.",
            "Active — Monthly", provider.getStatusDisplay(paymentForbidden = true),
        )
    }

    @Test fun `the annual plan behaves the same in both modes`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE
        subs.subscriptionPlan = "dashie_annual"

        val allowed = if (priceIsCompiledIn) "Active — $annualPrice" else "Active — Annual"
        assertEquals(allowed, provider.getStatusDisplay(paymentForbidden = false))
        assertEquals("Active — Annual", provider.getStatusDisplay(paymentForbidden = true))
    }

    @Test fun `no Amazon price is ever substituted for a suppressed one`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE
        subs.subscriptionPlan = "dashie_monthly"

        val restricted = provider.getStatusDisplay(paymentForbidden = true)
        // The Amazon SKUs are priced higher ON PURPOSE ($3.49/$34.99, John 2026-09-10). The fix is
        // ABSENT, not substituted — a second hardcoded pair is the same defect at a new number.
        assertEquals(
            "A suppressed price must not be replaced by the Amazon number, or by any number. " +
                "The device stores only a plan id; the real price arrives as SDK product data.",
            false, restricted.contains("$"),
        )
    }

    @Test fun `suppression cannot invent a plan for an unknown id`() {
        subs.subscriptionStatus = SubscriptionPreferences.STATUS_ACTIVE
        subs.subscriptionPlan = AMAZON_TERM_SKU

        // Both modes: no name, no price, and still no contradiction of the status.
        assertEquals("Active", provider.getStatusDisplay(paymentForbidden = false))
        assertEquals("Active", provider.getStatusDisplay(paymentForbidden = true))
    }

    // ── ⑤ OVER-CORRECTION GUARD: the literal "null" is ABSENT, not UNKNOWN ──────────

    @Test fun `a cancelled customer whose plan arrived as JSON null is not told they subscribe`() {
        // Exactly what the wire does today: buildCancelPatch sends subscription_plan: null, and
        // org.json's optString stores the four characters n-u-l-l.
        subs.importFromJson("""{"subscription_status":"canceled","subscription_plan":null}""")

        assertEquals(
            "precondition: this test is only meaningful while optString still stores \"null\". " +
                "If this fails, the underlying importFromJson bug was fixed and this guard " +
                "should be re-pointed rather than deleted.",
            "null", subs.subscriptionPlan,
        )
        assertEquals(
            "the literal string \"null\" means ABSENT, not 'a plan we lack a label for'. Reading " +
                "it as unknown would tell someone who CANCELLED that they still have a " +
                "subscription — the defect this fix exists to remove, pointing the other way.",
            "None", provider.getPlanDisplay(),
        )
    }
}
