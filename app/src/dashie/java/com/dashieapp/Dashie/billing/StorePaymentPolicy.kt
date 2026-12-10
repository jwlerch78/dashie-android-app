package com.dashieapp.Dashie.billing

import com.dashieapp.Dashie.BuildConfig

/**
 * Does the store this build ships through forbid sending customers to an outside payment method?
 *
 * 🔴 **THE KOTLIN COUNTERPART OF `js/utils/build-channel.js`'s `forbidsExternalPayment()`, AND IT
 * DELIBERATELY CARRIES THE SAME NAME.** The two runtimes answer the same policy question about the
 * same build, and a household member can read the web answer and the tablet answer minutes apart.
 * Naming them differently is how the two halves drifted in the first place — see
 * `JS_KOTLIN_CONTRACTS.md` row 119.
 *
 * ⚠️ **THE FAILURE MODES ARE OPPOSITE, AND THAT IS THE POINT.** The JS predicate asks
 * `window.DashieNative.getBuildChannel()` — a bridge a browser does not have — so it **fails OPEN**
 * by design, and its own KDoc says so. This one reads `BuildConfig.FLAVOR`, a **compile-time
 * constant**: there is no bridge, no feature-detect and no browser case, so it **cannot** fail open.
 * ⇒ A guard keyed on this is a genuine last line; one keyed on the JS predicate is a second layer.
 * Do not reason about one from the other because they share a name.
 *
 * 📌 **WHY THIS EXISTS RATHER THAN AN EIGHTH INLINE `FLAVOR == "amazon"`.** At the time of writing
 * the repo holds at least seven such comparisons (`EditionSeams`, `AccountBillingSections`,
 * `CloudActivationDialog` ×3, `CreditUrls` ×2, …) with **no shared predicate** — the same policy
 * question re-decided in seven places, which is the hand-mirror shape standing rule 1 exists to
 * stop. This is the share; the existing sites are **deliberately NOT refactored here**, because
 * widening a release-path fix into a seven-site sweep is how the wrong thing ships quickly. They
 * are a follow-up, and this file is where they should converge.
 *
 * ⚠️ **AMENDED 2026-09-10 (A s193, F2):** this used to hold its own `FLAVOR == "amazon"` literal,
 * which made it the eighth copy rather than the share. It now delegates to
 * [PurchaseRouting.routeFor], the FLAVOR-axis convergence point that already existed in `main`
 * (this file is in the `dashie` source set, so `main` code cannot call it — F2's navigation guard
 * lives in `main` and needed the same answer). **Behaviour is unchanged for every real flavour**,
 * including `chickadeeAmazon`: it contains "amazon", so the old literal said `false`, and
 * `routeFor` says NOT_APPLICABLE — also `false` — because that edition has no account and sells
 * nothing. Same answer, one decision site instead of two.
 *
 * 🔴 **THE GROUND IS POLICY, NOT ACCURACY — and the difference matters to anyone extending this.**
 * Dashie's web/Stripe price is `$2.99` / `$29.99`; the Amazon price is `$3.49` / `$34.99`.
 * ⚠️ **THAT DISCREPANCY IS DELIBERATE AND CORRECT** (John, 2026-09-10: *"Amazon is purposefully
 * higher to offset some of their charge"*). Each number is right for its own channel. So the
 * reason to suppress the Stripe price on an Amazon build is that it is an **out-of-band purchase
 * inducement**, which Amazon's Monetization policy forbids — **not** that it is inaccurate.
 *
 * 📌 Recorded because the opposite reading is the tempting one and it was briefly believed here:
 * a per-channel price difference **looks exactly like drift**, and a gate written to "fix" it by
 * asserting the two agree would be red for a correct reason — and a permanently-red gate is one
 * people switch off. **Compare the suppression RULE, never the price VALUES.**
 */
fun forbidsExternalPayment(): Boolean =
    PurchaseRouting.routeFor(BuildConfig.FLAVOR) == PurchaseRouting.PurchaseRoute.IAP
