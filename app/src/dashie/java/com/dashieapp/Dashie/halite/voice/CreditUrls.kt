package com.dashieapp.Dashie.halite.voice

import android.content.Context
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.preferences.AccountPreferences

/**
 * Single source for the mobile add-credits page URL. Shared by the credit-
 * boundary UI ([CreditBoundaryUi]), the cloud-activation dialog
 * (CloudActivationDialog, kiosk cloud/voice onboarding phase 1) and the
 * Account page's Add Credits modal (AccountSettings.showAddCreditsFlow) so
 * the flows can't drift on the env branch, the identity query params, or the
 * hub-brand skin.
 */
object CreditUrls {

    /** The credit meter's product name. ONE brand, one meter (T2b, 2026-07-30):
     *  the same metered AI/voice service backs the family app and the published
     *  "Dashie for Home Assistant" edition (Nabu Casa model), so every surface
     *  says this regardless of edition. Matches the web add-credits page. */
    const val CREDITS_NAME = "Dashie Cloud credits"

    /** True when the household gateway is served by the PUBLISHED edition's
     *  integration (status probe's `hub` field, cached in VoicePreferences).
     *  Brands the MANAGEMENT-surface references (which add-on to open) — the
     *  credits noun itself is unconditional ([CREDITS_NAME]). */
    fun isPublishedHub(context: Context): Boolean =
        HalitePreferences(context).voice.isPublishedHub

    /** Where credit/voice settings are managed for this household — the add-on's
     *  name as it appears in HA, so "manage in ..." names something findable.
     *  The two editions ship two add-ons: "Dashie for Home Assistant" (published,
     *  slug `dashie_ha`) and "Dashie Console" (full, slug `dashie`). */
    fun managementSurface(context: Context): String =
        if (isPublishedHub(context)) "Dashie for Home Assistant" else "Dashie Console"

    /** Mobile add-credits page (FB25.3), env-branched like the subscribe QR,
     *  with the account identity pre-filled so the phone doesn't have to type
     *  it (it still signs in to check out). [source] tags the entry point
     *  (credit-prompt | account). No `&brand=` param: it was speculative ("so
     *  the page can skin itself") and add-credits.html never read one — and
     *  since the 2026-07-30 consolidation the page is one brand anyway. */
    fun addCreditsUrl(context: Context, source: String = "credit-prompt"): String {
        // Amazon Appstore Monetization policy: the app may not facilitate or direct
        // customers to another payment method, "including hyperlinks or QR code".
        // Gating only the CALL SITES is not enough — the URL literal stays compiled
        // into the amazon APK, and the 1.0.15 artifact shipped exactly this string.
        // BuildConfig.FLAVOR is a per-flavor compile-time constant, so this early
        // return lets R8 constant-fold the branch and DELETE the literal below from
        // the amazon build. Same shape that keeps subscribe.html out of that dex.
        // Returns "" on amazon. The three callers (AddCreditsWebQrDialog,
        // CloudActivationDialog, CreditBoundaryUi) are each already amazon-gated at
        // their own entry points, so this should be unreachable there — but "should be
        // unreachable" is the assumption that put this string in the artifact in the
        // first place, so CloudDialogScaffold.showQr() also refuses a blank URL with a
        // loud DROP: marker rather than rendering a QR of "".
        // D-516: Dashie Kids too - KIDS_APP is a compile-time constant, so R8 folds this the same way (Play Families
        // and the Kids Category judge the artifact; check-amazon-artifact.py --sinks-only found /add-credits here).
        // INLINE ON PURPOSE - do not share this predicate with the other guard or route it through PurchaseRouting:
        // R8 drops the literal only while the condition is a compile-time constant, and any helper or runtime read
        // (SubscribeUi.kt:24-29) puts the literal back in the dex while the source still reads as guarded.
        // verify-kids-apk check J is the backstop: it scans the ARTIFACT's bytes for the literal, not this symbol.
        if (com.dashieapp.Dashie.BuildConfig.FLAVOR == "amazon" || com.dashieapp.Dashie.BuildConfig.KIDS_APP) return ""
        val isStaging = context.packageName.contains("staging") || context.packageName.contains("local")
        val base = if (isStaging) "https://dev.dashieapp.com" else "https://app.dashieapp.com"
        val prefs = AccountPreferences(context)
        val identity = buildString {
            if (prefs.authUserId.isNotEmpty()) append("&user=${prefs.authUserId}")
            if (prefs.email.isNotEmpty()) append("&email=${prefs.email}")
        }
        return "$base/add-credits.html?source=$source$identity"
    }

    /** Human-readable host shown under the QR (no scheme / query). */
    fun addCreditsDisplayHost(context: Context): String {
        // Gated for the same reason as [addCreditsUrl], and this one matters MORE, not
        // less: it is the string rendered on screen under the QR, so on any flavour it
        // is visible copy naming an external payment page — which is what Amazon's
        // policy actually forbids. It also survived the first version of
        // check-amazon-artifact.py, whose pattern required ".html".
        // D-516: Dashie Kids too - KIDS_APP is a compile-time constant, so R8 folds this the same way (Play Families
        // and the Kids Category judge the artifact; check-amazon-artifact.py --sinks-only found /add-credits here).
        // INLINE ON PURPOSE - do not share this predicate with the other guard or route it through PurchaseRouting:
        // R8 drops the literal only while the condition is a compile-time constant, and any helper or runtime read
        // (SubscribeUi.kt:24-29) puts the literal back in the dex while the source still reads as guarded.
        // verify-kids-apk check J is the backstop: it scans the ARTIFACT's bytes for the literal, not this symbol.
        if (com.dashieapp.Dashie.BuildConfig.FLAVOR == "amazon" || com.dashieapp.Dashie.BuildConfig.KIDS_APP) return ""
        val isStaging = context.packageName.contains("staging") || context.packageName.contains("local")
        return if (isStaging) "dev.dashieapp.com/add-credits" else "app.dashieapp.com/add-credits"
    }

    // CREDITS_RETURN_BASE / creditsReturnUrl removed with CreditCheckoutClient
    // (brand-split T4): they were the success/cancel landing for a checkout the TABLET
    // minted, and the APK no longer transacts — it QRs the web add-credits page, which
    // owns its own return URLs. Nothing else read them.
}
