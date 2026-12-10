package com.dashieapp.Dashie.halite.billing

/**
 * REAL side of the subscription-PRICE seam: every dashie-brand flavor EXCEPT amazon.
 *
 * ## Why the price moved out of `SubscriptionStateProvider` (2026-09-10, A s193 — AR s1 F3, ③)
 *
 * F3's first half made the price stop RENDERING on a store-restricted build
 * (`getStatusDisplay(paymentForbidden)`). 🔴 **It did not make the literal ABSENT, and that is a
 * different question with its own history: vc195 was REJECTED on artifact CONTENT while the
 * surfaces it was rejected for were unreachable** (`JS_KOTLIN_CONTRACTS.md` row 119).
 *
 * ⚠️ **MEASURED, not predicted.** `$2.99/month` and `$29.99/year` were confirmed present in a real
 * `assembleAmazonRelease` dex on 2026-09-10. The mechanism is worth keeping because it is the one
 * that defeats the usual "just gate it" instinct: `PLAN_PRICES` was a companion-object `mapOf()`
 * built in `<clinit>` **unconditionally**, and `val price = PLAN_PRICES[…] ?: ""` was read
 * **before** the branch — so the branch decided whether to USE the value, not whether to HAVE it.
 * `paymentForbidden` is a **parameter**, and R8 cannot fold across one. Nothing gave R8 a reason
 * to shrink the map out. **A runtime gate at the call site never removes a literal from a builder.**
 *
 * ⇒ So the price follows the established pattern rather than a new one: the amazon flavor compiles
 * [SubscriptionPlanPrices] from `src/subscribeWebStub/` instead, and the strings are not in the
 * binary to find. Same shape as the credits QR (`creditsImpl`/`creditsStub`) and the subscribe QR
 * (`subscribeWebImpl`/`subscribeWebStub`) — this file joins the split that already existed.
 *
 * 📌 **The `paymentForbidden` parameter STAYS, and the redundancy is deliberate.** This seam is the
 * ARTIFACT half; the parameter is the RENDERING half, and it keeps `getStatusDisplay` pure and
 * testable in both directions on every flavor. Removing either one leaves a real hole: without the
 * seam the literal ships, without the parameter the suppression rule becomes untestable off-amazon.
 *
 * ⚠️ **These are the WEB/STRIPE prices.** The Amazon SKUs are priced HIGHER (`$3.49` / `$34.99`)
 * **on purpose**, to offset Amazon's cut — John, 2026-09-10: *"Amazon is purposefully higher to
 * offset some of their charge."* ⇒ **Do NOT "fix" the difference and do NOT put the Amazon numbers
 * in the stub.** On amazon the price is **ABSENT, not substituted**: the device stores only a plan
 * id, and the real price arrives as SDK product data at purchase time. A second hard-coded pair
 * would be this same defect at a different number.
 *
 * 🔴 Risk inverted, as for every other split here: ONE flavor compiles the stub and FIVE compile
 * this. Build `amazon` after touching the stub, and a non-amazon dashie flavor after touching this.
 */
object SubscriptionPlanPrices {

    private val PLAN_PRICES = mapOf(
        "dashie_monthly" to "\$2.99/month",
        "dashie_annual" to "\$29.99/year",
    )

    /** The displayable price for [planId], or `""` when the plan is unknown. */
    fun priceFor(planId: String?): String = PLAN_PRICES[planId] ?: ""
}
