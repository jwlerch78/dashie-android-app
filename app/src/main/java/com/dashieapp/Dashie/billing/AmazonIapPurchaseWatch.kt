package com.dashieapp.Dashie.billing

/**
 * The answer half of the PURCHASE path — row 211's defect, in the path row 211 did not fix.
 *
 * ## The defect (2026-09-09, found on a Fire TV by John's own press)
 *
 * He pressed `MONTHLY — $3.49` on `.41`. Amazon accepted the request and logged
 * `IapPurchaseItemCommandCompleted` and `IapTimeFromPurchaseItemCommandToDetailDialogInitiated`
 * — and then **never presented its dialog and never called `onPurchaseResponse`**. Measured:
 * zero listener firings, focus never left our activity. The UI sat on "Opening Amazon…" with
 * both price buttons disabled, indefinitely.
 *
 * `AmazonIapSeam` had a watchdog on RESTORE only (row 211). `pendingPurchaseCallback` was
 * cleared solely when a response arrived, so when none arrived the customer had no answer and
 * no way forward — **the dead-end purchase control that got vc175/vc195 rejected twice**, in
 * the one path nobody had driven end-to-end on a real device.
 *
 * ## ✅ RE-INSTATED 2026-09-09 EVENING, ON EVIDENCE THAT DOES NOT MENTION OUR WINDOW
 *
 * This conclusion was withdrawn earlier the same day in favour of a window-occlusion story
 * (our own dialog covering Amazon's `PurchaseActivity`). **That story is now dead, and this one
 * is measured rather than argued.** The controlled run, on vc215 `1.1.1e`:
 *
 * | variable | held at | hang? |
 * |---|---|---|
 * | our purchase dialog | **hidden** by [AmazonIapPresence] before the SDK call | yes |
 * | the trial-expired overlay | **absent** (account set to `trialing`) | yes |
 * | door | Door 3 (overlay) **and** Door 1 (Settings → Account) | yes, both |
 * | account state | `trial_expired` **and** `trialing` | yes, both |
 *
 * With every one of our own windows off the screen, `dumpsys activity activities` showed
 * **zero `PurchaseActivity` records in the stack**. There was nothing behind our dialog to
 * reveal, so removing our dialog could not and did not help.
 *
 * 🎯 **AND THE DISCRIMINATOR THIS FILE ALREADY NAMED IS PRESENT, IN AMAZON'S OWN PROCESS.**
 * Appstore pid 14292, our request id `54d78adc`, 14:09:06:
 * ```
 * IapPurchaseItemCommandInitiated
 * IapPurchaseItemCommandMissingBillingType      ← resolution BEGINS
 * IapPurchaseItemCommandResetSyncingCheckpoints
 * IapPurchaseItemCommandSuccess
 * IapTimeFromPurchaseItemCommandToDetailDialogInitiated
 * IapPurchaseItemCommandCompleted
 *                                               ← and then nothing, forever
 * ```
 * Buffer-wide counts for that run: `MissingBillingType` = 1, **`IapInAppBillingTypeHandled` = 0,
 * `IapProductDetailsFetchedFromODS` = 0.** That is exactly the failing signature named below —
 * billing-type resolution starts, the detail dialog is "initiated", and resolution never
 * completes. It happens inside `com.amazon.venezia`, not in our process.
 *
 * ⚠️ **WHAT IS STILL NOT PROVEN: that upgrading or downgrading the SDK fixes it.** This is a
 * reproducible characterisation of where the flow dies, not a demonstrated cure. The 2.x
 * decision is John's and remains untested.
 *
 * 📌 **On the withdrawal-then-reinstatement, because the record should not read as a coin
 * landing the same way twice.** The morning retraction was CORRECT on what was then known: the
 * only evidence for the SDK reading was *"focus never left our activity"*, and that observable
 * has since been measured to be junk — `activityHasWindowFocus` came back `false` with the
 * overlay up and `true` without it, in two runs where Amazon equally failed to front, so it
 * tracks OUR window stack and says nothing about Amazon. The reading is reinstated on
 * completely different evidence: Amazon's own event trace, with our windows removed as
 * variables. **Same conclusion, different and much better reason.**
 *
 * ## The original section
 *
 * Amazon's own developer community, *"Fire TV purchase hangs on SDK 3.0.9 — store gets metadata
 * response and abandons the flow; IAP 2.x work fine"* (community.amazondeveloper.com/t/…/28990),
 * reports this symptom precisely: the purchase command is accepted, product metadata comes back,
 * and the flow is then abandoned with **no dialog, no callback, no error, no retry**.
 * **Affected: Appstore SDK 3.0.7 and 3.0.9. Working: the legacy in-app-purchasing 2.x SDK.**
 * `app/build.gradle.kts` pins `com.amazon.device:amazon-appstore-sdk:3.0.9`.
 * An Amazon engineer's diagnosis on that thread: SDK 3.x stalls in the payment-methods
 * resolution callback, likely `GetAvailablePaymentMethods` returning null/empty with no
 * fallback. No fix and no workaround were offered beyond "2.x works".
 *
 * 🔴 **`IapPurchaseItemCommandMissingBillingType` IS NOT AN ERROR — do not chase it again.**
 * It appears in the WORKING 2.x flow too, immediately followed by `IapInAppBillingTypeHandled`
 * and `IapProductDetailsFetchedFromODS`. It is the START of billing-type resolution. Our
 * 2026-09-09 capture has `MissingBillingType` present and **`IapInAppBillingTypeHandled`
 * absent** — resolution begins and never completes, which is the thread's failing signature.
 * That lead was raised twice against this device's payment method and both times it was a red
 * herring; John was right that the card is fine. **The discriminating pair is the ABSENCE of
 * `IapInAppBillingTypeHandled`, not the presence of `MissingBillingType`.**
 *
 * 📌 It is intermittent, which the diagnosis explains: `PurchaseActivity` launched normally on
 * the same device and account at 10:24:09 and 10:24:40 the same morning (~450–550 ms), so a
 * payment-instrument or DevTest-allowlist explanation is refuted by measurement, not argued.
 *
 * ⇒ This class is the MITIGATION, not the cure. Whether to move to the 2.x SDK before
 * submitting is John's call and is tracked outside this file.
 *
 * ## Why this is an object in `main` rather than logic in the seam
 *
 * Same reason as [AmazonIapRestore] and [AmazonIapFocus]: the seam needs the Amazon SDK on
 * the test classpath, so nothing in it can be unit-tested. The DECISION lives here where the
 * JVM can drive it; the seam is left holding "arm it, disarm it, apply what it returned".
 */
