package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.Condition
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection

/**
 * The Account page's BILLING sections — the Dashie Plan subscription rows.
 *
 * ## Why this file is in `src/dashie/` rather than `main/`
 *
 * These rows name the paid product: the "Dashie Plan" header, and a "Subscribe to Dashie"
 * navigation row. The account-free edition has no plan to subscribe to, so on that build the
 * rows were unreachable anyway (`subscriptionGate` requires `account.isLinked`, which is
 * permanently false there) — but "unreachable" is not "absent": the strings still compiled
 * into the published artifact, where the surface gate sees them.
 *
 * Reached from `main/` through `EditionSeams.accountBillingSections`, whose Chickadee twin
 * returns an empty list. Same rule the sign-in section already follows in `AccountPageSchema`:
 * for an edition that lacks the concept, the section must not EXIST rather than exist-and-be-
 * hidden. `AccountPageEditionTest` pins both directions per variant.
 *
 * ⚠️ Deliberately NOT moved with it: `creditsSection` ("Dashie Cloud"). That header is
 * edition-NEUTRAL by decision (John, 2026-07-30/08-03) — the credit meter is the same product
 * on both editions, and its `byok_or_local` row is Dashie-only by design, not by accident.
 * Moving it here would quietly reverse a recorded ruling. See the notes on `creditsSection`.
 */
internal object AccountBillingSections {

    private val isLinked = Condition.IsTrue("account.isLinked")

    /** Every billing section of the Account page, in page order. Empty on editions
     *  without accounts — see the Chickadee twin of `EditionSeams`. */
    fun sections(): List<SettingsSection> =
        listOf(subscriptionSection(), subscribeOnKioskSection())

    /**
     * Signed in, but NOT a self-provisioned kiosk (D2).
     *
     * A kiosk is signed into the HOUSEHOLD's account, so plan/credits/billing are the account
     * owner's business, not this wall tablet's — and worse, the subscription state shown here is
     * the kiosk's own stale/never-fetched copy, so it renders the WRONG plan. Billing belongs on
     * a device the owner actually signs into, or the console. Hide it on kiosks.
     */
    private val linkedNotKiosk: Condition =
        Condition.And(listOf(
            isLinked,
            Condition.IsFalse("account.haOnlyDisplay"),
            // Brand-split T4: forceKioskMode was MISSING here, so the canonical
            // `showsDashboard` definition (isLinked && !forceKioskMode &&
            // !haOnlyDisplay) and this local copy disagreed on one term. The gap was
            // reachable: sign in fully, then Settings → Account → "Use Kiosk Mode"
            // (the toggle two sections below this one) and you land in HA mode with
            // "Subscribe to Dashie" still on the page. Third term added.
            Condition.IsFalse("account.forceKioskMode")
        ))

    /**
     * 🔴 The amazon `Condition.Never` special-case was REMOVED 2026-09-03 (N s5), and it is
     * the second half of the same fix as the row split below — without it the first half was
     * cosmetic. The section was being CONSTRUCTED with every item present and then gated
     * `Never`, so restoring the Subscribe row made the schema correct and the screen
     * unchanged: a route that exists in the data and can never render. Gating a route is not
     * the same as delivering the feature behind it.
     *
     * With IAP adopted the section is compliant on amazon: it holds the Plan info row and
     * Subscribe, which routes in-app to the Amazon IAP dialog. Manage account is excluded
     * separately below because it still opens a payment-capable web page.
     */
    private val subscriptionGate: Condition = linkedNotKiosk

    // ── Row 180 part 2 (2026-09-06, John via O) — the SALE is not the READOUT ────────
    //
    // Found by John with the device in his hands: dismiss the trial-expired modal with
    // "Not now" and there is NO other way to buy, and no plan or trial anywhere. On an
    // Amazon `ha_only` customer that modal is the ONLY purchase surface in the app,
    // because `linkedNotKiosk` above hides this whole section — and the section holds the
    // Subscribe row as well as the plan readout.
    //
    // That is the THIRD site of one conflation, after `HaEditionGate.blockPaywall` and
    // `TrialExpiredOverlayManager.refresh`: a device-DISPLAY predicate standing in for
    // "is this person a customer". A dead-end Subscribe path is the vc175/vc195 shape
    // Amazon rejected twice.
    //
    // 🔴 A SPLIT, NOT AN UNGATE, because the comment on `linkedNotKiosk` is RIGHT about
    // the readout: a kiosk's subscription state is its own stale or never-fetched copy,
    // so `Plan: …` there can name the WRONG plan. So the ACTION moves and the STATE stays:
    //   • Subscribe (an action that is correct whatever the cached status says) → here
    //   • Plan (a claim about the account) → stays behind `linkedNotKiosk`
    //
    // ⚠️ TWO SECTIONS RATHER THAN ONE, and it is not stylistic: `SchemaSettingsFragment`
    // adds a section's header BEFORE filtering its items (:192 then :201) and never drops
    // an empty section, so broadening this section and gating the readout per-item would
    // leave a bare "Dashie Plan" header on every PAID kiosk. The two gates are mutually
    // exclusive by construction — one requires kiosk display, the other forbids it — so
    // exactly one can ever render and the duplicate header is unreachable.
    //
    // ⚠️ Deliberately does NOT depend on `haOnlyDisplay` being cleared (row 182 is that
    // flag never clearing on full-app devices): an `ha_only` customer legitimately keeps
    // it true, and this row appears BECAUSE it is true.
    //
    // 📌 Consequence, stated rather than discovered later: a household wall tablet on a
    // LAPSED account now offers Subscribe. That is deliberate — the account is unpaid and
    // this is a way to fix it — and it is the narrow case, since a paid kiosk shows
    // nothing here at all.
    private val kioskDisplay: Condition = Condition.Or(listOf(
        Condition.IsTrue("account.haOnlyDisplay"),
        Condition.IsTrue("account.forceKioskMode")
    ))

