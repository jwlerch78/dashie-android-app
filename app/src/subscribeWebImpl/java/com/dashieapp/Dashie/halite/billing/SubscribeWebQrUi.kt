package com.dashieapp.Dashie.halite.billing

import android.app.Activity
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The WEB (Stripe) subscribe flow: the QR dialog, its activation polling, and the success
 * modal. Carried out of [SubscribeUi] VERBATIM on 2026-09-04 (row 151) — logic unchanged,
 * only its address changed.
 *
 * ## Why this is a source set and not an `if` (row 151, John's word "1 - yes")
 *
 * Amazon's Monetization policy forbids the app facilitating or directing customers to
 * another payment method **"including hyperlinks OR QR CODE"**. Two rounds of remediation
 * stripped the payment URLs and gated the surfaces off, and the artifact Amazon actually
 * rejected still shipped, in `dialog_subscribe_dashie.xml`:
 *
 *     "Scan with your phone to subscribe"
 *     "After completing purchase on your phone, tap Check Subscription below."
 *
 * plus, in this file's own [handleSubscriptionCheckResult],
 *
 *     "No active subscription found. Complete checkout on your phone first."
 *
 * 🔴 **Gating describes doors; a scanner walks the building.** The amazon early return in
 * [SubscribeUi] is real — that flavor genuinely never reaches this code — but the policy
 * names the ARTIFACT, and a runtime-unreachable string is still a string in the binary.
 *
 * ⚠️ And note WHY a runtime gate could not save these while it saves others: R8 folds
 * `BuildConfig.FLAVOR == "amazon"` (a compile-time constant) and drops the dead branch's
 * literals — measured — but [SubscribeUi]'s guard is `PurchaseRouting.current()`, a
 * runtime call it cannot fold. Same intent, opposite artifact outcome. So the room comes
 * out of the building on amazon rather than having its door locked.
 *
 * ⚠️ **COMPLIANCE STRIP, NOT A BEHAVIOUR CHANGE.** Every entry point here was already
 * unreachable on amazon (PurchaseRouting routes it to the Amazon IAP dialog), so no amazon
 * user loses anything. `dialog_amazon_subscribe.xml` — the compliant IAP path — is
 * untouched.
 *
 * 🔴 **RISK INVERSION, same as the credits and speaker-ID pairs:** the STUB is compiled by
 * ONE flavor and this IMPL by FIVE. After touching this file, build a non-amazon dashie
 * flavor, not just `amazon`.
 */
