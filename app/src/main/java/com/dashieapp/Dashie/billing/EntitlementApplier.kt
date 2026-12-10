package com.dashieapp.Dashie.billing

import android.content.Context

/**
 * Row 196 — the ONE place a granted Amazon purchase becomes a subscription-prefs write.
 *
 * ## Why this object exists, and it is not tidiness
 *
 * The write used to live in `SubscribeUi.applyEntitlement`, whose only caller is the purchase
 * DIALOG's completion callback. Measured on `d780e7e7`: `applyEntitlement` had exactly one
 * production caller, `SubscribeUi.kt:124`. Meanwhile `AmazonIapSeam.onPurchaseUpdatesResponse` —
 * the RE-DELIVERY and RESTORE path — did:
 *
 * ```
 * verifyReceipt(receiptId, userId) { result ->
 *     if (result is Granted) notifyFulfillment(receiptId, FULFILLED)
 *     if (mine) noteRestoreResult(result)
 * }
 * ```
 *
 * It told Amazon the purchase was fulfilled, and it told the waiting restore dialog, and it never
 * reached the writer. So a customer who pressed **Restore Purchases** — or whose purchase was
 * re-delivered automatically on app start — was billed, marked FULFILLED with Amazon, flipped to
 * `active` on the server, and left on `ha_only` on the device with the paywall re-presenting.
 *
 * 🔴 **The fix that was already there did not fail; its REACH was wrong.** `325dff2c` wired the
 * write to the button path only. No amount of re-testing that artifact could have shown it, because
 * the artifact was not wrong. That is the failure mode this object closes by construction: the
 * write now hangs off the point every `Granted` passes through, so a new caller cannot forget it.
 *
 * ## Where this lives, and why not in the seam
 *
 * The natural single point is `AmazonIapSeam.verifyReceipt` — every path (`verifyThenFulfil` for the
 * dialog, `onPurchaseUpdatesResponse` for re-delivery and restore) funnels through it, and it holds
 * an application `Context`. But the seam is in the `amazonIapImpl` source set, which needs the
 * Amazon Appstore SDK on the test classpath, so **nothing in it is JVM-testable.**
 *
 * So the DECISION lives here, in `main`, where a unit test can drive it, and the seam contributes
 * only a single call. That split is deliberate: the part that can be wrong is testable, and the part
 * that is not testable is one line a reviewer can see. Putting the whole thing in the seam would
 * have traded a real fix for the loss of the rule-9 legs that prove it.
 *
 * ⚠️ **Do not add a second writer.** `SubscriptionPreferences.importFromJson` is the only writer of
 * these prefs; this object and `JsBridgeSubscriptionDelegate.syncSubscriptionState` are its only two
 * production callers. A third copy is the hand-mirror that caused row 196 in the first place.
 */
object EntitlementApplier {

    private const val TAG = "EntitlementApplier"

    /**
     * Write the server's entitlement payload, or say loudly why not.
     *
     * The payload travels VERBATIM — [SubscriptionPreferences.importFromJson] reads only the keys it
     * knows and ignores the rest, so handing the whole body through keeps the SERVER's shape as the
     * only shape. The moment this parsed a subset, that subset would be a second definition of the
     * contract living on the client.
     *
     * Three outcomes, three distinct loud lines, because two of them look identical from outside the
     * device — the customer pays and nothing changes.
     */
    @JvmStatic
    fun apply(context: Context, entitlementJson: String?) {
        if (entitlementJson.isNullOrBlank()) {
            // Standing rule 2. This is the OLD-SERVER path (prod before row 126's deploy), and it
            // is the one state that looks exactly like the original bug from the outside. Saying so
            // here is the difference between "not deployed yet" and "still broken".
            android.util.Log.w(
                TAG,
                "DROP: purchase granted but the verify response carried NO entitlement payload — " +
                    "subscription prefs NOT updated, so this device keeps its old status. This is " +
                    "an OLD SERVER (row 126's prod deploy), not a failed purchase (row 196)",
            )
            return
        }
        try {
            com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences(context)
                .importFromJson(entitlementJson)
            android.util.Log.i(TAG, "Row 196: subscription prefs updated from the purchase response")
        } catch (e: Exception) {
            // A malformed payload is a DIFFERENT failure from an absent one and must not be
            // reported as the old-server case — that would send the next debugger to the deploy.
            android.util.Log.w(
                TAG,
                "DROP: entitlement payload present but unparseable (${e.javaClass.simpleName}: " +
                    "${e.message}) — subscription prefs NOT updated (row 196)",
            )
        }
    }

    /**
     * Wrap a verify callback so **every** granted result writes the entitlement before the caller's
     * own handling runs.
     *
     * This is the seam's entry point, and it is a pure function returning a lambda **precisely so
     * that it is testable from the JVM** while the seam that calls it is not. A rule-9 leg can hand
     * this a `Granted` and assert the prefs moved; the seam then contributes one call site.
     *
     * **Ordering is deliberate: the write happens BEFORE `then`.** On the re-delivery path `then`
     * calls `notifyFulfillment`, which tells Amazon to stop re-delivering this receipt. Writing
     * first means we never surrender the only remaining chance to learn about a purchase we failed
     * to record. Non-`Granted` results pass straight through untouched.
     */
    @JvmStatic
    fun writingEntitlement(
        context: Context,
        then: (AmazonIapResult) -> Unit,
    ): (AmazonIapResult) -> Unit = { result ->
        if (result is AmazonIapResult.Granted) {
            apply(context, result.entitlementJson)
        }
        then(result)
    }
}