    private val notPaidSubscriber = Condition.IsFalse("subscription.isPaidSubscriber")

    private fun subscribeOnKioskSection() = SettingsSection(
        // Same header as the section above on purpose: to the user this is the same place,
        // and the two never render together.
        header = "Dashie Plan",
        visibleWhen = Condition.And(listOf(isLinked, kioskDisplay, notPaidSubscriber)),
        items = listOf(
            // John, 2026-10-05: someone who signed up on an HA tablet and took "Back to Home
            // Assistant" needs a way to start the trial later. Only for an account whose trial
            // has not started (`free`, or a fresh `ha_only`), and not on a household-shared kiosk (not this person's
            // account to trial). Tap → AccountSettings `ext:start_trial` → dashboard with
            // ?startTrial=1, where the web starts it. The web stays the judge: an account or
            // device that already used a trial gets Trial Ended there, whatever this stale copy says.
            SchemaItem.Navigation(
                id = "start_trial_ha",
                label = "Start your 30-day free trial",
                navigateTo = "ext:start_trial",
                visibleWhen = Condition.And(listOf(
                    Condition.IsTrue("subscription.trialNotStarted"),
                    Condition.IsFalse("account.kioskProvisionedSession")
                ))
            ),
            SchemaItem.Navigation(
                id = "subscribe_kiosk",
                label = "Subscribe to Dashie",
                // The same internal token the row above uses — NOT a URL. AccountSettings
                // routes it to showSubscribeFlow → SubscribeUi, which on amazon opens the
                // Amazon IAP dialog and never reaches the web/QR builder. Manage account is
                // still excluded on amazon; it opens a payment-capable web page.
                navigateTo = "ext:subscribe"
            )
        )
    )

    // Named "Dashie Plan", not "Subscription" — see creditsSection: two independent
    // entitlements on one identity, so each is named after the product it actually gates.
    // This one gates the FAMILY product (calendar/chores/photos), never the voice meter.
    private fun subscriptionSection() = SettingsSection(
        header = "Dashie Plan",
        visibleWhen = subscriptionGate,
        items = listOf(
            SchemaItem.Info(
                id = "subscription_plan",
                label = "Plan",
                valueKey = "subscription.planDisplay"
            )
        ) + listOf(
            // 🔴 SPLIT 2026-09-03 (N s5). These two rows were removed TOGETHER on amazon
            // under one guard, with the note "subscriptions happen on the web" — the
            // reader-app bet the 08-31 rejection refused. They are no longer the same
            // question, and only one of the two rules changed:
            //
            //   • Subscribe STAYS on amazon now. `ext:subscribe` is an internal token, not
            //     a URL: AccountSettings routes it to showSubscribeFlow → SubscribeUi,
            //     which on this flavor early-returns into the Amazon IAP dialog and never
            //     reaches the web/QR builder. So this is a compliant in-app purchase route,
            //     and deleting it left the IAP surface reachable ONLY from the trial-expired
            //     paywall — a user still inside their trial had no way to subscribe at all.
            //     Same call already made in TrialExpiredOverlayManager on 09-01; this file
            //     was the half that did not get updated with it.
            //
            //   • Manage account STAYS HIDDEN on amazon. It opens a mobile-site QR to a
            //     payment-capable web page, which is still forbidden. Restoring both under
            //     one condition would have re-created the actual violation while fixing the
            //     product gap, which is why they now carry separate guards.
            SchemaItem.Navigation(
                id = "subscribe",
                label = "Subscribe to Dashie",
                navigateTo = "ext:subscribe",
                visibleWhen = Condition.IsFalse("subscription.isPaidSubscriber")
            ),
        ) + (
            // FB27: "Manage account" moved here from its own section (and the old
            // "Manage Subscription" item removed). Orange Action → mobile-site QR.
            if (com.dashieapp.Dashie.BuildConfig.FLAVOR != "amazon") listOf(
                SchemaItem.Action(
                    id = "manage_account",
                    label = "Manage account",
                    action = "accountManageAccount",
                    destructive = false
                )
            ) else emptyList()
        )
    )
}
