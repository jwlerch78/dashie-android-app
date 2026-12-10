package com.dashieapp.Dashie.halite.settings.pages

import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.SettingsActivity

/**
 * Create the Account schema fragment with sign in/out and PIN ext: handlers.
 */
internal fun SettingsActivity.createAccountFragment(): com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment {
    val halitePrefs = com.dashieapp.Dashie.halite.HalitePreferences(this)
    // Opening the Account page checks for a fresh credit balance (e.g. after a
    // phone add-credits purchase), so the credit dot/line reflects it without
    // waiting for a voice turn. Throttled (30s) inside the reader.
    halitePrefs.connection.supabaseJwt.takeIf { it.isNotEmpty() }
        ?.let { com.dashieapp.Dashie.halite.voice.CreditBalanceReader.refreshAsync(it) }

    val fragment = com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment.create(
        schemaProvider = {
            com.dashieapp.Dashie.halite.settings.schemas.AccountPageSchema.create()
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            val haTablet = halitePrefs.connection.isHaUrlConfigured
            when {
                // On a tablet with Home Assistant set up, both entries first say that HA needs
                // no account, then continue as the normal sign-in (the early exit is web-side).
                // Scope: this page only (John 2026-10-05) — see HaNoAccountDialog.
                haTablet && (target == "ext:sign_in" || target == "ext:sign_up") -> {
                    com.dashieapp.Dashie.halite.settings.dialogs.HaNoAccountDialog.show(
                        this, create = target == "ext:sign_up"
                    ) {
                        setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
                        finish()
                    }
                    true
                }
                target == "ext:sign_in" -> {
                    sendBroadcast(
                        android.content.Intent("com.dashieapp.Dashie.ACTION_DASHIE_SIGN_IN").apply {
                            setPackage(packageName)
                        }
                    )
                    setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
                    finish()
                    true
                }
                target == "ext:sign_up" -> {
                    // Fork: full Dashie (calendar/widgets + trial) vs voice-only
                    // (stay in kiosk, add cloud voice — beta). Each button fires the
                    // ACTION_DASHIE_SIGN_IN broadcast with the right flow and closes
                    // Settings; the dialog stays on top until the user picks.
                    com.dashieapp.Dashie.edition.EditionSeams.paywall(this)
                        .showCloudActivation(com.dashieapp.Dashie.edition.CloudActivationReason.SIGNUP_FORK)
                    true
                }
                target == "ext:sign_out" -> {
                    confirmSignOut(ACCOUNT_SIGN_OUT_MESSAGE)
                    true
                }
                target == "ext:set_pin" -> {
                    val lockDialogs = com.dashieapp.Dashie.halite.sidebar.dialogs.LockDialogs(this, halitePrefs)
                    lockDialogs.startPinSetupFlow(isChange = halitePrefs.lock.hasPinSet) {
                        supportFragmentManager.fragments
                            .filterIsInstance<com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment>()
                            .firstOrNull()?.refresh()
                    }
                    true
                }
                // 🔴 Settings → Account is the ONLY surface that can actually redeem today: a fresh
                // sign-in lands in `trialing`, so the paywall never opens and the wizard mount is
                // unbuilt (PC, 2026-09-12). On Android this surface is native, so without this
                // handler a promo code cannot be entered on a tablet at all.
                target == "ext:redeem_promo_code" -> {
                    com.dashieapp.Dashie.halite.billing.PromoCodeDialog(
                        activity = this,
                        surface = com.dashieapp.Dashie.halite.billing.PromoCodeClient.SURFACE_SETTINGS,
                        jwtProvider = { halitePrefs.connection.supabaseJwt },
                    ) { outcome ->
                        // 🔴 The cache FIRST, then the re-render. refresh() only re-reads
                        // SubscriptionPreferences, which nothing else updates after a native redeem,
                        // so re-rendering alone showed the PRE-redeem trial end (John, HOT, 09-13).
                        // Through EntitlementApplier with the SERVER's post-redeem profile, verbatim —
                        // the same one-writer route row 196 uses for an Amazon grant, not a third writer.
                        com.dashieapp.Dashie.billing.EntitlementApplier.apply(this, outcome.entitlementJson)
                        supportFragmentManager.fragments
                            .filterIsInstance<com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment>()
                            .firstOrNull()?.refresh()
                    }.show()
                    true
                }
                // Start the trial from an HA tablet (John 2026-10-05). Leave HA display through
                // the existing one-writer clearers, then load the dashboard with a one-shot
                // ?startTrial=1 that the web consumes (MainBroadcastManager ACTION_SWITCH_TO_FULL).
                // blockPaywall passes a signed-in customer and stops the account-free edition.
                target == "ext:start_trial" &&
                    com.dashieapp.Dashie.halite.HaEditionGate.blockPaywall(this, "start trial from HA") -> true
                target == "ext:start_trial" -> {
                    val reason = "Account → Start your 30-day free trial"
                    com.dashieapp.Dashie.halite.preferences.KioskModeWriter.set(
                        halitePrefs.display, halitePrefs.account, false, reason
                    )
                    halitePrefs.account.clearHaOnlyDisplay(reason)
                    android.util.Log.i("AccountSettings", "HA_TRIAL_START: tapped → full mode, startTrial=1")
                    sendBroadcast(
                        android.content.Intent("com.dashieapp.Dashie.ACTION_SWITCH_TO_FULL").apply {
                            setPackage(packageName)
                            putExtra("startTrial", true)
                        }
                    )
                    setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
                    finish()
                    true
                }
                target == "ext:subscribe" -> {
                    showSubscribeFlow()
                    true
                }
                target == "ext:manage_subscription" -> {
                    showManageSubscriptionFlow()
                    true
                }
                else -> false
            }
        }
    )

    // Cold credit cache on first open: the whole Credits section is gated on
    // `credits.hasCredits` == (CreditStateHolder.balance != null), and the
    // `credits.balance` getter is read-through — it returns the CACHE and kicks the
    // fetch for the NEXT render. So a linked account with no cached balance renders
    // with no Credits header, no Balance, no Auto-Refill, and nothing redraws when
    // the fetch lands; the user has to leave the page and come back. Guaranteed
    // after any sign-out → re-provision, because endSession() calls
    // CreditStateHolder.reset() (balance = null).
    //
    // Same one-shot re-render VoiceAiSettings uses for its cloud-preset gate. Only
    // armed when the cache is actually cold, so a warm open costs nothing.
    if (com.dashieapp.Dashie.halite.voice.CreditStateHolder.balance == null &&
        halitePrefs.connection.supabaseJwt.isNotEmpty()
    ) {
        com.dashieapp.Dashie.halite.voice.CreditStateHolder.addOnChanged("account-credit-balance") {
            com.dashieapp.Dashie.halite.voice.CreditStateHolder.removeOnChanged("account-credit-balance")
            // The user may have navigated away before the balance landed — refreshing a
            // detached fragment throws. (VoiceAiSettings' equivalent predates this guard.)
            runOnUiThread { if (fragment.isAdded) fragment.refresh() }
        }
    }

    return fragment
}