object AmazonIapPurchaseWatch {

    /**
     * 🔴 THREE MINUTES, and deliberately far longer than [AmazonIapRestore.TIMEOUT_MS]'s 45 s.
     *
     * The two waits are not the same thing. A restore waits on OUR verifier (10 s connect +
     * 20 s read — bounded, and nobody is reading anything). A purchase waits on **Amazon's own
     * dialog and a human in front of it**: reading the terms, confirming, sometimes entering a
     * PIN or adding a payment method. A 45 s watchdog here would not report a hang, it would
     * report a false failure on a purchase that was about to succeed — AmazonIapRestore's own
     * warning, which applies with more force in this direction because money is involved.
     *
     * 📌 A spurious fire is SAFE, and that is what makes a generous timeout the right trade:
     * since `8a7fe628` a re-delivered purchase writes the entitlement on its own, so a customer
     * who really did complete the purchase gets it at the next launch or via Restore. The cost
     * of firing late is a slow screen; the cost of firing early is telling a paying customer
     * their purchase failed. Those are not symmetrical.
     *
     * ⚠️ **ALL OF THAT IS STILL TRUE AND IT WAS STILL THE WRONG NUMBER TO WAIT ALONE ON.**
     * John, on `1.1.1d`, 2026-09-09: *"3 minutes is way too long. it timed out and showed the
     * 'we didn't hear back from Amazon' note."* The watchdog worked — it fired at 180 000 ms
     * to the millisecond — and the experience was still bad, because **every one of those three
     * minutes was spent staring at "Opening Amazon…" with nothing else on screen.**
     *
     * 🔴 THE ERROR IN MY OWN REASONING, and it is written two paragraphs above this one: the
     * justification is *"a human in front of Amazon's dialog"* — but on this failure path
     * **Amazon never presents a dialog at all.** The class doc records the measurement that
     * proves it (*"focus never left our activity"*) and then the timeout ignores it. There is
     * no human reading anything, so there is nothing to be generous towards. See
     * [HANDOFF_TIMEOUT_MS].
     */
    const val TIMEOUT_MS = 180_000L

