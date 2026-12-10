package com.dashieapp.Dashie.halite.voice

import android.app.Activity
import android.util.Log

/**
 * NO-OP side of the credits-purchase seam: the `amazon` flavor only.
 *
 * ## Why this exists (2026-09-04, N — John's call)
 *
 * Amazon's Monetization policy forbids the app facilitating or directing customers to
 * another payment method **"including hyperlinks or QR code"**. Two rounds of work had
 * already (a) stripped the payment URLs so R8 folds them out of the dex and (b) gated every
 * credits surface off at runtime on amazon. **Neither removes the resources from the
 * binary.** The rejected artifacts still shipped `dialog_credit_prompt` with the literal
 * strings "Add Credits QR Code" and *"Scan with your phone to add credits."*
 *
 * 🔴 The reasoning that was missing is one this project already wrote down about URLs, in
 * `check-amazon-artifact.py`'s own header: a reachability argument is **true of the UI and
 * false of the artifact**, and *Amazon's policy names the artifact*. Gating is a statement
 * about doors; a scanner walks the building. So the impl — the out-of-credits prompt, the
 * QR, the low-credit pill — now lives in `src/creditsImpl` and the amazon flavor compiles
 * this instead, which is why those strings are absent from the APK rather than unreachable
 * in it.
 *
 * ⚠️ This is a COMPLIANCE strip, not a behaviour change: every one of these entry points was
 * already gated off on amazon, so no amazon user loses anything they could previously reach.
 *
 * 🔴 **AND SINCE 2026-09-10 IT IS ALSO PERMANENT BUSINESS POLICY — the stronger reason of the
 * two, because it outlives the compliance one.** John, verbatim: *"we should hide credit
 * purchasing on Amazon. There isn't enough margin for it to make sense to pay them."*
 * ⇒ **We do not sell credits on Amazon.** Wiring Amazon IAP for credits would answer the
 * compliance paragraph above and leave this untouched, so **this file is not an unfinished job
 * waiting on IAP.** Re-enabling needs John's word, not a policy re-reading. Full statement and
 * the scope ruling (purchase surfaces only — the balance and the auto-refill KILL SWITCH stay)
 * live beside the source-set wiring in `app/build.gradle.kts`.
 *
 * Every method logs a distinctive `DROP:` (standing rule 2) rather than failing silently —
 * if one of these is ever reached on amazon, that is a routing defect worth seeing, not a
 * no-op to swallow.
 */
class CreditBoundaryUi(private val activity: Activity) {

    private companion object { const val TAG = "CreditBoundaryUi" }

    /** Kept so callers can set it; nothing on amazon reads it. */
    var degraded: Boolean = false

    var onUseLocalVoice: (() -> Boolean)? = null
    var onDeferToLocalVoice: ((expiresInMs: Long) -> Boolean)? = null

    fun updateLowCreditPill() {
        Log.w(TAG, "DROP: updateLowCreditPill on the amazon flavor — the credits UI is not built in")
    }

    fun showPrompt(balance: Double? = null, lowNudge: Boolean = false, failure: Boolean = false) {
        Log.w(
            TAG,
            "DROP: showPrompt on the amazon flavor (balance=$balance lowNudge=$lowNudge " +
                "failure=$failure) — the add-credits purchase surface is deliberately absent " +
                "from this artifact (Amazon monetization policy)",
        )
    }

    fun showUnavailableToast() {
        Log.w(TAG, "DROP: showUnavailableToast on the amazon flavor — credits UI not built in")
    }
}
