package com.dashieapp.Dashie.billing

/**
 * Whether the Amazon purchase dialog should be ON SCREEN at each point in a purchase attempt.
 *
 * ## WHY THIS EXISTS (2026-09-09, N s16) — John found the mechanism himself
 *
 * *"as soon as i hit the back button after selecting monthly the purchase screen shows. then
 * it shows even without that the next time."*
 *
 * ⇒ Amazon's `PurchaseActivity` was being started all along. It could not be seen because
 * **our own dialog was still on screen** — [AmazonIapPurchaseDialog]'s `buy()` deliberately
 * kept it up showing "Opening Amazon…" for the whole of `launchPurchase`. Back removed our
 * dialog and Amazon's screen was there. Every minute of the 180 s watchdog John sat through
 * was spent with the purchase screen one Back-press away.
 *
 * 🔴 **THIS IS NOT YET CALLED A ROOT CAUSE, AND THE DISTINCTION IS LOAD-BEARING.** It explains
 * every recorded FAILURE and explains none of the SUCCESSES: Doors 1, 2 and 3 open this same
 * dialog through the same funnel, so our window is in front on all five recorded presses — yet
 * Doors 1+2 went 3-for-3 and Door 3 went 0-for-2. Something still separates them and nobody has
 * identified it (the only structural difference found so far: Door 3 stacks this dialog over the
 * trial-expired overlay, two of our windows against one). O's Door 2 / Door 3 A/B, pressed back
 * to back with the account in the same state, is still owed. **A cause that explains only the
 * failures is not a root cause** — three explanations of this one symptom were published and
 * withdrawn on 09-09 alone.
 *
 * ## The collision this object resolves, and why it is a separate file
 *
 * "Get out of Amazon's way" and "explain what happened" pull in opposite directions:
 *
 * - `finish()` shows `Refused`/`Retryable` **in place** rather than dismissing, on purpose —
 *   *"the customer may have just paid, and closing the only screen that explains what happened
 *   is how a recoverable state becomes a support ticket."*
 * - [com.dashieapp.Dashie.halite.billing.SubscribeUi.applyPurchaseResult] early-returns on
 *   everything that is not `Granted`, so a dialog that is simply dismissed leaves **every
 *   failure message with nowhere to render at all.**
 *
 * The shape John chose (2026-09-09): **hide on launch, show again on any non-`Granted`
 * result.** Both properties are kept — our window stops covering Amazon's, and the status text
 * still lands on the screen that was already explaining things.
 *
 * It is an object in `main` for the same reason as [AmazonIapFocus], [AmazonIapRestore] and
 * [AmazonIapPurchaseWatch]: the dialog lives in `amazonIapImpl`, which needs the Appstore SDK on
 * the classpath, so nothing there can be unit-tested. The DECISION lives here where the JVM can
 * drive it and the dialog is left holding "apply what this returned".
 *
 * 🔴 **WHAT THIS DOES NOT CLAIM: that hiding our window is SUFFICIENT to let Amazon's activity
 * front.** That is a device observation (standing rule 3) and it has not been made — `.41` is
 * stuck in the HA-only kiosk view. `Dialog.hide()` sets the decor `GONE`, which takes the window
 * out of the visible set; `dismiss()` additionally removes the window token. If a device press
 * shows Amazon still trapped behind us, the token is the thing that matters and this object's
 * `HIDDEN` becomes `DISMISSED` — the mapping changes, the collision it resolves does not.
 */
object AmazonIapPresence {

    enum class Presence {
        /** On screen and interactive. */
        VISIBLE,

        /** Off screen, but alive — every view reference and the status text survive. */
        HIDDEN,

        /** Gone for good; the attempt is over and [AmazonIapPurchaseDialog]'s caller takes over. */
        DISMISSED,
    }

    /**
     * While `PurchasingService.purchase()` runs and Amazon is coming to the foreground.
     *
     * A function rather than a constant so the call site reads as a decision, and so the one
     * place that answers "what should be on screen" is this file rather than two files.
     */
    fun whileLaunching(): Presence = Presence.HIDDEN

    /**
     * What should be on screen once the attempt produces a result.
     *
     * 🔴 THE INVARIANT, and it is the whole reason this is not an `if` in the dialog: **no
     * result may leave the dialog `HIDDEN`.** A hidden dialog renders its status text to nobody
     * and `SubscribeUi` drops every non-`Granted` result on the floor, so a `HIDDEN` mapping
     * here is a message the customer can never read — which is exactly the dead-end purchase
     * control Amazon rejected vc175 and vc195 for. Pinned by a test.
     *
     * Exhaustiveness is the COMPILER's job, not the test's: this is a `when` expression over a
     * sealed class, so a sixth [AmazonIapResult] breaks the build here rather than silently
     * inheriting a default.
     */
    fun forResult(result: AmazonIapResult): Presence = when (result) {
        // The purchase landed. The dialog's job is done and its caller refreshes the surface
        // underneath — keeping it up would leave a purchase screen over a paid account.
        is AmazonIapResult.Granted -> Presence.DISMISSED

        // Not an amazon build, or the store is gone. Nothing this screen can offer.
        AmazonIapResult.Unsupported -> Presence.DISMISSED

        // All three carry something the customer has to READ, and this dialog is the only
        // surface that renders it (SubscribeUi early-returns on all of them).
        is AmazonIapResult.Refused -> Presence.VISIBLE
        is AmazonIapResult.Retryable -> Presence.VISIBLE

        // Backed out of Amazon's own screen. They are still on the purchase surface they
        // chose to open, and both terms come back enabled so a second attempt costs one press.
        AmazonIapResult.Canceled -> Presence.VISIBLE
    }
}