internal fun SettingsActivity.showSubscribeFlow() {
    val accountPrefs = com.dashieapp.Dashie.halite.preferences.AccountPreferences(this)
    val authUserId = accountPrefs.authUserId
    if (authUserId.isEmpty()) {
        android.widget.Toast.makeText(this, "Please sign in first", android.widget.Toast.LENGTH_SHORT).show()
        return
    }

    // Hand off to the existing QR purchase dialog instead of navigating
    // the dashboard's WebView to subscribe.html. The previous implementation
    // called wv.loadUrl(subscribeUrl) which replaced the dashboard URL with
    // the subscribe page in the same WebView — sidebar and all dashboard
    // navigation broke until the user manually navigated back. The trial-
    // expired overlay's Subscribe Now button already broadcasts this action;
    // MainBroadcastManager routes it to ControlCenterOverlay
    // .openPurchaseSubscriptionFlow() which renders a QR dialog at the
    // activity window level (same as voice-license purchase) — dashboard
    // chrome stays put, user scans on phone, dismisses on success.
    finish()
    sendBroadcast(
        android.content.Intent("com.dashieapp.Dashie.ACTION_DASHIE_TRIAL_EXPIRED_SUBSCRIBE").apply {
            setPackage(packageName)
        }
    )
}

/** FB27: "Add Credits" from the Account page — the same orange-QR add-credits modal as the
 *  CR2 prompt (mobile add-credits page, account identity pre-filled). */
