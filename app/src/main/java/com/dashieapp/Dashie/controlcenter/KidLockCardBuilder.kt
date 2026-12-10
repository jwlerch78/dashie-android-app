package com.dashieapp.Dashie.controlcenter

import com.dashieapp.Dashie.halite.lock.KidLockController
import com.dashieapp.Dashie.halite.lock.KidLockOverlayNeed
import com.dashieapp.Dashie.halite.lock.KidLockState

/**
 * The Control Center "Kid lock" row (B2 step 5, KS; John 10-09 Q1). Own file for the same reason as [buildSportsCard]:
 * [ControlCenterStateProvider] sits at its size budget. Tapping it opens the kid lock sheet ("open-kid-lock", an
 * early branch in ControlCenterOverlay.handleCardClick), the same sheet as the kid chip.
 *
 * Null (no row) unless this is a kid tablet: the controller's verdict already knows (`not-kid-tablet`), so there is
 * no second kid-tablet test here. ON = locked, WARN = unlocked for a while, OFF = not locked.
 *
 * A4 (KS 10-11): with the lock in use and "Display over other apps" off, the row is WARN and says so - the lock
 * cannot come back after a restart without it ([KidLockOverlayNeed]). [canDraw] is passed by the caller, which has a
 * Context (BackgroundLaunchExemption.canDrawOverlays).
 */
internal fun buildKidLockCard(
    v: KidLockState.Verdict? = KidLockController.verdict(),
    summary: String = KidLockController.summary(),
    canDraw: Boolean = true,
): ControlCenterCard? {
    // no-access: the account is not in the lock's cohort (AlphaSurfaces.kidLock, John 10-15), so no row at all.
    if (v == null || v.reason == "not-kid-tablet" || v.reason == KidLockState.NO_ACCESS) return null
    if (KidLockOverlayNeed.needsOverlay(v.reason, canDraw)) {
        return ControlCenterCard("kid-lock", "Kid lock", CardStatus.WARN, KidLockOverlayNeed.WARNING, "open-kid-lock")
    }
    val status = when {
        v.locked -> CardStatus.ON
        v.reason == "unlock-for" -> CardStatus.WARN
        v.reason == "bad-schedule" -> CardStatus.ERROR
        else -> CardStatus.OFF
    }
    return ControlCenterCard("kid-lock", "Kid lock", status, summary, "open-kid-lock")
}
