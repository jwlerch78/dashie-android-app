package com.dashieapp.Dashie.halite.lock

import android.util.Log

/**
 * When a household PIN that has NOT been received yet denies a grown-up (D-307, KS-STRUCTURE-d307-android-pin-tristate-
 * 20261018.md §3, O accepted 10-18).
 *
 * The family app in FULL mode loads its JS from Vercel, so a new APK can run OLD JS. Old JS never sends "" for a
 * household that never set a PIN, so its tablet stays [PinState.NOT_RECEIVED] for good. Denying there would lock every
 * grown-up out of the parent area on shipped software - worse than the hole being fixed. So NOT_RECEIVED denies only:
 *  - in the Dashie Kids app (`BuildConfig.KIDS_APP`): one artifact, its JS is APK-served, the two cannot skew;
 *  - or once THIS process's page has announced it speaks the protocol ([announce], `DashieNative.householdPinProtocol`).
 * Otherwise: today's through, with a loud DROP that names the runtime.
 *
 * 🔴 PURELY ADDITIVE AND ONE-WAY (O): a page that predates the announcement never calls it and silently gets
 * legacy-through. Nothing new is ever required of an old page; the ABSENCE of an announcement must never mean anything
 * new. And the announcement is never deferred to a cloud read (O 10-18): that would leave the hole open in exactly
 * the runtime where the child is standing.
 *
 * The JS side announces at settings-store.js module load (U). It runs before the family picker draws only because
 * core-initializer.js imports settings.js STATICALLY (comment at that import).
 */
object HouseholdPinProtocol {
    private const val TAG = "KidPinGate"
    const val VERSION = 1

    @Volatile private var announced = false

    /** Last page source seen by the PIN bridge, for the DROP's runtime= ([com.dashieapp.Dashie.halite.diagnostics.ProvenanceReporter]). */
    @Volatile var lastPageSource: String = "unknown"

    /** Overridable for tests; the Kids app flavors are the only bundled-JS runtime that holds a household PIN. */
    @Volatile internal var kidsApp: () -> Boolean = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }

    /** `DashieNative.householdPinProtocol(version)`. Unknown versions are refused loudly, never honored. */
    fun announce(version: Int) {
        if (version != VERSION) {
            Log.w(TAG, "DROP: KIDPIN unknown protocol v=$version (this app speaks v=$VERSION) - not enforcing for it")
            return
        }
        if (!announced) Log.i(TAG, "KIDPIN: page announced household PIN protocol v=$version (source=$lastPageSource)")
        announced = true
    }

    /** Does NOT_RECEIVED deny here? */
    fun enforcing(): Boolean = kidsApp() || announced

    /** Which runtime a KIDPIN line fired in: `kids-app`, or `family-<page source>` (vercel-staging, kiosk-overlay, …). */
    fun runtime(): String = if (kidsApp()) "kids-app" else "family-$lastPageSource"

    internal fun resetForTest() {
        announced = false
        lastPageSource = "unknown"
        kidsApp = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }
    }
}
