package com.dashieapp.Dashie.halite.billing

import android.app.Activity
import android.util.Log
import kotlinx.coroutines.CoroutineScope

/**
 * AMAZON-ONLY no-op twin of the web/Stripe subscribe QR flow (row 151, 2026-09-04).
 *
 * ## Why this file exists rather than an `if` at the call site
 *
 * Amazon's Monetization policy forbids directing customers to another payment method
 * "including hyperlinks or QR code", and it names the **artifact**. The web flow was
 * ALREADY unreachable on this flavor — [SubscribeUi] routes amazon to the Amazon IAP
 * dialog — and its strings shipped anyway, in the very build Amazon rejected:
 *
 *     "Scan with your phone to subscribe"
 *     "After completing purchase on your phone, tap Check Subscription below."
 *     "No active subscription found. Complete checkout on your phone first."
 *
 * A reachability argument is true of the UI and false of the artifact. So on amazon the
 * implementation — and its two layouts — do not EXIST rather than being unreachable.
 *
 * ⚠️ This is NOT a degraded purchase path. The compliant path is Amazon IAP
 * (`dialog_amazon_subscribe.xml`), which [SubscribeUi] takes before it would ever reach
 * here. Landing in this stub means the ROUTING is wrong, not that a user is being denied
 * a purchase — hence the loud `DROP:` (standing rule 2) rather than a silent return.
 *
 * 🔴 The API must stay identical to the impl. Five flavors compile the impl and only this
 * one compiles the stub, so a signature change here breaks a build nobody is watching.
 */
internal class SubscribeWebQrUi(
    @Suppress("UNUSED_PARAMETER") activity: Activity,
    @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
    @Suppress("UNUSED_PARAMETER") onTriggerSubscriptionSync: (() -> Unit)?,
) {

    private companion object {
        const val TAG = "CCSubscribeWebQr"
    }

    fun show(@Suppress("UNUSED_PARAMETER") onRefresh: () -> Unit) {
        Log.w(
            TAG,
            "DROP: [unexpected] web/Stripe subscribe QR requested on the amazon flavor — " +
                "PurchaseRouting should have sent this to the Amazon IAP dialog before now. " +
                "Nothing shown; the compliant purchase path is AmazonIapSeam.showPurchaseDialog()."
        )
    }
}
