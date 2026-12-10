package com.dashieapp.Dashie.halite.billing

import android.app.Activity
import kotlinx.coroutines.CoroutineScope

/**
 * Decides WHICH purchase route a "Subscribe" press takes, and delegates. It renders
 * nothing itself.
 *
 * ## The split (row 151, 2026-09-04)
 *
 * This class used to be the router AND the web/Stripe QR dialog. The QR half now lives in
 * [SubscribeWebQrUi], which is a **source set**: the real implementation on every
 * dashie-brand flavor except `amazon`, and a loud no-op stub on `amazon`.
 *
 * 🔴 **Why moving it was necessary when a gate was not.** The amazon early return below is
 * genuine — that flavor has never reached the QR dialog — and the rejected artifact still
 * carried *"Scan with your phone to subscribe"*, *"After completing purchase on your phone,
 * tap Check Subscription below."* and *"No active subscription found. Complete checkout on
 * your phone first."* inside it. Amazon's Monetization policy names the ARTIFACT, so a
 * runtime-unreachable string is still a violation. **Gating describes doors; a scanner
 * walks the building.**
 *
 * ⚠️ And the reason THIS guard cannot do what `BuildConfig.FLAVOR` guards do elsewhere in
 * the codebase: [PurchaseRouting.current] is a **runtime call**, so R8 cannot fold it and
 * cannot drop the branch's literals. `BuildConfig.FLAVOR == "amazon"` is a compile-time
 * constant and does (measured, both directions). Two guards that read identically in source
 * have opposite artifact outcomes — which is why the compliance question is settled by
 * source sets and an artifact scanner, not by reading call sites.
 *
 * Every subscribe entry point funnels here (the trial-expired dialog and the countdown chip
 * both broadcast `ACTION_DASHIE_TRIAL_EXPIRED_SUBSCRIBE`, which MainBroadcastManager routes
 * into this method), so wiring this ONE place gives the whole app the compliant flow rather
 * than three parallel hooks to drift.
 */
