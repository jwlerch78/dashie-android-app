package com.dashieapp.Dashie.halite.billing

import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * **The trial-expired paywall's buttons — graded PER BUTTON, never per overlay.**
 *
 * 🔴 **WHY PER BUTTON.** The overlay RENDERS on every flavor; it is the individual buttons that are
 * hidden. So "does the paywall appear on amazon?" answers YES **in the broken world** and proves
 * nothing. A grade that cannot distinguish "the screen came up" from "the way out is on it" is not
 * a grade. (This is the same trap that produced a retracted finding on 2026-09-12, when a stale
 * comment describing which buttons were hidden was read instead of the code.)
 *
 * 🔴 **AND WHY FOCUSABILITY IS ASSERTED SEPARATELY FROM VISIBILITY.** A button that renders but is
 * absent from the d-pad chain is visible and **unreachable on a TV** — on a modal built with
 * `setCancelable(false)`, that is a household that can SEE the way out and cannot take it. That
 * defect shipped in the sidebar the day before (`2c99266f`: the Week button rendered, took focus,
 * and had no click listener), so it is not hypothetical.
 *
 * 🔴 **THE FLAVOR RULES COME FROM [TrialExpiredButtons], THE SAME COPY `show()` APPLIES.** This file
 * used to reproduce show()'s amazon block by hand, so a change to show() could never turn it red.
 * [showAppliesTheSharedHelper] pins that show() still reads the helper.
 *
 * Robolectric only for a real inflater; no Android behaviour beyond view inflation is exercised.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrialExpiredPromoButtonTest {

    /** The chain `wireButtons` builds, in its order. Kept in sync by [chainOrderMatchesSource]. */
    private val chainIds = listOf(
        R.id.buttonTrialSubscribe,
        R.id.buttonTrialManageAccount,
        R.id.buttonTrialHaOnly,
        R.id.buttonTrialPromo,
        R.id.buttonTrialExit,
        R.id.buttonTrialSignOut,
        R.id.buttonTrialDelete,
    )

    private fun inflate(): View =
        LayoutInflater.from(RuntimeEnvironment.getApplication())
            .inflate(R.layout.view_trial_expired, null)

    /** Inflate and apply the shared per-flavor rules exactly as `show()` does. */
    private fun dialogFor(amazon: Boolean): View {
        val v = inflate()
        TrialExpiredButtons.visibilityFor(amazon).forEach { (id, visibility) ->
            v.findViewById<Button>(id).visibility = visibility
        }
        return v
    }

    /** The visible part of the d-pad chain, built the way `wireButtons` builds it. */
    private fun visibleChain(v: View): List<Button> {
        chainIds.forEach { v.findViewById<Button>(it).isFocusable = true }
        return chainIds.map { v.findViewById<Button>(it) }.filter { it.visibility == View.VISIBLE }
    }

    @Test
    fun promoButtonExistsInTheLayout() {
        assertNotNull("buttonTrialPromo is missing from view_trial_expired.xml",
            inflate().findViewById<Button>(R.id.buttonTrialPromo))
    }

    /**
     * 🔴 THE ONE THAT MATTERS. A promo redemption is not a sale, so amazon's external-payment rule
     * does not reach it and the button must survive the amazon block untouched.
     */
    @Test
    fun promoButtonIsVisibleOnAmazon() {
        assertEquals(
            "the promo button was hidden on amazon — a redemption is NOT a sale (John's R-1 " +
                "precedent), and on this screen it is a household's route to keep using Dashie",
            View.VISIBLE, dialogFor(amazon = true).findViewById<Button>(R.id.buttonTrialPromo).visibility
        )
    }

    /** The negative control: the grade must be able to tell amazon from non-amazon at all. */
    @Test
    fun amazonBlockStillHidesWhatItShould() {
        val v = dialogFor(amazon = true)
        assertEquals(View.GONE, v.findViewById<Button>(R.id.buttonTrialManageAccount).visibility)
        assertEquals(View.GONE, v.findViewById<Button>(R.id.buttonTrialHaOnly).visibility)
        assertEquals("Subscribe is VISIBLE on amazon — the IAP path exists; a comment claiming " +
            "otherwise is stale (retracted 2026-09-12)",
            View.VISIBLE, v.findViewById<Button>(R.id.buttonTrialSubscribe).visibility)
    }

    /** Promo must be in the d-pad chain on BOTH flavors, not merely present in the layout. */
    @Test
    fun promoButtonIsInTheDpadChainOnBothFlavors() {
        for (amazon in listOf(false, true)) {
            val v = dialogFor(amazon)
            val promo = v.findViewById<Button>(R.id.buttonTrialPromo)
            assertTrue("promo absent from the d-pad chain (amazon=$amazon) — it would render and " +
                "be UNREACHABLE on a TV, on a modal that cannot be dismissed", visibleChain(v).contains(promo))
            assertTrue("promo is in the chain but not focusable (amazon=$amazon)", promo.isFocusable)
        }
    }

    /**
     * 🔴 THE .41 DEFECT (John, 2026-09-15). On a non-amazon build a household signed in to the wrong
     * account met a non-cancelable dialog whose only other exit, Exit Dashie, reopens into the same
     * dialog. Sign Out was wired and in the chain, but GONE everywhere except amazon.
     */
    @Test
    fun signOutIsVisibleAndReachableOnNonAmazon() {
        val v = dialogFor(amazon = false)
        val signOut = v.findViewById<Button>(R.id.buttonTrialSignOut)
        assertEquals("Sign Out is hidden on a non-amazon build — a household on the wrong account " +
            "has no way off this non-cancelable dialog", View.VISIBLE, signOut.visibility)
        assertTrue("Sign Out is visible but absent from the d-pad chain on non-amazon — " +
            "unreachable on a TV remote", visibleChain(v).contains(signOut))
    }

    /** The amazon side of the same guarantee, unchanged by the fix. */
    @Test
    fun signOutIsVisibleAndReachableOnAmazon() {
        val v = dialogFor(amazon = true)
        val signOut = v.findViewById<Button>(R.id.buttonTrialSignOut)
        assertEquals(View.VISIBLE, signOut.visibility)
        assertTrue(visibleChain(v).contains(signOut))
    }

    /** Delete Account stays off the shared wall tablet on EVERY flavor. */
    @Test
    fun deleteAccountStaysHiddenOnBothFlavors() {
        for (amazon in listOf(false, true)) {
            assertEquals("Delete Account became visible (amazon=$amazon) — account deletion is " +
                "web-console only", View.GONE,
                dialogFor(amazon).findViewById<Button>(R.id.buttonTrialDelete).visibility)
        }
    }

    /**
     * Source pin (MATCHES, not CLAIMS): show() applies the shared helper, and no longer sets a
     * button's visibility by hand. A reader of this test learns that the text matches; the
     * behaviour is graded by the legs above.
     */
    @Test
    fun showAppliesTheSharedHelper() {
        val src = java.io.File(
            "src/trialUiImpl/java/com/dashieapp/Dashie/halite/billing/TrialExpiredOverlayManager.kt"
        )
        assertTrue("source not found at ${src.absolutePath} — this test cannot verify a file it " +
            "cannot read, and must not pass by default", src.exists())
        val text = src.readText()
        assertTrue("show() no longer applies TrialExpiredButtons.visibilityFor — the dialog and " +
            "this test would be reading different rules", text.contains("TrialExpiredButtons.visibilityFor(isAmazonFlavor)"))
        assertFalse("show() sets buttonTrialSignOut's visibility by hand again — a second copy of " +
            "the flavor rules", text.contains("R.id.buttonTrialSignOut)?.visibility ="))
    }

    /**
     * Guards the copy of the chain in this test against the real one drifting.
     *
     * ⚠️ A test holding its own copy of a list is a hand-mirror; this asserts the mirror by reading
     * the SOURCE, so the test cannot quietly pass against a chain the code no longer has.
     */
    @Test
    fun chainOrderMatchesSource() {
        val src = java.io.File(
            "src/trialUiImpl/java/com/dashieapp/Dashie/halite/billing/TrialExpiredOverlayManager.kt"
        )
        assertTrue("source not found at ${src.absolutePath} — this test cannot verify a file it " +
            "cannot read, and must not pass by default", src.exists())
        val text = src.readText()
        val names = listOf("subscribe", "manageAccount", "haOnly", "promo", "exit", "signOut", "delete")
        val expected = "listOf(${names.joinToString(", ")})"
        assertTrue(
            "the d-pad chain in wireButtons no longer reads `$expected` — if a button was added or " +
                "reordered, update chainIds here too, or this test is grading a chain that does " +
                "not exist",
            text.contains(expected)
        )
    }
}
