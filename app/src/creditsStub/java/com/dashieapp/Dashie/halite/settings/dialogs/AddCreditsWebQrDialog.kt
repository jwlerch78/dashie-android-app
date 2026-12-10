package com.dashieapp.Dashie.halite.settings.dialogs

import android.app.Activity
import android.util.Log

/**
 * NO-OP side of the add-credits QR dialog: the `amazon` flavor only. See the header on
 * `CreditBoundaryUi` in this same source set for why the impl is compiled out rather than
 * gated off — Amazon's policy names hyperlinks AND QR codes, and it names the ARTIFACT.
 *
 * The real one builds a QR to the add-credits checkout page. That is precisely the surface
 * the policy forbids, so on amazon it must not be in the binary at all.
 */
fun Activity.showAddCreditsWebQrDialog(source: String = "account") {
    Log.w(
        "AddCreditsWebQrDialog",
        "DROP: add-credits QR requested on the amazon flavor (source=$source) — the surface " +
            "is deliberately absent from this artifact (Amazon monetization policy)",
    )
}
