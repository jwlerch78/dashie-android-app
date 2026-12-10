package com.dashieapp.Dashie.halite.billing

import android.app.Activity
import com.dashieapp.Dashie.billing.AmazonIapResult
import com.dashieapp.Dashie.billing.EntitlementApplier
import com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 196 — **a customer who has just paid must not be shown the purchase dialog again.**
 *
 * ## What N measured on the tablet
 *
 * The Amazon purchase chain worked end to end — the receipt verified, the staging row flipped
 * `ha_only` → `active`, plan `DashieCoreAmazon_term`. And the DEVICE's
 * `dashie_subscription_prefs.xml` still read `subscription_status=ha_only`, `plan=""` —
 * immediately, after 20 s, after a force-stop restart, and even after an **automatic re-grant** on
 * process start. Re-invoking subscribe presented the full purchase dialog to an account that had
 * just been charged.
 *
 * ## Why it is structural, not a refresh gap
 *
 * `SubscriptionPreferences.importFromJson` is the **only** writer of those prefs, and its only
 * other caller is `JsBridgeSubscriptionDelegate.syncSubscriptionState` — the JS bridge. On an
 * HA-only device the shell is served from the APK, and the four kiosk bundles contain **zero**
 * references to `syncSubscriptionState` (measured, with a positive control). So on that device
 * there is no JS sync to be late: the writer is simply unreachable, and `onRefresh()` re-reads the
 * same stale prefs forever. The `Granted` handler is the only path that can ever update them.
 *
 * ## What is asserted, and what deliberately is not
 *
 * The purchase itself needs the Appstore SDK and a real receipt, which no unit test can produce —
 * that half is rule 3 (N's device walk). What IS testable is the only part that can be wrong here:
 * **that a granted purchase reaches the writer**, that an absent payload is refused loudly instead
 * of half-writing, and that the two failure modes are distinguishable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GrantedEntitlementAppliedTest {

    private lateinit var activity: Activity
    private lateinit var subs: SubscriptionPreferences
    private lateinit var ui: SubscribeUi

    /** The shape `amazon-iap-verify` returns after row 196 — the whole body, passed verbatim. */
    private val VERIFY_RESPONSE = """
        {"granted":true,"renewal_at":"2026-10-06T21:19:43+00:00",
         "subscription_status":"active","tier":"core",
         "tier_started_at":"2026-09-06T21:19:43+00:00",
         "tier_expires_at":"2026-10-06T21:19:43+00:00",
         "trial_reason":null,"subscription_plan":"DashieCoreAmazon_term",
         "stripe_customer_id":null,"has_voice_license":false,
         "deletion_scheduled_at":null}
    """.trimIndent()

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        subs = SubscriptionPreferences(activity)
        // The device's state before the purchase, exactly as N read it off the tablet.
        subs.importFromJson("""{"subscription_status":"ha_only","subscription_plan":""}""")
        ui = SubscribeUi(activity, CoroutineScope(Dispatchers.Unconfined), null)
    }

    @Test fun `a granted purchase updates the subscription prefs`() {
        // 🔴 THE DEFECT. Before this fix the Granted branch called onRefresh() and nothing else,
        // so the prefs kept their pre-purchase values and the paywall re-evaluated to the same
        // answer — the purchase dialog, shown to someone who had just paid.
        assertEquals("fixture must start from the state N measured", "ha_only", subs.subscriptionStatus)

        EntitlementApplier.apply(activity, VERIFY_RESPONSE)

        assertEquals(
            "THE DEFECT (row 196). The purchase was granted server-side and the device still " +
                "reads its OLD status, so subscribe re-presents the full purchase dialog to an " +
                "account that has just been charged.",
            "active", subs.subscriptionStatus,
        )
        assertEquals("and the plan must arrive too, or the account page still reads empty",
            "DashieCoreAmazon_term", subs.subscriptionPlan)
        assertEquals("tier rides the same payload", "core", subs.tier)
    }

    @Test fun `the ISO expiry from the server survives the round trip`() {
        // Ties row 196 to part 1: this payload carries an ISO string, which is what the server
        // sends. Without the writer's tolerance this silently stored 0 = "no expiry".
        EntitlementApplier.apply(activity, VERIFY_RESPONSE)

        assertEquals("the server's ISO expiry must land as real millis, not the 0 sentinel",
            true, subs.tierExpiresAt > 0L)
    }

    @Test fun `an ABSENT payload leaves the prefs alone rather than half-writing`() {
        // The old-server path (prod before row 126's deploy). It must be a clean no-op: writing
        // a partial or empty state here would corrupt a paying customer's prefs on the one code
        // path that is supposed to protect them.
        EntitlementApplier.apply(activity, null)

        assertEquals("an absent payload must not change anything", "ha_only", subs.subscriptionStatus)
    }

    @Test fun `a MALFORMED payload is also a clean no-op — and is a different failure`() {
        // Distinct from absent on purpose: reporting a parse failure as "old server" would send
        // the next debugger to the deploy instead of to the payload.
        EntitlementApplier.apply(activity, "{not json")

        assertEquals("a malformed payload must not clear the existing state", "ha_only", subs.subscriptionStatus)
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // ROW 217 — the NATIVE half learned and the WEB half was never told.
    //
    // Observed on the tablet 2026-09-07, minutes after row 211's restore was proven working:
    // the restore granted, these prefs flipped `ha_only → active`, the server agreed — and the
    // dashboard went on rendering HA-only mode with Control Center unreachable. Pressing
    // Subscribe and Restore again landed on the same screen. Force-stop + reopen fixed it,
    // which is what identifies it as a refresh gap over sound state rather than a bad write.
    //
    // In full mode the dashboard is the WEB app, and `onRefresh` is the NATIVE Control Center's
    // `refreshContent()`. `onTriggerSubscriptionSync` is the one call that tells the web to
    // re-check — and its only consumer was the web/Stripe button, which on amazon is a stub.
    //
    // Rule 9, RUN 2026-09-07: removing `onTriggerSubscriptionSync?.invoke()` reddens the
    // Granted leg below and NOTHING else — the three non-Granted legs stay green, which is what
    // makes them legs about the guard rather than legs about the line.
    // ─────────────────────────────────────────────────────────────────────────────

    /** Fires on a grant, so the web app re-checks and re-renders instead of staying HA-only. */
    @Test fun `a granted purchase tells the WEB layer to re-check, not just the native one`() {
        var syncs = 0
        var refreshes = 0
        val withSync = SubscribeUi(activity, CoroutineScope(Dispatchers.Unconfined)) { syncs++ }

        withSync.applyPurchaseResult(AmazonIapResult.Granted(null, VERIFY_RESPONSE)) { refreshes++ }

        assertEquals(
            "THE DEFECT (row 217). The native prefs flip and the WEB app is never told, so a " +
                "full-mode dashboard keeps rendering the HA-only shape it computed at boot. The " +
                "customer pressed Restore, it genuinely worked, and nothing on screen changed.",
            1, syncs,
        )
        assertEquals("the native refresh must still happen too", 1, refreshes)
        // ⚠️ DELIBERATELY NOT asserting the prefs here any more. Row 196's write moved to
        // `AmazonIapSeam.verifyReceipt` (via EntitlementApplier) on 2026-09-08 so that RE-DELIVERY
        // and RESTORE are covered too, and this test calls `applyPurchaseResult` DIRECTLY, which in
        // production runs only AFTER the seam has already written. Asserting "active" here would
        // have forced a second writer back into SubscribeUi to keep a test green — the hand-mirror
        // that caused row 196. The write is proven by the `writingEntitlement` legs below.
        assertEquals("the seam owns the write now, so this path alone must not perform one",
            "ha_only", subs.subscriptionStatus)
    }

    /** A dismissed dialog is not a purchase. Refreshing the web on it would be harmless noise;
     *  asserting it does NOT is what keeps the leg above about the GRANT. */
    @Test fun `a canceled purchase triggers no web re-check`() {
        var syncs = 0
        val withSync = SubscribeUi(activity, CoroutineScope(Dispatchers.Unconfined)) { syncs++ }

        withSync.applyPurchaseResult(AmazonIapResult.Canceled) { }

        assertEquals("a dismissed dialog is not a purchase", 0, syncs)
        assertEquals("and nothing may be written", "ha_only", subs.subscriptionStatus)
    }

    /** Refused and Retryable are the two failure shapes the verifier distinguishes; neither is
     *  an entitlement, so neither may move the device's state or the web's. */
    @Test fun `refused and retryable results change nothing on either half`() {
        var syncs = 0
        val withSync = SubscribeUi(activity, CoroutineScope(Dispatchers.Unconfined)) { syncs++ }

        withSync.applyPurchaseResult(AmazonIapResult.Refused("already linked to another account")) { }
        withSync.applyPurchaseResult(AmazonIapResult.Retryable("could not confirm yet")) { }

        assertEquals("neither failure shape is a grant", 0, syncs)
        assertEquals("and neither may write the prefs", "ha_only", subs.subscriptionStatus)
    }

    /**
     * The seam is nullable and one real caller passes null (`GrantedEntitlementAppliedTest`'s own
     * `ui`, and any host without a WebView). A grant must still write the prefs — losing the
     * entitlement because there is no web layer to notify would be a far worse bug than the one
     * row 217 fixes.
     */
    @Test fun `a null sync seam does not cost the customer the entitlement`() {
        var refreshes = 0

        EntitlementApplier.writingEntitlement(activity) {
            ui.applyPurchaseResult(it) { refreshes++ }
        }(AmazonIapResult.Granted(null, VERIFY_RESPONSE))

        assertEquals("the native write must survive an absent web layer", "active", subs.subscriptionStatus)
        assertEquals(1, refreshes)
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // ROW 196, SECOND HALF (2026-09-08) — THE RE-DELIVERY AND RESTORE PATHS NEVER WROTE AT ALL.
    //
    // N drove the full grant headlessly on the Fire tablet (84b018cb5): Amazon returned
    // FULFILLED, the staging row flipped to `active`, and the device prefs still read `ha_only`.
    // The discriminator was an ABSENCE N controlled for — none of the three loud writer lines
    // appeared anywhere in the capture, so the writer had not run at all; this was neither a parse
    // failure nor an old server.
    //
    // Cause, measured on d780e7e7: `applyEntitlement` had exactly ONE production caller,
    // `SubscribeUi.kt:124`, inside the purchase DIALOG's completion callback. The re-delivery block
    // (`AmazonIapSeam.onPurchaseUpdatesResponse`) called
    //     verifyReceipt { if (Granted) notifyFulfillment(FULFILLED); if (mine) noteRestoreResult() }
    // — it told Amazon and it told the restore dialog, and it never reached the writer. So the
    // earlier fix (325dff2c) was CORRECT and its REACH was wrong, which is why re-testing that
    // artifact could never have found it.
    //
    // These legs drive `writingEntitlement`, which is what the seam now wraps every verify callback
    // in. The seam itself is in `amazonIapImpl` and needs the Appstore SDK on the test classpath, so
    // it cannot be unit-tested — the DECISION was put here in `main` precisely so that the part
    // which can be wrong is testable and the seam contributes only a call site.
    // ─────────────────────────────────────────────────────────────────────────────

    /** THE row-196 leg: a re-delivered/restored grant writes the prefs, exactly as a pressed one does. */
    @Test fun `a grant arriving by RE-DELIVERY writes the prefs, not just a pressed purchase`() {
        assertEquals("fixture must start from the state N measured", "ha_only", subs.subscriptionStatus)
        var delivered: AmazonIapResult? = null

        // Exactly what AmazonIapSeam.verifyReceipt now hands to AmazonIapVerifier.verify.
        val callback = EntitlementApplier.writingEntitlement(activity) { delivered = it }
        callback(AmazonIapResult.Granted(null, VERIFY_RESPONSE))

        assertEquals(
            "THE DEFECT (row 196, second half). Amazon says FULFILLED, the server says active, and " +
                "the DEVICE stays ha_only — so a customer who pressed Restore Purchases, or whose " +
                "purchase was re-delivered on app start, is billed and still shown the paywall.",
            "active", subs.subscriptionStatus,
        )
        assertEquals("the plan rides the same payload", "DashieCoreAmazon_term", subs.subscriptionPlan)
        assertEquals("and the caller's own handling must still run — this is where the seam " +
            "calls notifyFulfillment and answers a waiting restore dialog",
            AmazonIapResult.Granted(null, VERIFY_RESPONSE), delivered)
    }

    /**
     * Ordering, and it is not cosmetic: the seam's callback calls `notifyFulfillment`, which tells
     * Amazon to STOP re-delivering this receipt. Writing after that would surrender the only
     * remaining chance to learn about a purchase we failed to record.
     */
    @Test fun `the entitlement is written BEFORE the caller's callback runs`() {
        var statusSeenByCallback: String? = null

        val callback = EntitlementApplier.writingEntitlement(activity) {
            statusSeenByCallback = SubscriptionPreferences(activity).subscriptionStatus
        }
        callback(AmazonIapResult.Granted(null, VERIFY_RESPONSE))

        assertEquals(
            "notifyFulfillment must not be able to run before the prefs are written — after it, " +
                "Amazon stops re-delivering and a lost write is lost for good",
            "active", statusSeenByCallback,
        )
    }

    /** Non-grants pass through untouched. Without this, the leg above could pass by writing on
     *  everything, which would corrupt a paying customer's prefs on a cancelled dialog. */
    @Test fun `a non-grant passes through the wrapper without writing`() {
        var delivered: AmazonIapResult? = null

        val callback = EntitlementApplier.writingEntitlement(activity) { delivered = it }
        callback(AmazonIapResult.Canceled)

        assertEquals("a cancelled dialog must not write", "ha_only", subs.subscriptionStatus)
        assertEquals("but it must still reach the caller", AmazonIapResult.Canceled, delivered)
    }
}