internal class SubscribeWebQrUi(
    private val activity: Activity,
    /**
     * The Control Center's own scope. Passed in rather than created here so the activation
     * POLLING dies with the overlay exactly as it did before the move — a scope owned by this
     * short-lived object would outlive the dialog it belongs to and keep polling after the CC
     * closed. The compiler found this dependency; a grep for view/`R.` references did not.
     */
    private val scope: CoroutineScope,
    /** Ask the host to run a subscription sync. Overlay-owned; null when nothing is wired. */
    private val onTriggerSubscriptionSync: (() -> Unit)?,
) {

    private companion object {
        const val TAG = "CCSubscribeWebQr"
    }

    /**
     * Show the web/Stripe QR subscribe dialog.
     *
     * The caller ([SubscribeUi]) has already decided that this — rather than the Amazon IAP
     * flow — is the right route. The HA/kiosk gate below is the OTHER axis and stays here
     * because it guards this builder specifically: a Dashie device displaying HA is free.
     */
    fun show(onRefresh: () -> Unit) {
        // Brand-split T4: mode-axis gate. Unchanged from SubscribeUi.
        if (com.dashieapp.Dashie.halite.HaEditionGate.blockPaywall(activity, "subscribe QR builder")) return
        val accountPrefs = com.dashieapp.Dashie.halite.preferences.AccountPreferences(activity)
        val authUserId = accountPrefs.authUserId
        val email = accountPrefs.email
        if (authUserId.isEmpty()) {
            android.widget.Toast.makeText(activity, "Please sign in first", android.widget.Toast.LENGTH_SHORT).show()
            return
        }

        val isStaging = activity.packageName.contains("staging") || activity.packageName.contains("local")
        val baseUrl = if (isStaging) "https://dev.dashieapp.com" else "https://app.dashieapp.com"
        val subscribeUrl = subscribeUrlOrEmpty(baseUrl, authUserId, email)

        val dialogView = activity.layoutInflater.inflate(com.dashieapp.Dashie.R.layout.dialog_subscribe_dashie, null)

        val qrCodeImage = dialogView.findViewById<android.widget.ImageView>(com.dashieapp.Dashie.R.id.imageQrCode)
        val cancelButton = dialogView.findViewById<android.widget.Button>(com.dashieapp.Dashie.R.id.buttonCancel)
        val checkButton = dialogView.findViewById<android.widget.Button>(com.dashieapp.Dashie.R.id.buttonCheckSubscription)
        // No typeable URL caption: the QR encodes a per-user URL that
        // can't be reproduced by typing without a pairing code. Plan to
        // restore once §9c "Connect to Mobile" token system lands.

        // QR code → subscribe.html (auth_user_id + email pre-filled).
        // Foreground colored Dashie orange to match brand.
        val qrBitmap = com.dashieapp.Dashie.halite.QrCodeGenerator.generateQrCode(
            url = subscribeUrl,
            size = 512,
            foregroundColor = 0xFFFF9500.toInt()
        )
        if (qrBitmap != null) {
            qrCodeImage.setImageBitmap(qrBitmap)
        } else {
            qrCodeImage.visibility = android.view.View.GONE
        }

        val dialog = android.app.AlertDialog.Builder(activity)
            .setView(dialogView)
            .setCancelable(true)
            .create()
        dialog.window?.let { w ->
            w.setBackgroundDrawableResource(android.R.color.transparent)
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.6f)
        }

        cancelButton.setOnClickListener { dialog.dismiss() }

        // Check Subscription: trigger JS to call check-subscription, wait for
        // SubscriptionPreferences to update, then surface a status-aware
        // toast in every branch (the silent-dismiss case bit us once).
        checkButton.setOnClickListener {
            val sync = onTriggerSubscriptionSync
            val previousStatus = com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences(activity).subscriptionStatus

            if (sync == null) {
                // No JS bridge wired — best we can do is read local cache.
                handleSubscriptionCheckResult(dialog, checkButton, previousStatus, onRefresh)
                return@setOnClickListener
            }

            checkButton.isEnabled = false
            checkButton.text = "Checking…"
            sync.invoke()

            // Give JS ~2.5s to call check-subscription and write back via the
            // JS bridge delegate.
            scope.launch {
                kotlinx.coroutines.delay(2500)
                activity.runOnUiThread {
                    handleSubscriptionCheckResult(dialog, checkButton, previousStatus, onRefresh)
                }
            }
        }

        // D-pad nav: focus Check Subscription by default (primary action)
        cancelButton.isFocusable = true
        checkButton.isFocusable = true
        cancelButton.nextFocusRightId = com.dashieapp.Dashie.R.id.buttonCheckSubscription
        checkButton.nextFocusLeftId = com.dashieapp.Dashie.R.id.buttonCancel

        // Auto-poll while dialog is open: re-sync subscription state every
        // 5s. If status flips to ACTIVE during that window (webhook fired
        // after Stripe Checkout completed on the user's phone), we surface
        // the same activation flow as the manual button — toast + restart.
        val pollJob = scope.launch {
            while (dialog.isShowing) {
                kotlinx.coroutines.delay(5000)
                if (!dialog.isShowing) break
                val sync = onTriggerSubscriptionSync ?: continue
                val before = com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences(activity).subscriptionStatus
                sync.invoke()
                kotlinx.coroutines.delay(2000)
                if (!dialog.isShowing) break
                val subPrefs = com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences(activity)
                if (subPrefs.subscriptionStatus == com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences.STATUS_ACTIVE
                    && before != com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences.STATUS_ACTIVE) {
                    activity.runOnUiThread { onSubscriptionActivated(dialog, onRefresh) }
                    break
                }
            }
        }
        dialog.setOnDismissListener { pollJob.cancel() }

        dialog.show()
        checkButton.post { checkButton.requestFocus() }
    }

    /**
     * Successful subscription activation — dismiss the subscribe dialog
     * and show a celebratory success modal mirroring the
     * voice-license-success.html page (orange check, "Thank You!", plan
     * info, Continue). No app restart: the next onRefresh() reads
     * the updated SubscriptionPreferences automatically, and the JS
     * layer already re-syncs via subscription-sync.js.
     */
    private fun onSubscriptionActivated(
        subscribeDialog: android.app.AlertDialog,
        onRefresh: () -> Unit,
    ) {
        Log.i(TAG, "Subscription activated — showing success dialog")
        subscribeDialog.dismiss()
        showSubscribeSuccessDialog(onRefresh)
    }

    /**
     * 🔴 KEPT DELIBERATELY, even though this file no longer compiles on amazon.
     *
     * Row 151 moved the room out of the building, so `BuildConfig.FLAVOR` can never be
     * "amazon" here and this guard is dead by construction. It stays as defence in depth:
     * if the source-set wiring in `app/build.gradle.kts` is ever changed or mis-derived,
     * this is the line that keeps `subscribe.html` out of the amazon dex, and it costs
     * nothing. The artifact gate is the backstop; this is the belt.
     *
     * The original reasoning, still true of the mechanism: `BuildConfig.FLAVOR` is a
     * compile-time constant, so R8 folds this comparison and DROPS THE STRING LITERAL from
     * that dex. A routing call cannot be folded, so the literal survives — and Amazon's
     * scan reads the artifact, not the call graph.
     */
    private fun subscribeUrlOrEmpty(baseUrl: String, authUserId: String, email: String): String {
        if (com.dashieapp.Dashie.BuildConfig.FLAVOR == "amazon") return ""
        return "$baseUrl/subscribe.html?user=$authUserId&email=$email"
    }

    private fun showSubscribeSuccessDialog(onRefresh: () -> Unit) {
        val dialogView = activity.layoutInflater.inflate(com.dashieapp.Dashie.R.layout.dialog_subscribe_success, null)
        val planText = dialogView.findViewById<android.widget.TextView>(com.dashieapp.Dashie.R.id.textPlan)
        val continueButton = dialogView.findViewById<android.widget.Button>(com.dashieapp.Dashie.R.id.buttonContinue)

        // Plan label sourced from SubscriptionPreferences (written by
        // syncSubscriptionState immediately before this dialog opens).
        // Plan name only — no dollar amount. Keeps the post-purchase
        // confirmation price-agnostic so pricing can change in Stripe
        // without a code update; the price still shows on the Stripe
        // checkout page the user just completed.
        val subPrefs = com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences(activity)
        planText.text = when (subPrefs.subscriptionPlan) {
            "dashie_annual" -> "Annual plan"
            "dashie_monthly" -> "Monthly plan"
            else -> "Active"
        }

        val dialog = android.app.AlertDialog.Builder(activity)
            .setView(dialogView)
            .setCancelable(true)
            .create()
        dialog.window?.let { w ->
            w.setBackgroundDrawableResource(android.R.color.transparent)
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.6f)
        }

        continueButton.setOnClickListener {
            dialog.dismiss()
            // Refresh CC so gated cards (Calendar, Locations, Chores)
            // pick up the new subscription state immediately.
            onRefresh()
        }
        dialog.setOnDismissListener { onRefresh() }

        continueButton.isFocusable = true

        dialog.show()
        continueButton.post { continueButton.requestFocus() }
    }

    /**
     * Decide what to show after a Check Subscription tap. Always surfaces a
     * toast; only dismisses on a real status flip into active access (so a
     * user mid-trial isn't bounced when there's no new subscription).
     */
    private fun handleSubscriptionCheckResult(
        dialog: android.app.AlertDialog,
        checkButton: android.widget.Button,
        previousStatus: String,
        onRefresh: () -> Unit,
    ) {
        val subPrefs = com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences(activity)
        val newStatus = subPrefs.subscriptionStatus
        val active = subPrefs.hasActiveAccess
        val flipped = newStatus != previousStatus

        // Status flipped INTO active — webhook fired between previous read
        // and this one. Mirror voice-license activation: dismiss + toast +
        // restart. Skip the rest of this function.
        if (flipped && newStatus == com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences.STATUS_ACTIVE) {
            onSubscriptionActivated(dialog, onRefresh)
            return
        }

        val message: String
        val shouldDismiss: Boolean

        when {
            // Already active subscriber, nothing changed.
            active && newStatus == com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences.STATUS_ACTIVE -> {
                message = "You're already subscribed"
                shouldDismiss = true
            }
            // Trialing or complimentary — has access but didn't flip. Don't
            // dismiss; the user is presumably trying to convert their trial
            // to a paid plan and the purchase hasn't landed yet.
            active -> {
                message = "No new subscription detected. You're still in your trial."
                shouldDismiss = false
            }
            // No access at all (trial expired, never signed up).
            //
            // 🔴 THE FOURTH STRING (row 151). This is the off-platform purchase
            // INSTRUCTION that the two-layout scope would have left in the amazon
            // artifact — it is a Kotlin string, not a layout, and it sits below a
            // PurchaseRouting guard R8 cannot fold. It leaves the amazon binary because
            // this whole FILE leaves it, which is why the strip was scoped to the kind
            // rather than to the two files that had been named.
            else -> {
                message = "No active subscription found. Complete checkout on your phone first."
                shouldDismiss = false
            }
        }

        android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_LONG).show()

        if (shouldDismiss) {
            dialog.dismiss()
            onRefresh()
        } else {
            checkButton.isEnabled = true
            checkButton.text = "Check Subscription"
        }
    }
}
