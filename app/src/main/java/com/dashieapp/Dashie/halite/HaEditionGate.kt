package com.dashieapp.Dashie.halite

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.preferences.AccountPreferences

/**
 * "Is this device running the free Dashie-for-Home-Assistant edition?"
 *
 * Dashie for Home Assistant is free — no account, no subscription (brand-split plan
 * 20260730, T4). That claim has to be true IN THE PRODUCT, so every **paywall** surface
 * — anything that gates a *feature* behind payment (the voice license, the 30-day trial
 * promo, Subscribe-to-Dashie, the trial-expired modal) — must be unreachable when the
 * device is in HA/kiosk mode.
 *
 * This is the mode analogue of the `BuildConfig.FLAVOR == "amazon"` compliance gate
 * (memory `reference_amazon_iap_compliance`), and it composes with it: amazon hides
 * external-payment surfaces on every mode, this hides paywalls on every flavor.
 *
 * ## What this gate does NOT hide
 *
 * **Meters stay.** Credits for cloud inference bill a consumable that genuinely costs
 * money and has a free alternative (BYO API keys, or a local model) — the Nabu Casa
 * pattern, and explicitly kept by the decision of record ("free software, not free
 * inference"). Do not wrap `CreditUrls` / `CreditBoundaryUi` / the Account credits
 * section in this gate. They carry their own requirement instead: every credits surface
 * must show the BYOK/local alternative **in the same view**.
 *
 * Paywall → gate here. Meter → leave alone, show the free path inline.
 */
object HaEditionGate {

    private const val TAG = "HaEditionGate"

    /**
     * True when this device shows Home Assistant rather than the Dashie dashboard.
     *
     * Delegates to [AccountPreferences.showsDashboard] — the single definition of "does
     * this device show the Dashie dashboard?" (`isLinked && !forceKioskMode &&
     * !haOnlyDisplay`). Deliberately NOT a fourth hand-rolled copy of that predicate:
     * it was already centralized once to end a 7-way mirror, and re-deriving it here is
     * how the tablet ends up half-believing it's a dashboard.
     *
     * Answers **true** for all three HA-edition shapes:
     *  - never signed in (the free HA default),
     *  - signed in but `forceKioskMode` (Settings → Account → Use Kiosk Mode) —
     *    **NOT blocked from paywalls: sellable** (see [blockPaywall]),
     *  - signed in for voice only, `haOnlyDisplay` (Kiosk Real Login) —
     *    **NOT blocked from paywalls: sellable** (see [blockPaywall]).
     *
     * ⚠️ This predicate answers *"what does the screen show?"* and nothing else. Two of the
     * three shapes above are **paying or sellable customers**, so do not reuse this alone to
     * decide whether money may be asked for — that is [blockPaywall]'s narrower question,
     * and conflating them cost the Amazon line a shipped no-op (row 180).
     */
    fun isHaMode(context: Context): Boolean =
        !AccountPreferences(context).showsDashboard

    /**
     * True only for the **account-free** shape: HA mode *and* no account has ever been linked.
     *
     * This is the shape the free edition's promise is about — "no account, no subscription".
     * A signed-in device in kiosk or HA-only display is a Dashie customer whose subscription
     * lapsed, and the trial-expired overlay **is** the sale.
     */
    fun isAccountFree(context: Context): Boolean {
        val prefs = AccountPreferences(context)
        return isAccountFreeShape(prefs.showsDashboard, prefs.isLinked)
    }

    /**
     * The decision itself, with the prefs read out — so the truth table can be driven
     * directly in a unit test instead of through a Context. [isAccountFree] is the only
     * caller; keeping one line here rather than duplicating the `&&` is deliberate, since
     * a hand-copied predicate is exactly what row 180 was.
     */
    @JvmStatic
    fun isAccountFreeShape(showsDashboard: Boolean, isLinked: Boolean): Boolean =
        !showsDashboard && !isLinked

    /**
     * Guard for a paywall surface. Logs a grep-able DROP marker and returns true when the
     * caller should bail — a silent no-op here would be indistinguishable from the
     * surface simply not firing, and the standing rule is that every dispatch
     * fallthrough is loud (CLAUDE.md "No silent drops").
     *
     * ```
     * if (HaEditionGate.blockPaywall(activity, "voice-license purchase")) return
     * ```
     */
    fun blockPaywall(context: Context, surface: String): Boolean {
        // EDITION first, and this axis is not redundant with the mode check below.
        //
        // An edition with no metered service has nothing a paywall could sell, so the answer
        // cannot depend on device state. Chickadee *happens* to be covered by isHaMode today —
        // it can never be `isLinked`, so `showsDashboard` is always false — but that is
        // INCIDENTAL, resting on "the account-free edition never signs in" staying true
        // forever. Using a device-state predicate as a proxy for an edition capability is the
        // same shape as the Account-page bug Thread M diagnosed (a sticky display flag standing
        // in for session origin), and it fails the same way: silently, when the two diverge.
        //
        // Belt and braces on purpose. The primary defence is that these surfaces do not EXIST
        // in the published edition (2e/2f move them out of main/); this is the runtime backstop
        // for anything that has not moved yet.
        // Dashie Kids sells nothing (John 10-16: "No"). A backstop only: Kids must never SHOW a surface that ends here
        // (the trial-expired overlay is refused at its own show path), or this is the dead button described below.
        if (com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.sellsNothing()) {
            Log.i(TAG, "DROP: paywall surface '$surface' suppressed - Dashie Kids sells nothing (build, not device state)")
            return true
        }
        if (!com.dashieapp.Dashie.edition.EditionSeams.credits(context).hasMeteredService) {
            Log.i(TAG, "DROP: paywall surface '$surface' suppressed — this EDITION has no " +
                "metered service, so there is nothing to sell (structural, not device state)")
            return true
        }
        // 🔴 ACCOUNT-FREE, not merely HA-mode (row 180, 2026-09-06, John's ruling via O).
        //
        // This read `isHaMode` until it was measured on a real device: a SIGNED-IN Amazon
        // customer at `ha_only` pressed Subscribe Now and got, two log lines apart,
        //
        //     MainActivity : 💳 Trial-expired Subscribe tapped — opening purchase flow
        //     HaEditionGate: DROP: paywall surface 'subscribe QR flow' suppressed …
        //
        // — the IAP branch never reached. `ha_only` and `forceKioskMode` are DASHIE CUSTOMERS
        // whose subscription lapsed, and the trial-expired overlay IS the sale. Blocking them
        // recreates the vc175/vc195 shape Amazon rejected twice: a Subscribe button that
        // visibly does nothing.
        //
        // The free edition's promise is "no account, no subscription", so the account-free
        // shape is what it is about — and the structural axis above (`hasMeteredService`),
        // which this file already calls the primary defence, covers that edition anyway.
        if (!isAccountFree(context)) return false
        Log.i(TAG, "DROP: paywall surface '$surface' suppressed — HA edition is free (no account, no subscription)")
        return true
    }
}
