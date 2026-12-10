package com.dashieapp.Dashie.controlcenter

import android.content.Context
import com.dashieapp.Dashie.halite.billing.SubscriptionPlanPrices
import com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences
import com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences

/**
 * Provides subscription state and feature access checks for the native UI.
 *
 * Used by ControlCenterStateProvider to determine whether gated features
 * (Calendar, Locations, Chores & Rewards) should show subscription-aware
 * subtext and upsell prompts.
 *
 * Reads from SubscriptionPreferences (SharedPreferences cache populated
 * by the WebView JS layer on app load).
 */
class SubscriptionStateProvider(context: Context) {

    private val subPrefs = SubscriptionPreferences(context)
    private val visibility = FeatureVisibilityPreferences(context)

    companion object {
        /**
         * Plan NAMES — a fact about the account. Shown on every build, including store-restricted
         * ones: this is how a user recognises the subscription they already pay for, and naming it
         * induces no purchase.
         */
        private val PLAN_NAMES = mapOf(
            "dashie_monthly" to "Monthly",
            "dashie_annual" to "Annual",
        )

        // 📌 PLAN_PRICES USED TO LIVE HERE. It moved to `halite/billing/SubscriptionPlanPrices`
        // on 2026-09-10 (A s193, AR s1 F3 ③) — a source-set seam, real in `src/subscribeWebImpl`
        // and empty in `src/subscribeWebStub`, so the amazon artifact does not CONTAIN the price
        // rather than merely not showing it. Do not bring a price map back into this file: it
        // compiles into the amazon flavor (`src/dashie` is on every non-chickadee flavor), which
        // is exactly how the literals reached the dex the first time. See that file's header.

        // 📌 GATED_FEATURES / UNGATED_FEATURES USED TO LIVE HERE — a hand list (calendar, locations, chores =
        // paid) that ignored the `feature_access` rows, so the first time a row moved (calendar went free, then
        // chores/rewards/gps on staging) this card disagreed with every other surface. Deleted 2026-10-04 (CL,
        // tier flexibility item 4): which features the PLAN blocks now comes from the webapp's own decision over
        // the live rows (row 180, `FeatureVisibilityPreferences.planBlocked` / `planPaid`). Do not bring a list
        // back: moving a feature between plans must stay a row change, not an APK.

        /**
         * Control Center card id → `feature_access` id, where they differ. The card says "locations"; the row is
         * "gps". Every other card uses its feature id as is.
         */
        private val CARD_TO_FEATURE = mapOf("locations" to "gps")

        /**
         * ⚠️ TEMPORARY — voice is excluded from the plan answer until John rules (O, 2026-10-04: four statements
         * disagree — the row says core/beta, this card always showed voice, the 1.1 line makes voice free, and
         * John said "it's a Plus feature"). Until then the card keeps today's behaviour: always available.
         * Delete this set when the ruling lands and the row says what John wants.
         */
        private val PENDING_RULING = setOf("ai_voice")

        /** Trial warning threshold — show "X days left" when fewer than this many days remain */
        const val TRIAL_WARNING_DAYS = 5
    }

    // ── Public API ──────────────────────────────────────────────────

    /**
     * Whether the household's PLAN allows this feature (row 180): false only when the webapp, deciding over
     * the live `feature_access` rows, reported it plan-blocked. A trial-expired account has tier `basic`, so
     * its paid features arrive here blocked. Never synced yet ⇒ nothing blocked (fail open; the dashboard's
     * own trial gate still applies). Rollout (alpha/beta) is NOT this question — that is `isHidden`.
     */
    fun hasFeatureAccess(featureId: String): Boolean {
        if (featureId in PENDING_RULING) return true
        return featureFor(featureId) !in visibility.planBlocked
    }

    /**
     * Get subscription-aware subtext for a feature card in the control center.
     *
     * "Requires subscription" when the plan blocks the feature; a trial countdown on a PAID feature while the
     * trial is nearly over; otherwise null.
     */
    fun getFeatureSubtext(featureId: String): String? {
        if (featureId in PENDING_RULING) return null
        if (!hasFeatureAccess(featureId)) return "Requires subscription"
        if (!isTrialWarning(featureId)) return null
        val days = subPrefs.daysRemaining
        val label = if (subPrefs.trialReason == "voice_license_purchase") "Voice bonus" else "Trial"
        return "$label: $days day${if (days != 1) "s" else ""} left"
    }

