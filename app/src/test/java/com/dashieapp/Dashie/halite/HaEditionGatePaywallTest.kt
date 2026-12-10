package com.dashieapp.Dashie.halite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Row 180, 2026-09-06 — the paywall must not be suppressed for a PAYING SHAPE.
 *
 * ## What was false, measured on a device rather than reasoned about
 *
 * On GN43T4035025014Q, signed in as a real customer whose subscription row said `ha_only`,
 * pressing the only Subscribe surface Amazon offers produced these two lines, two apart:
 *
 *     I MainActivity : 💳 Trial-expired Subscribe tapped — opening purchase flow
 *     I HaEditionGate: DROP: paywall surface 'subscribe QR flow' suppressed — HA edition
 *                      is free (no account, no subscription)
 *
 * The IAP branch was never reached. And one layer up, the modal that carries that button
 * had already been suppressed by the same predicate: `Trial-expired dialog shown` appeared
 * ZERO times after a cold boot in that state. Two symptoms, one predicate — `isHaMode`,
 * which is true for THREE different shapes and only one of them is the free edition.
 *
 * A signed-in device at `ha_only` or `forceKioskMode` is a Dashie customer whose
 * subscription lapsed. The trial-expired overlay is not a paywall to hide from them; it IS
 * the sale, and on the Amazon line it is the only purchase entry point that exists. Hiding
 * it recreates the vc175/vc195 shape — a Subscribe control that visibly does nothing —
 * which Amazon rejected twice.
 *
 * ## Two legs, deliberately, because either alone passes while the product is broken
 *
 * ① the TRUTH TABLE over all four shapes, and ② the WIRING, because a correct predicate
 * that nothing calls is the failure this codebase has hit repeatedly (a rule-10 companion:
 * flipping an input proves the branch, never that the branch is reached).
 */
class HaEditionGatePaywallTest {

    // ── ① the truth table ───────────────────────────────────────────────────────
    // The three HA-mode shapes are all `showsDashboard = false`; what separates the free
    // edition from a customer is `isLinked`. That is the whole of row 180.

    @Test
    fun `never signed in is the free edition — suppressed`() {
        assertTrue(
            "the account-free HA edition has nothing to sell and must stay suppressed",
            HaEditionGate.isAccountFreeShape(showsDashboard = false, isLinked = false)
        )
    }

    @Test
    fun `signed in but HA-only display is a CUSTOMER — not suppressed`() {
        assertFalse(
            "ha_only is a lapsed Dashie customer; the trial-expired overlay IS the sale, " +
                "and on Amazon it is the only purchase entry point",
            HaEditionGate.isAccountFreeShape(showsDashboard = false, isLinked = true)
        )
    }

    @Test
    fun `signed in but forced kiosk is a CUSTOMER — not suppressed`() {
        assertFalse(
            "forceKioskMode is a display choice, not an edition — the account still pays",
            HaEditionGate.isAccountFreeShape(showsDashboard = false, isLinked = true)
        )
    }

    @Test
    fun `a normal dashboard device is never suppressed`() {
        assertFalse(
            "the ordinary paying device must reach every paywall surface",
            HaEditionGate.isAccountFreeShape(showsDashboard = true, isLinked = true)
        )
    }

    @Test
    fun `the predicate is not merely isHaMode — the two must disagree somewhere`() {
        // 🔴 The one that would have caught row 180 before it shipped. If someone
        // "simplifies" isAccountFreeShape back to !showsDashboard, every assertion above
        // except the signed-in ones still passes, and this one names the regression.
        val haModeSaysBlock = true // !showsDashboard, for a signed-in ha_only device
        val accountFreeSaysBlock =
            HaEditionGate.isAccountFreeShape(showsDashboard = false, isLinked = true)
        assertTrue(
            "isAccountFreeShape must be STRICTLY narrower than isHaMode: for a signed-in " +
                "ha_only device isHaMode blocks and this must not",
            haModeSaysBlock && !accountFreeSaysBlock
        )
    }

    // ── ② the wiring ────────────────────────────────────────────────────────────
    // Source-level, for the same reason AmazonIapStartupTest is: the real call needs a
    // Context and an AccountPreferences, and faking those would test the fake. What is
    // checkable exactly is the property that was false — that these two call sites consult
    // the narrow predicate. Both were `isHaMode` on 2026-09-05 and the product was broken
    // in two visible places because of it.

    private fun source(rel: String): String {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            val f = File(dir, rel)
            if (f.isFile) return f.readText()
            dir = dir.parentFile ?: return@repeat
        }
        fail("could not locate $rel from ${System.getProperty("user.dir")}")
        return ""
    }

    @Test
    fun `blockPaywall consults isAccountFree, never isHaMode`() {
        val src = source("app/src/main/java/com/dashieapp/Dashie/halite/HaEditionGate.kt")
        val body = src.substringAfter("fun blockPaywall(").substringBefore("\n    }")
        assertTrue(
            "blockPaywall must gate on the account-free shape (row 180)",
            body.contains("isAccountFree(context)")
        )
        assertFalse(
            "blockPaywall must NOT gate on isHaMode — it is true for two paying shapes",
            body.contains("isHaMode(context)")
        )
    }

    @Test
    fun `the trial-expired overlay is shown to signed-in customers`() {
        val src = source(
            "app/src/trialUiImpl/java/com/dashieapp/Dashie/halite/billing/" +   // D-516: out of src/dashie (Kids compiles a stub)
                "TrialExpiredOverlayManager.kt"
        )
        val decision = src.lines().first { it.contains("if (blocked && gateAllows") }
        assertTrue(
            "the modal's own show/dismiss decision must use isAccountFree — with isHaMode " +
                "a signed-in ha_only customer never sees the only Subscribe surface Amazon has",
            decision.contains("isAccountFree(activity)")
        )
        assertFalse(
            "isHaMode here suppressed the sale for the cohort it targets",
            decision.contains("isHaMode(activity)")
        )
    }
}
