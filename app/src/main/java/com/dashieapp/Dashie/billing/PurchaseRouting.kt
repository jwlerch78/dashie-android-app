package com.dashieapp.Dashie.billing

/**
 * Where a SUBSCRIPTION purchase goes on this build. One answer, one place.
 *
 * WHY THIS EXISTS (2026-09-03, N s5). The question "does this flavor buy through Amazon or
 * through the web?" was being answered independently at every purchase surface with its own
 * `BuildConfig.FLAVOR == "amazon"` literal. That is the hand-mirror the seam rule forbids, and
 * it failed exactly the way hand-mirrors fail: during the scrubbing rounds each site was
 * *separately* closed, and when IAP was adopted they had to be *separately* re-opened — so
 * they weren't. Four instances, found one at a time in a single session:
 *
 *   1. the Settings Subscribe row, deleted from the schema on amazon
 *   2. the Dashie Plan section around it, gated `Condition.Never` on amazon
 *   3. `ControlCenterOverlay.openPurchaseSubscriptionFlow()`, an early-return no-op — the
 *      keystone, because the trial-expired overlay AND the Settings row both funnel through
 *      it by broadcast, so both were inert however correct they looked
 *   4. the Control Center trial promo button, hidden on amazon
 *
 * Every one compiled, and three of them had a comment asserting the behaviour they did not
 * have. A surface asking THIS object cannot be left behind by the next policy change.
 *
 * 🔴 Scope: the FLAVOR axis only. The HA/kiosk-mode axis stays in `HaEditionGate.blockPaywall`
 * because that one shows UI as a side effect, and folding a side-effecting check into a pure
 * routing answer is how a predicate becomes untestable.
 */
object PurchaseRouting {

    enum class PurchaseRoute {
        /** In-app Amazon IAP dialog. */
        IAP,
        /** The web checkout (QR / mobile handoff). */
        WEB,
        /** This edition has no accounts and nothing to sell. */
        NOT_APPLICABLE,
    }

    /**
     * @param flavor `BuildConfig.FLAVOR`.
     *
     * Chickadee is tested FIRST and deliberately: `chickadeeAmazon` contains "amazon" but is
     * the account-free edition, so it sells nothing and must never be routed to a purchase
     * flow. Ordering these the other way round would hand an Amazon purchase dialog to an
     * edition with no account to attach it to.
     */
    fun routeFor(flavor: String): PurchaseRoute = when {
        flavor.startsWith("chickadee") -> PurchaseRoute.NOT_APPLICABLE
        flavor == "amazon" -> PurchaseRoute.IAP
        else -> PurchaseRoute.WEB
    }

    /** True when this build can take a subscription payment at all. */
    fun canPurchase(flavor: String): Boolean = routeFor(flavor) != PurchaseRoute.NOT_APPLICABLE

    @JvmStatic
    fun current(): PurchaseRoute = routeFor(com.dashieapp.Dashie.BuildConfig.FLAVOR)
}