    /**
     * Whether the subtext indicates a warning state (trial expiring soon).
     * Used for styling the subtext in orange vs gray.
     */
    fun isTrialWarning(featureId: String): Boolean {
        if (featureId in PENDING_RULING) return false
        if (featureFor(featureId) !in visibility.planPaid) return false
        if (!hasFeatureAccess(featureId)) return false
        return subPrefs.subscriptionStatus == SubscriptionPreferences.STATUS_TRIALING &&
            subPrefs.daysRemaining in 0..TRIAL_WARNING_DAYS
    }

    private fun featureFor(cardId: String): String = CARD_TO_FEATURE[cardId] ?: cardId

    // ── Status display helpers ──────────────────────────────────────


    /**
     * Human-readable subscription status for the Account page.
     *
     * @param paymentForbidden true when this build's store forbids an out-of-band purchase
     *   inducement — see `billing/StorePaymentPolicy.forbidsExternalPayment()`.
     *
     * 🔴 **PASSED IN, NOT READ FROM `BuildConfig` INSIDE — and there is NO DEFAULT VALUE.**
     * Passing it keeps this function pure and testable **in both directions**, mirroring the JS
     * half's shape (`subscriptionView(state, { paymentForbidden })`) rather than inventing a
     * second one — standing rule 1 applied across runtimes (`JS_KOTLIN_CONTRACTS.md` row 119).
     * ⚠️ **The absent default is deliberate and is stricter than the JS half**, which defaults to
     * `false`. JS has no compiler to enforce the decision; Kotlin does. With no default, a new
     * call site **cannot silently inherit "payment allowed"** — it fails to compile until someone
     * decides. That converts a fail-open default into a fail-closed one at zero runtime cost.
     *
     * 🔴 **COPY IS SPLIT AT AUTHORSHIP INTO FACT AND INDUCEMENT** (U's shape, F1):
     * a status is a fact about the account and is safe on every build; a PRICE is an inducement
     * to buy and is emitted only where payment is allowed. The gate therefore suppresses a
     * **category**, not a list of strings — the alternative, a `paymentForbidden` check inside
     * each of the eight branches, is eight places re-deciding one policy question.
     */
    fun getStatusDisplay(paymentForbidden: Boolean): String {
        return when (subPrefs.subscriptionStatus) {
            SubscriptionPreferences.STATUS_TRIALING -> {
                val days = subPrefs.daysRemaining
                if (days >= 0) "Trial — $days day${if (days != 1) "s" else ""} remaining"
                else "Trial"
            }
            SubscriptionPreferences.STATUS_TRIAL_EXPIRED -> "Trial Ended — Subscribe to continue"
            SubscriptionPreferences.STATUS_ACTIVE -> {
                // ⚠️ The empty fallback here is DELIBERATELY LEFT ALONE, unlike getPlanDisplay()'s.
                // "Active" loses detail but does not contradict the status, so it is already
                // correct under the rule above. The device stores only a plan ID — no price, no
                // label (SubscriptionPreferences has no price field) — so any number printed for
                // an unknown plan would be INVENTED. The Amazon price is not held in any
                // Dashie-side store at all; it lives in the Amazon Developer Console and reaches
                // the app only as SDK product data at purchase time. Resolving it properly is P1
                // (a server-resolved label on the payload), not a third hardcoded pair.
                // 🔴 NAME AND PRICE ARE SEPARATE, and the split is the whole fix. They used to be
                // ONE literal ("$2.99/month"), which is why the price could not be suppressed
                // without also losing the name. The NAME stays on every build — it is how a user
                // recognises the subscription they already pay for, and it induces nothing. Only
                // the PRICE is conditional.
                val name = PLAN_NAMES[subPrefs.subscriptionPlan] ?: ""
                // 🔴 THE PRICE NOW COMES FROM A SOURCE-SET SEAM, NOT A MAP IN THIS FILE, and the
                // reason is the half of F3 the `paymentForbidden` gate below CANNOT do: a runtime
                // gate at the call site stops the price RENDERING, it never removes the literal
                // from the BUILDER. Measured in a real assembleAmazonRelease dex on 2026-09-10 —
                // both prices present, because this map was built in <clinit> unconditionally and
                // read before the branch. On amazon, SubscriptionPlanPrices comes from
                // src/subscribeWebStub and returns "". Both halves stay: this one makes the
                // literal absent, the parameter makes the rule testable in both directions.
                val price = SubscriptionPlanPrices.priceFor(subPrefs.subscriptionPlan)
                val plan = when {
                    // Payment allowed: the rendered string is UNCHANGED from before this fix, so
                    // no existing behaviour moves on Play/sideload/local. Only the amazon path is
                    // new. (The JS half renders "Monthly · $2.99" here; the formats differ because
                    // they are different surfaces. The CONTRACT is the status→copy mapping and the
                    // suppression rule — NOT byte-identical strings. See row 119.)
                    price.isNotEmpty() && !paymentForbidden -> price
                    // Suppressed, or a plan we hold no price for: the NAME is a fact and survives.
                    name.isNotEmpty() -> name
                    // No name either — an unknown/absent plan id. "Active" alone loses detail but
                    // does not contradict the status, which is the rule this file already follows.
                    else -> ""
                }
                if (plan.isNotEmpty()) "Active — $plan" else "Active"
            }
            SubscriptionPreferences.STATUS_PAST_DUE -> "Payment issue — update payment method"
            SubscriptionPreferences.STATUS_CANCELED -> "Canceled"
            SubscriptionPreferences.STATUS_COMPLIMENTARY -> "Complimentary Access"
            // 2026-10-03: the free family app, before any dashboard trial. A plan, not a problem —
            // must not read "Not subscribed". Mirrors the JS Account page (subscription-view.js).
            SubscriptionPreferences.STATUS_FREE -> "Free"
            else -> "Not subscribed"
        }
    }

