package com.dashieapp.Dashie.billing

import android.app.Activity

/**
 * NO-OP side of the Amazon-IAP seam: every flavor except `amazon`.
 *
 * The Appstore SDK is an `amazonImplementation` dependency and is genuinely absent here,
 * so this file must not reference it even transitively. Callers in src/dashie ask
 * `isSupported()` first; everything else answers `Unsupported` LOUDLY rather than
 * silently doing nothing — a purchase path that quietly no-ops is the "silent drop"
 * standing rule 2 exists to prevent, and on these flavors the correct behaviour is the
 * existing Stripe/web path, not silence.
 */
object AmazonIapSeam {
    private const val TAG = "AmazonIapSeam"

    fun isSupported(): Boolean = false

    fun start(activity: Activity, jwtProvider: () -> String) { /* nothing to start */ }

    fun stop() { /* nothing to stop */ }

    fun loadProducts(skus: Set<String>, onResult: (Map<String, AmazonIapProduct>) -> Unit) {
        android.util.Log.w(TAG, "DROP: loadProducts on a non-amazon flavor — no Appstore SDK here")
        onResult(emptyMap())
    }

    /** Row 211: the callback is not optional on this side either. A stub that logs and says
     *  nothing back leaves the caller's spinner running — the exact defect, reproduced on a
     *  flavor where nobody would think to look for it. */
    fun restorePurchases(onResult: (AmazonIapResult) -> Unit) {
        android.util.Log.w(TAG, "DROP: restorePurchases on a non-amazon flavor")
        onResult(AmazonIapResult.Unsupported)
    }

    fun showPurchaseDialog(activity: Activity, onFinished: (AmazonIapResult) -> Unit) {
        android.util.Log.w(TAG, "DROP: showPurchaseDialog on a non-amazon flavor — use the web subscribe path")
        onFinished(AmazonIapResult.Unsupported)
    }

    fun launchPurchase(activity: Activity, sku: String, onResult: (AmazonIapResult) -> Unit) {
        android.util.Log.w(TAG, "DROP: launchPurchase on a non-amazon flavor — use the web subscribe path")
        onResult(AmazonIapResult.Unsupported)
    }
}
