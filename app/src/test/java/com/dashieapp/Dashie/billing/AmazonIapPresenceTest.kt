package com.dashieapp.Dashie.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Drives [AmazonIapPresence] — whether our purchase dialog is on screen at each point.
 *
 * The defect these legs exist for (2026-09-09, John): pressing Monthly left our dialog on
 * screen for the whole launch, and Amazon's purchase screen was behind it the entire time.
 * *"as soon as i hit the back button after selecting monthly the purchase screen shows."*
 *
 * The trap these legs exist for is the OPPOSITE one, and it is the reason the fix is a mapping
 * rather than a `dismiss()`: `SubscribeUi.applyPurchaseResult` early-returns on everything that
 * is not `Granted`, so a dialog that leaves the screen and never comes back renders every
 * failure message to nobody.
 */
class AmazonIapPresenceTest {

    /** Every result the seam can produce. The `when` in [AmazonIapPresence.forResult] is what
     *  the COMPILER checks for exhaustiveness; this list is what these legs iterate. If a sixth
     *  result is added, `forResult` fails to compile before this list can go stale. */
    private val everyResult = listOf<AmazonIapResult>(
        AmazonIapResult.Granted(renewalAtIso = "2026-10-09T00:00:00Z", entitlementJson = "{}"),
        AmazonIapResult.Granted(renewalAtIso = null),
        AmazonIapResult.Refused("You already subscribe through the web."),
        AmazonIapResult.Retryable("We couldn't reach Amazon. Please try again."),
        AmazonIapResult.Canceled,
        AmazonIapResult.Unsupported,
    )

    // 🔴 THE LEG THIS CLASS EXISTS FOR, and it is an invariant rather than a value: a result
    // that leaves the dialog HIDDEN is a message the customer can never read, on the one screen
    // that takes money. That is the dead-end purchase control Amazon rejected vc175 and vc195
    // for, arriving through the fix for a different problem.
    @Test
    fun `no result may leave the dialog hidden`() {
        for (result in everyResult) {
            assertNotEquals(
                "$result would leave the status text rendering to nobody — SubscribeUi drops " +
                    "every non-Granted result, so this dialog is the only surface that shows it",
                AmazonIapPresence.Presence.HIDDEN,
                AmazonIapPresence.forResult(result),
            )
        }
    }

    // The whole point of the change: our window must stop covering Amazon's while it launches.
    @Test
    fun `the dialog leaves the screen while Amazon is being launched`() {
        assertEquals(AmazonIapPresence.Presence.HIDDEN, AmazonIapPresence.whileLaunching())
    }

    // HIDDEN, not DISMISSED — the deliberate half of the collision. The status TextView, the
    // button references and the focus state all have to survive the trip so that a Refused
    // coming back three seconds later has somewhere to land.
    @Test
    fun `launching hides the dialog rather than destroying it`() {
        assertNotEquals(
            "dismissing would tear down the view hierarchy the failure messages are written into",
            AmazonIapPresence.Presence.DISMISSED,
            AmazonIapPresence.whileLaunching(),
        )
    }

    // Every message-carrying outcome must come BACK on screen. Refused and Retryable each hold
    // a sentence written for the customer; Canceled puts them back on a surface they can retry
    // from rather than dropping them on the dashboard with no explanation of what just happened.
    @Test
    fun `every outcome the customer has to read brings the dialog back`() {
        assertEquals(
            AmazonIapPresence.Presence.VISIBLE,
            AmazonIapPresence.forResult(AmazonIapResult.Refused("an active web subscription")),
        )
        assertEquals(
            AmazonIapPresence.Presence.VISIBLE,
            AmazonIapPresence.forResult(AmazonIapResult.Retryable("try again in a moment")),
        )
        assertEquals(
            AmazonIapPresence.Presence.VISIBLE,
            AmazonIapPresence.forResult(AmazonIapResult.Canceled),
        )
    }

    // A completed purchase hands off to the caller, which refreshes the surface underneath.
    // Leaving the purchase dialog up over a paid account is row 217's symptom in miniature.
    @Test
    fun `a granted purchase closes the dialog for good`() {
        assertEquals(
            AmazonIapPresence.Presence.DISMISSED,
            AmazonIapPresence.forResult(AmazonIapResult.Granted(renewalAtIso = null)),
        )
        assertEquals(
            "the entitlement payload does not change what should be on screen",
            AmazonIapPresence.Presence.DISMISSED,
            AmazonIapPresence.forResult(
                AmazonIapResult.Granted(renewalAtIso = "2026-10-09T00:00:00Z", entitlementJson = "{}")
            ),
        )
    }

    @Test
    fun `an unsupported store closes the dialog`() {
        assertEquals(
            AmazonIapPresence.Presence.DISMISSED,
            AmazonIapPresence.forResult(AmazonIapResult.Unsupported),
        )
    }

    // Two results that carry different text must not be distinguished by PRESENCE — the message
    // is the variable, the screen is not. Guards against a future "…but this one is special".
    @Test
    fun `presence does not depend on the message a result carries`() {
        assertEquals(
            AmazonIapPresence.forResult(AmazonIapResult.Refused("a")),
            AmazonIapPresence.forResult(AmazonIapResult.Refused("something entirely different")),
        )
        assertEquals(
            AmazonIapPresence.forResult(AmazonIapResult.Retryable("a")),
            AmazonIapPresence.forResult(AmazonIapResult.Retryable("something entirely different")),
        )
    }
}
