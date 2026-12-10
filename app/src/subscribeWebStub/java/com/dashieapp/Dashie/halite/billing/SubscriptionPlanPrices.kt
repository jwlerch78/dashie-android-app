package com.dashieapp.Dashie.halite.billing

/**
 * NO-OP side of the subscription-PRICE seam: the `amazon` flavor only.
 *
 * There is no price here, and there is deliberately no *substitute* price either. See the header
 * on `src/subscribeWebImpl/.../SubscriptionPlanPrices.kt` for the whole reasoning; the short form:
 *
 *  - The web/Stripe price is an out-of-band purchase INDUCEMENT for a product Amazon requires be
 *    sold through IAP, and Amazon's Monetization policy names the ARTIFACT. Gating the call site
 *    made it stop rendering; only removing the source set makes it stop EXISTING. Measured on a
 *    real `assembleAmazonRelease` dex, 2026-09-10: with the map in `SubscriptionStateProvider`,
 *    `$2.99/month` and `$29.99/year` were present.
 *  - The Amazon SKU price is **higher on purpose** (`$3.49` / `$34.99`, John's word: to offset
 *    Amazon's cut). ⚠️ **Do not be tempted to "fix" this stub by putting those numbers in it.**
 *    The device stores only a plan id; the authoritative Amazon price arrives as SDK product data
 *    at purchase time, so a hard-coded pair here would be the same defect at a different number —
 *    and it would be wrong the day either price changes.
 *
 * ⚠️ **NO `DROP:` LOG HERE, and that is the one place this file departs from the convention** (the
 * credits and subscribe-QR stubs both log one). Those stubs are reached only by a routing defect;
 * this one is on the NORMAL path — `getStatusDisplay` asks for a price on every Account render, on
 * every amazon device. A `DROP:` line here would fire constantly and teach people that `DROP:`
 * lines are noise, which is exactly what standing rule 2 depends on not happening.
 */
object SubscriptionPlanPrices {

    /** Always `""` on this flavor: the price is ABSENT, not substituted. */
    fun priceFor(planId: String?): String = ""
}
