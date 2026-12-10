package com.dashieapp.Dashie.halite.billing

import android.app.Activity
import android.util.Log
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.widgets.NativeWidgetVisibilityGate

/**
 * NO-OP side of the trial-UI seam: the Dashie Kids flavors only (D-516, O 10-26 ruling (d)).
 *
 * Dashie Kids sells nothing (John 10-16), and the trial-expired modal is a subscribe surface. EditionSeams never builds
 * it in Kids, but `-keep class com.dashieapp.Dashie.halite.** { *; }` (proguard-rules.pro:72) kept the impl, its lambda
 * classes and - the resource shrinker running in SAFE mode, where tools:discard loses - its layout in the Kids artifact
 * (scans #5-#7). So the impl and its two layouts live in src/trialUiImpl and the Kids flavors compile THIS: the strings
 * are absent rather than unreachable. Same idiom as src/creditsStub.
 *
 * API identical to the impl on purpose: EditionSeams is shared, so a mismatch fails the Kids compile loudly, and every
 * D-516 scan builds both Kids flavors - that build is the API check. This file must never name a layout resource (the layouts are impl-only).
 */
class TrialExpiredOverlayManager(
    @Suppress("UNUSED_PARAMETER") activity: Activity,
    @Suppress("UNUSED_PARAMETER") halitePrefsProvider: () -> HalitePreferences?,
    @Suppress("UNUSED_PARAMETER") visibilityGate: NativeWidgetVisibilityGate? = null
) {
    init { Log.w(TAG, "DROP: KIDSAPP trial-expired modal built in Dashie Kids - this flavor has no trial UI, nothing shows") }

    fun refresh() { Log.w(TAG, "DROP: KIDSAPP trial-expired modal refresh in Dashie Kids - nothing shows") }

    private companion object { const val TAG = "TrialExpiredOverlay" }
}