    /**
     * 🔴 THE WAIT THAT ACTUALLY MATCHES THE FAILURE — eight seconds, and it is a *different
     * question* from [TIMEOUT_MS] rather than a smaller answer to the same one.
     *
     * Two waits were conflated into one number:
     *   ① **"Has Amazon come to the foreground at all?"** — nothing is on screen, no human is
     *      reading anything, and a purchase cannot have been confirmed because nothing was
     *      offered to confirm. Being generous here buys the customer NOTHING and costs them
     *      three minutes of a dead screen.
     *   ② **"Is the human still deciding, inside Amazon's UI?"** — must stay generous, for
     *      every reason in [TIMEOUT_MS]'s doc above. Unchanged at three minutes.
     *
     * **They are distinguishable by one observable we were already measuring and not using:
     * whether our own activity still has window focus.** If Amazon had presented anything, we
     * would have lost it. Eight seconds is chosen to be comfortably longer than a foreground
     * handoff on the slowest box we ship to (`.41`, an AFTMM) while staying inside the span a
     * person will sit through without concluding the app is broken.
     *
     * ⇒ ① now answers in ~8 s; ② keeps all three minutes. Nobody waits three minutes for a
     * dialog that was never coming.
     *
     * 🔴 **DISARMED AS A DECIDER, 2026-09-09 (John's call) — the constant and the machinery stay,
     * the branch that ENDED an attempt on it does not.** The premise in ① above is falsified by
     * the window finding: Amazon's activity starts and sits BEHIND our dialog, and "our activity
     * still has focus" is exactly what that looks like, so on the real failure path this leg
     * would report a failure on a purchase that was proceeding. `AmazonIapSeam` now only LOGS
     * the focus reading at this deadline (`PURCHASE_HANDOFF_PROBE`) and never calls
     * [Watch.handoffDeadlineReached].
     *
     * ⚠️ Second, independent doubt about the same observable, unresolved: showing a Dialog takes
     * window focus away from the Activity, so this reading may have been false on every press
     * for a reason unrelated to Amazon — which would make [Decision.NEVER_HANDED_OFF]
     * unreachable rather than wrong. **One device press settles it. Re-arm only after that.**
     */
    const val HANDOFF_TIMEOUT_MS = 8_000L

    enum class Decision {
        /** Amazon called the listener. The real result is whatever it carried. */
        ANSWERED,

        /** Nothing came back before [TIMEOUT_MS], **and Amazon had taken the foreground** — so
         *  a human may have been mid-purchase. NEVER phrased as a decline: the customer may
         *  well have paid, and on this path they may have paid *while we were not looking*. */
        TIMED_OUT,

        /** Amazon never came to the foreground within [HANDOFF_TIMEOUT_MS]. Distinct from
         *  [TIMED_OUT] because we know strictly more here: nothing was ever shown, so nothing
         *  can have been confirmed, so the customer can be told plainly that they were not
         *  charged and invited to retry. Merging the two would throw that certainty away. */
        NEVER_HANDED_OFF,
    }

