package com.dashieapp.Dashie.halite.lock

/**
 * What the "you can't leave" toast says when a swipe for the nav bar is blocked (ImmersiveModeController.onNavBarBlocked).
 *
 * Two locks block that swipe, and they unlock in different places:
 *  - the dashboard's Lock to app - its unlock is in the side menu;
 *  - the kid lock on a kid tablet - there is NO unlock in the side menu. A parent unlocks it from the Dashie app on
 *    their phone (Devices › the tablet › Lock), or leaves once through Parents › PIN › Exit Dashie (KidTabletParentSchema).
 * John 10-13: on the locked Fire the toast said "unlock in side menu" - "That's not accurate in this scenario."
 *
 * 🔴 The Parents clause is said ONLY when Parents asks a PIN (O 10-13). With no household PIN, KidPinGate lets anyone
 * through ("no household PIN set") and the parent page's Exit works, so "tap Parents" would be instructions for the KID.
 * [parentsAsksPin] must be the gate's own condition - `KidPinGate.asksPin` (D-307: false while the PIN is not received) - so the message is
 * never more capable than the lock behind it. Pure, so the choice is tested without Android.
 */
object LockedToast {
    const val DASHBOARD = "App is locked → unlock in side menu"
    const val KID = "Dashie is locked. A parent can unlock it from the Dashie app."
    const val KID_WITH_PIN = "Dashie is locked. A parent can unlock it from the Dashie app, or tap Parents and enter the PIN."

    /** The kid lock's message is a large bottom bar (LockedNoticeBar, John 10-13); the dashboard lock keeps the toast. */
    fun useBar(kidLocked: Boolean): Boolean = kidLocked

    fun text(kidLocked: Boolean, parentsAsksPin: Boolean): String = when {
        !kidLocked -> DASHBOARD
        parentsAsksPin -> KID_WITH_PIN
        else -> KID
    }
}
