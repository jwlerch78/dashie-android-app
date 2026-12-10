package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.edition.EditionSeams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the edition split on the Account page.
 *
 * ## Why this needs a test rather than a reading
 *
 * The defect it guards is **invisible on inspection**: `signInSection` is gated on
 * `notLinked`, which reads like a condition that would hide it — and on Dashie it does. But a
 * Chickadee device is **never** linked, so `notLinked` is permanently true and the section
 * rendered **always**: a standing invitation to sign into a Dashie account, in the account-free
 * edition. Nobody spotted it for months because the guard looks like it is doing the job.
 *
 * ## Why it asserts on CONSTRUCTION, not on visibility
 *
 * The fix builds the section conditionally (`listOfNotNull` + `takeIf`) rather than adding
 * another `visibleWhen`. A hidden section is still in the schema and is one state-change from
 * rendering; an absent one leaves nothing to reach. So the test asks *"is it in the list at
 * all"* — the property actually being claimed.
 *
 * This runs per variant: the `chickadeeDev` unit-test variant compiles `chickadeeStub`'s
 * `EditionSeams`, the Dashie variants compile the real one. Both directions are asserted from
 * one body, keyed off the same capability the production code reads, so the test cannot pass
 * vacuously by agreeing with itself about which edition it is in.
 */
class AccountPageEditionTest {

    private fun sectionHeaders() = AccountPageSchema.create().sections.map { it.header }

    @Test
    fun `sign-in section exists only where the product has accounts`() {
        val hasSignIn = AccountPageSchema.create().sections.any { section ->
            section.items.any { it.id == "sign_in" || it.id == "sign_up" }
        }
        assertEquals(
            "The sign-in/sign-up section must be present iff this edition has accounts. " +
                "It is gated on `notLinked`, which is PERMANENTLY true in an account-free " +
                "edition — so a Condition would never have hidden it.",
            EditionSeams.hasAccounts,
            hasSignIn
        )
    }

    @Test
    fun `billing sections exist only where the product has a plan to sell`() {
        // Same defect shape as the sign-in section, one page down: `subscriptionGate` requires
        // `account.isLinked`, permanently false in the account-free edition — so the rows never
        // rendered there and still compiled "Dashie Plan" / "Subscribe to Dashie" into that
        // edition's artifact. Asserting on CONSTRUCTION is again the property actually claimed:
        // they must be ABSENT, not hidden.
        val schema = AccountPageSchema.create()
        val hasPlanHeader = schema.sections.any { it.header == "Dashie Plan" }
        val hasSubscribeRow = schema.sections.any { s -> s.items.any { it.id == "subscribe" } }

        // 🔴 SECOND AXIS, added 2026-09-06 (A, row 180 part 2) — "has accounts" was never the
        // whole condition, and the amazon variant is where that showed. Having an account is
        // necessary to sell a plan; having a way to TAKE THE MONEY is also necessary, and on
        // THIS BRANCH the amazon flavor has neither the Appstore SDK nor an amazonIap source
        // set, so `showSubscribeFlow` broadcasts to the ControlCenter QR — an external payment
        // page Amazon's DSA forbids. So the billing sections are ABSENT there, by the same
        // "absent, not hidden" rule this file exists to enforce.
        //
        // ✅ THE CARVE-OUT IS GONE, 2026-09-09, because the SDK arrived (N s14).
        //
        // The note that stood here said: *"this carve-out leaves WITH the SDK, as one unit at
        // the merge — expect a conflict here AND at `AccountBillingSections.NO_IN_APP_PURCHASE`,
        // and resolve BOTH to N's version. Fixing one and not the other is the failure mode this
        // note exists to prevent."*
        //
        // 🔴 THAT IS EXACTLY WHAT HAPPENED, and it is worth keeping because the note was RIGHT
        // and still did not save us. The amazon merge produced conflicts in only two of the
        // three sites — `AccountBillingSections.kt` and `AccountSubscribeReachabilityTest.kt`,
        // both resolved correctly. **This third site auto-merged CLEAN and silently**, because
        // the two branches had not edited the same lines here; git had nothing to ask about. So
        // the unit was split by the merge algorithm rather than by anyone's judgement, the
        // suite went red on `feature-voice`, and a release was being cut from it.
        //
        // 📌 The lesson is not "read the note" — someone did write it, in the right place. It is
        // that **a hand-written warning cannot bind files git never shows you.** The reliable
        // form is a gate: on this branch the amazon flavor HAS the Appstore SDK and an
        // `amazonIapImpl` source set, so `hasAccounts` alone is the condition, and if the SDK is
        // ever removed again the compile of `AmazonIapSeam` fails long before this assertion.
        val canSellAPlan = EditionSeams.hasAccounts

        assertEquals(
            "The billing sections must be present iff this edition has accounts AND a way to " +
                "take payment. They come from EditionSeams.accountBillingSections, whose " +
                "Chickadee twin returns emptyList(), and which is empty on a flavor with no " +
                "in-app purchase mechanism.",
            canSellAPlan,
            hasPlanHeader
        )
        assertEquals(
            "The Subscribe row must be present iff this edition can sell a plan.",
            canSellAPlan,
            hasSubscribeRow
        )
    }