    /**
     * What to tell the customer on [Decision.TIMED_OUT].
     *
     * 🔴 Deliberately NON-COMMITTAL about whether the purchase happened, because we do not
     * know: Amazon may have taken payment behind a dialog we never saw. It names the recovery
     * that actually works ([AmazonIapSeam.restorePurchases], row 211) instead of leaving the
     * customer to guess, and it promises the automatic path rather than requiring the manual
     * one.
     */
    const val TIMEOUT_MESSAGE: String =
        "We didn't hear back from Amazon. If your purchase went through it will apply " +
            "automatically the next time Dashie starts — or tap \"Restore my purchase\" to " +
            "check now. You have not been charged twice."

    /**
     * What to tell the customer on [Decision.NEVER_HANDED_OFF].
     *
     * **John's wording, chosen by him 2026-09-09 and quoted verbatim** — do not "improve" it.
     *
     * It asks for a retry rather than offering Restore: there is nothing to restore, and
     * pointing at Restore would imply a purchase might exist. It also puts the fault where the
     * measurement puts it — on Amazon — which turned out to be literally correct: this is a
     * defect in Appstore SDK 3.x, not in Dashie (see the class doc).
     *
     * 📌 I had drafted *"Amazon didn't open its purchase screen, so nothing was charged"*,
     * arguing the no-charge claim was safe here because nothing was ever presented to confirm.
     * John chose not to make the claim. He is right that it is the wrong risk to take in the
     * money path: it is an assertion about Amazon's billing state inferred from our own window
     * focus, and "try again later" costs the customer nothing while promising nothing we cannot
     * see. **The hedge is deliberate — do not restore the stronger sentence.**
     */
    const val NEVER_HANDED_OFF_MESSAGE: String =
        "Amazon is unable to process the transaction now, try again later."

    /**
     * One-shot gate over a purchase attempt.
     *
     * 🔴 EXACTLY-ONCE IS THE WHOLE POINT and it is the part a future edit will break: the
     * watchdog and the listener race by construction, and a callback delivered twice is worse
     * than one delivered late — the dialog would apply a stale outcome over a real one, which
     * on this path can mean telling someone their completed purchase failed. Every transition
     * goes through [finish], which is synchronized and idempotent, and both entry points report
     * whether they were the one that won.
     */
    class Watch(private val onDecision: (Decision) -> Unit) {

        private var finished = false
        private var handedOff = false

        val isFinished: Boolean
            @Synchronized get() = finished

        /** Whether Amazon has been observed taking the foreground. */
        val hasHandedOff: Boolean
            @Synchronized get() = handedOff

        /** Amazon answered. @return true if this call is the one that decided the attempt. */
        fun answered(): Boolean = finish(Decision.ANSWERED)

        /** The long watchdog fired. @return true if this call is the one that decided the attempt. */
        fun timedOut(): Boolean = finish(Decision.TIMED_OUT)

        /**
         * Amazon took the foreground — the customer is now inside its UI.
         *
         * 🔴 NOT a finish: it is the switch from "is anything happening" to "is the human done",
         * and it disarms [handoffDeadlineReached] so the full [TIMEOUT_MS] gets to run. Safe to
         * call more than once and safe to call after the attempt has already been decided.
         */
        @Synchronized
        fun handedOff() {
            handedOff = true
        }

        /**
         * The [HANDOFF_TIMEOUT_MS] deadline arrived.
         *
         * 🔴 A NO-OP IF AMAZON GOT THERE FIRST, and that ordering is the whole safety argument:
         * a customer who IS mid-purchase in Amazon's dialog must never be interrupted by this,
         * so it can only decide the attempt while [handedOff] is still false. If Amazon has the
         * foreground the long watchdog owns the attempt from here.
         *
         * @return true if this call is the one that decided the attempt.
         */
        @Synchronized
        fun handoffDeadlineReached(): Boolean {
            if (handedOff) return false
            return finish(Decision.NEVER_HANDED_OFF)
        }

        @Synchronized
        private fun finish(decision: Decision): Boolean {
            if (finished) return false
            finished = true
            onDecision(decision)
            return true
        }
    }
}