internal class SubscribeUi(
    private val activity: Activity,
    private val scope: CoroutineScope,
    private val onTriggerSubscriptionSync: (() -> Unit)?,
) {

    private companion object {
        const val TAG = "CCSubscribeUi"
    }

    fun showPurchaseSubscriptionFlow(onRefresh: () -> Unit) {
        // 🔴 AMAZON: this used to be a no-op, and the no-op is what got the build
        // REJECTED on 2026-08-31. Amazon's Monetization policy has two clauses and only
        // the first (no external payment surface) was ever satisfied; the second forbids
        // charging for in-app content WITHOUT Amazon IAP, so an app that simply refuses
        // to sell while requiring a subscription bought elsewhere does not comply. The
        // compliant path is Amazon's own purchase flow.
        if (com.dashieapp.Dashie.billing.PurchaseRouting.current() ==
            com.dashieapp.Dashie.billing.PurchaseRouting.PurchaseRoute.IAP) {
            android.util.Log.i(TAG, "Amazon flavor — opening the Amazon IAP purchase flow")
            com.dashieapp.Dashie.billing.AmazonIapSeam.showPurchaseDialog(activity) { result ->
                applyPurchaseResult(result, onRefresh)
            }
            return
        }

        // Web/Stripe route. On amazon this is the stub and logs a DROP: — reaching it there
        // would mean the routing above is wrong, which is worth hearing about loudly.
        SubscribeWebQrUi(activity, scope, onTriggerSubscriptionSync).show(onRefresh)
    }

    /**
     * Everything that must happen when the Amazon purchase flow comes back.
     *
     * ## ROW 196 (2026-09-06) — write the entitlement BEFORE refreshing
     *
     * `onRefresh()` alone was the bug N measured: the server row flipped to `active` and the
     * device still read `ha_only` — immediately, after 20 s, and across restarts — so
     * re-invoking subscribe presented the full purchase dialog to an account that had just
     * paid. Structural, not timing: `importFromJson` is the ONLY writer of these prefs and its
     * only other caller is the JS bridge, which does not exist in the APK-served kiosk shell an
     * HA-only customer lands in after signing in (measured — the four kiosk bundles contain
     * zero references to `syncSubscriptionState`). On that device this is the only code path
     * that can ever update them.
     *
     * ## ROW 217 (2026-09-07) — and then TELL THE WEB LAYER, which nothing did
     *
     * 🔴 Observed by John on the tablet minutes after row 211's restore was proven working: the
     * restore granted, the native prefs flipped `ha_only → active`, the server agreed — **and
     * the dashboard went on rendering HA-only mode with Control Center unreachable.** He pressed
     * Subscribe and Restore again and landed back on the same screen. A fix that works
     * invisibly is indistinguishable from one that does not work, and this sat on the happy
     * path of the button we had just proven.
     *
     * The cause is that a full-mode device has TWO halves and only one was told. `onRefresh` is
     * `ControlCenterOverlay.refreshContent()` — it redraws the NATIVE overlay and does nothing
     * to the web app, which in full mode is what renders the dashboard. The web app had
     * computed `ha_only` at boot from its own `check-subscription` call and had no reason to
     * look again.
     *
     * 📌 **The mechanism was already plumbed to one line from here, and was dead.**
     * [onTriggerSubscriptionSync] is `evaluateJavascript("window.dashieSyncSubscription()")` —
     * exactly "web, go re-check and re-render". It is a constructor parameter of this class,
     * carried the whole way down, and its ONLY consumer was `SubscribeWebQrUi`'s "Check
     * Subscription" button — **which on the amazon flavor is the STUB, whose signature reads
     * `@Suppress("UNUSED_PARAMETER") onTriggerSubscriptionSync`.** So on the one flavor that
     * can grant an entitlement natively, the one mechanism that refreshes the web layer was
     * plumbed, passed and never invoked. A `@Suppress("UNUSED_PARAMETER")` on a flavor stub is
     * a marker for "this capability is silently absent here", and nobody is looking for it.
     *
     * **Ordering is deliberate: native first.** The native write has already succeeded by the
     * time we reach out to the WebView, so an absent, dead or slow WebView cannot cost us the
     * entitlement; and both writes resolve to the same server truth, so doing both is
     * idempotent rather than a race.
     *
     * **No `post` needed, and that is worth saying because the next reader will wonder:**
     * `AmazonIapPurchaseDialog.finish()` delivers every result inside `activity.runOnUiThread`,
     * which is precisely the thread `evaluateJavascript` must be called from.
     *
     * `internal` rather than private because the purchase itself needs the Appstore SDK and a real
     * receipt, which no unit test can produce, so the rule-9 legs have to be able to drive the
     * decision that runs afterwards.
     *
     * ⚠️ **The row-196 write moved OUT of this class on 2026-09-08** and now hangs off
     * `AmazonIapSeam.verifyReceipt` via `EntitlementApplier`, so it covers re-delivery and restore
     * as well as this path. What remains here is the UI half: refresh the native overlay, then tell
     * the web layer.
     */
    internal fun applyPurchaseResult(
        result: com.dashieapp.Dashie.billing.AmazonIapResult,
        onRefresh: () -> Unit,
    ) {
        if (result !is com.dashieapp.Dashie.billing.AmazonIapResult.Granted) return
        // 🔴 ROW 196 (2026-09-08): the entitlement write is NO LONGER DONE HERE, and this comment
        // exists so nobody adds it back. `AmazonIapSeam.verifyReceipt` now wraps every verify
        // callback in `EntitlementApplier.writingEntitlement`, so the prefs are already written by
        // the time this runs — on THIS path and on the re-delivery/restore path, which this one
        // never covered. Writing again here would be a second writer of the same prefs: harmless
        // today because the payload is identical, and exactly the hand-mirror that caused row 196.
        onRefresh()
        // ROW 217. Without this the native half knows and the web half does not.
        onTriggerSubscriptionSync?.invoke()
    }
}