internal fun SettingsActivity.showAddCreditsFlow() {
    // Amazon IAP compliance: no external-payment QR. The Account schema's
    // "Add Credits" item is already hidden on amazon; this guard prevents a
    // regression if another caller is ever wired to this handler.
    // D-516: + Dashie Kids. Predicate inline because R8 must fold it; see CreditUrls.kt:57 for why; check J is the backstop.
    if (com.dashieapp.Dashie.BuildConfig.FLAVOR == "amazon" || com.dashieapp.Dashie.BuildConfig.KIDS_APP) return
    val accountPrefs = com.dashieapp.Dashie.halite.preferences.AccountPreferences(this)
    if (accountPrefs.authUserId.isEmpty()) {
        android.widget.Toast.makeText(this, "Please sign in first", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    // Brand-split T4: the APK does NOT sell credits in-app. This used to branch to
    // a hub-specific credits dialog on a published hub, which had the TABLET mint a Stripe
    // Checkout (CreditCheckoutClient.createCheckout) and QR the checkout URL — the
    // device transacting for digital goods, which is what Play's billing policy
    // attaches to and what Amazon rejects outright. Every hub now takes the same web
    // hand-off: the QR points at the web page, the phone signs in and pays there.
    //
    // Through the EDITION SEAM, not a direct call: the dialog and CreditUrls now live in
    // src/dashie/ so their dashieapp.com endpoints do not ship in the account-free artifact.
    // The implementation is unchanged (AddCreditsWebQrDialog.kt, still the single one, still
    // carrying the T4 requirement that this surface show the BYOK/local alternative in the
    // same view) — only who reaches it changed.
    com.dashieapp.Dashie.edition.EditionSeams.paywall(this).showAddCredits(source = "account")
}

internal fun SettingsActivity.showManageSubscriptionFlow() {
    // Amazon IAP compliance: no subscription-management QR / external link.
    if (com.dashieapp.Dashie.BuildConfig.FLAVOR == "amazon") return
    val subPrefs = com.dashieapp.Dashie.halite.preferences.SubscriptionPreferences(this)
    val customerId = subPrefs.stripeCustomerId
    if (customerId.isEmpty()) {
        android.widget.Toast.makeText(this, "No subscription found", android.widget.Toast.LENGTH_SHORT).show()
        return
    }

    // Subscription management lives on the Dashie mobile/web app, not on the
    // device — there's no on-dashboard cancel. Show the same "scan to open
    // Dashie on your phone" QR as the hamburger "Connect to Mobile" entry,
    // with copy pointing the user to Settings → Account. The mobile site
    // requires a login, so this also keeps a kid from cancelling off the
    // open dashboard. (Earlier this did wv.loadUrl(subscribe.html), which
    // trapped the user in a full-screen page with no back — D.24.)
    com.dashieapp.Dashie.edition.EditionSeams.paywall(this).showConnectMobile(
        titleOverride = "Manage Subscription",
        subtitleOverride = "Scan with your phone, then open Settings → Account to manage or cancel your subscription."
    )
}