    @Test
    fun `on amazon, Subscribe is present but Manage account is NOT`() {
        // Added 2026-09-03 (N s5) because the assertion above does not discriminate the fix
        // it was reporting. Both rows used to be removed on amazon under ONE guard; the
        // existing `hasSubscribeRow` check goes green whether you restore only Subscribe
        // (correct) or restore BOTH (the actual Amazon violation — Manage account opens a
        // mobile-site QR to a payment-capable web page). So the passing test would have
        // blessed the wrong fix. This one pins the pair.
        //
        // Subscribe is compliant on amazon because `ext:subscribe` is an internal token:
        // AccountSettings routes it to SubscribeUi, which early-returns into the Amazon IAP
        // dialog on this flavor and never reaches the web/QR builder.
        if (!EditionSeams.hasAccounts) return   // account-free edition has neither; covered above

        val schema = AccountPageSchema.create()
        val hasSubscribe = schema.sections.any { s -> s.items.any { it.id == "subscribe" } }
        val hasManageAccount = schema.sections.any { s -> s.items.any { it.id == "manage_account" } }
        val isAmazon = com.dashieapp.Dashie.BuildConfig.FLAVOR == "amazon"

        assertTrue(
            "Subscribe must exist on every account-bearing flavor, amazon included — on amazon " +
                "it is the ONLY in-app route to the IAP purchase dialog outside the trial-expired paywall.",
            hasSubscribe
        )
        assertEquals(
            "Manage account must be ABSENT on amazon (it opens a payment-capable web page) and " +
                "PRESENT everywhere else.",
            !isAmazon,
            hasManageAccount
        )
    }

    @Test
    fun `the Dashie Plan section is REACHABLE on amazon, not merely constructed`() {
        // 🔴 Added 2026-09-03 (N s5) after the construction-only assertions above blessed an
        // unreachable row. This class's own KDoc says it asserts on CONSTRUCTION rather than
        // visibility, and that was right for the question it was written for (absence in the
        // account-free edition). It is the WRONG question here: on amazon the section was
        // built with every item present and gated `Condition.Never`, so restoring the
        // Subscribe row made the schema correct and the screen unchanged. Gating a route is
        // not delivering the feature behind it — this asserts the route.
        if (!EditionSeams.hasAccounts) return

        val plan = AccountPageSchema.create().sections.firstOrNull { it.header == "Dashie Plan" }
        assertTrue("The Dashie Plan section must exist on an account-bearing edition", plan != null)
        assertNotEquals(
            "The Dashie Plan section is gated Condition.Never, so Subscribe can never render " +
                "however correct the schema looks. On amazon this is the ONLY in-app route to " +
                "the IAP purchase dialog outside the trial-expired paywall.",
            com.dashieapp.Dashie.halite.settings.schema.Condition.Never,
            plan!!.visibleWhen
        )
    }

    @Test
    fun `the credit meter stays in BOTH editions`() {
        // The counterpart assertion, and it is here to stop an over-correction rather than a
        // regression: "Dashie Cloud" is edition-NEUTRAL by decision (John, 2026-07-30/08-03) —
        // the meter is the same product on both editions. When the billing sections moved to
        // src/dashie it would have been easy, and wrong, to take this with them.
        val hasCredits = AccountPageSchema.create().sections.any { it.header == "Dashie Cloud" }
        assertTrue(
            "The Dashie Cloud credit section must exist in EVERY edition — it is deliberately " +
                "edition-neutral, not part of the paid-plan split.",
            hasCredits
        )
    }

    @Test
    fun `PIN settings survive in BOTH editions`() {
        // The page is kept in Chickadee precisely because PIN lives on it (John, 2026-08-03).
        // If a future change gates the whole page instead, this fails — which is the point:
        // losing PIN is the silent regression that decision was made to avoid.
        val hasPin = AccountPageSchema.create().sections.any { section ->
            section.items.any { it.id == "set_pin" }
        }
        assertTrue("PIN Settings must exist in every edition — it is a kiosk function, " +
            "not an account function, and it is why the Account page stays.", hasPin)
    }

    @Test
    fun `the page itself is never edition-gated away`() {
        assertTrue("The Account page must exist in both editions.", sectionHeaders().isNotEmpty())
    }
}