    /**
     * Human-readable plan name.
     *
     * 🔴 **A plan label may lose DETAIL; it must never CONTRADICT the status.**
     * `subscription_status` is the authority on *whether* the customer is paying; this string is
     * detail about *what*. The previous `else -> "None"` inverted that — it let a display fallback
     * overrule the authoritative field, and did it **silently**, so a paying customer and a
     * non-customer rendered IDENTICALLY. John read "Plan: None" on an account that had just been
     * charged, minutes after a purchase walk that was green on every machine-checkable observable.
     *
     * The unknown case is not an edge case here: on the Amazon line the stored plan is the RVS
     * **termSku** — Amazon's string (`DashieCoreAmazon_term` observed), matching neither
     * `SKU_MONTHLY` nor `SKU_ANNUAL` — so a client-side map cannot be complete by construction.
     * That is why the FALLBACK matters more than the key list, and why adding a third hardcoded
     * pair would have been the same defect with one more key.
     *
     * ⚠️ `"null"` is checked as a value, not a typo. `importFromJson` reads through `org.json`'s
     * `optString`, which turns a JSON `null` into the four characters `n-u-l-l`, and
     * `buildCancelPatch` sends `subscription_plan: null` on cancellation. Without that check a
     * CANCELLED customer would be told they still have a subscription — the same contradiction,
     * pointing the other way. See `SubscriptionPlanDisplayTest` case ⑤.
     */
    fun getPlanDisplay(): String {
        val plan = subPrefs.subscriptionPlan
        return when {
            plan == "dashie_monthly" -> "Dashie Monthly"
            plan == "dashie_annual" -> "Dashie Annual"
            // A trial has no paid plan, so it would otherwise fall into "None" below — true, but
            // needlessly bleak for someone mid-trial. This case was NOT invented here: it is
            // carried over verbatim from ConnectionSettingsWiring's second copy of this map,
            // which is the one the Account page was actually rendering until 2026-09-08. It is
            // preserved so that folding that copy into this function cannot smuggle in a
            // regression under cover of a bug fix.
            (plan.isBlank() || plan == "null") &&
                subPrefs.subscriptionStatus == SubscriptionPreferences.STATUS_TRIALING -> "Free Trial"
            // Genuinely no plan on record — "None" is the CORRECT answer, and must survive.
            plan.isBlank() || plan == "null" -> "None"
            // A plan we hold an id for but no label. Detail lost, status intact.
            else -> "Dashie subscription"
        }
    }
}
