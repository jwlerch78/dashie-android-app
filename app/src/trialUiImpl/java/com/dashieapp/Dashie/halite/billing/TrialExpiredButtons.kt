package com.dashieapp.Dashie.halite.billing

import android.view.View
import com.dashieapp.Dashie.R

/**
 * Which trial-expired buttons change visibility, per flavor — the ONE copy.
 *
 * Returns overrides applied on top of `view_trial_expired.xml`'s defaults (Subscribe, Manage
 * Account, HA-only, Promo and Exit render; Sign Out and Delete are `gone`). A button absent from
 * the map keeps its layout default. `TrialExpiredOverlayManager.show()` applies it, and
 * `TrialExpiredPromoButtonTest` grades it, so the test cannot pass against a copy of the rules
 * that the dialog no longer follows (it used to hand-copy show()'s amazon block).
 *
 * ⚠️ HA-only is set here for amazon, but `wireButtons()` re-decides HA-only visibility on every
 * flavor afterwards (HA configured / ha_only status). That ordering is today's behavior and is
 * deliberately not changed by this helper.
 */
object TrialExpiredButtons {

    fun visibilityFor(isAmazonFlavor: Boolean): Map<Int, Int> =
        if (isAmazonFlavor) {
            mapOf(
                R.id.buttonTrialSubscribe to View.VISIBLE,
                R.id.buttonTrialManageAccount to View.GONE,
                R.id.buttonTrialHaOnly to View.GONE,
                R.id.buttonTrialDelete to View.GONE,
                R.id.buttonTrialSignOut to View.VISIBLE,
            )
        } else {
            // Sign Out on every flavor (John, 2026-09-15, found on the .41): a household signed in to
            // the wrong account otherwise meets a non-cancelable dialog whose Exit reopens into it.
            mapOf(
                R.id.buttonTrialSignOut to View.VISIBLE,
            )
        }
}
