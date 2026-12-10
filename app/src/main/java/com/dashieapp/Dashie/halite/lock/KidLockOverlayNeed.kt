package com.dashieapp.Dashie.halite.lock

/**
 * Should the tablet warn a parent that the kid lock needs "Display over other apps"? (A4 Part 1, KS 10-11; John
 * approved the direction 10-11: "a warning plus an Allow action in the parent menu".)
 *
 * WHY IT MATTERS: on Fire OS and Android 14 that permission is the ONLY exemption that lets Dashie come back after a
 * process kill or take the screen back at lock time (BW: the Home-app route is dead on both). Without it the lock
 * silently never re-engages, and nothing told the parent.
 *
 * 🔴 DISPLAY ONLY. This decides whether to SHOW a warning (the Control Center "Kid lock" row and [KidLockSheet]).
 * It must never gate the REPORT of the permission to the account (A4 Part 2): that reports the raw fact whatever the
 * lock mode, or a tablet with the lock off would leave the phone at "Unknown" forever (O, 10-11 - display vs data,
 * the seventh one-value-two-questions case this sprint).
 *
 * Warn while the lock is in use: always, scheduled (inside or outside its window) and an "Unlock for…" that will
 * end. Not for never / not a kid tablet (the overlay then only matters for restart recovery, which Advanced ›
 * Permissions already shows - KS recommendation, O concurred, John to confirm), nor bad-schedule (the row is already
 * an error; that is the thing to fix first).
 *
 * MEASURED on the Fire (KFRAPWI, vc369, 10-11): Fire OS IGNORES the `package:` URI on ACTION_MANAGE_OVERLAY_PERMISSION
 * and opens the full "Display over other apps" LIST, not Dashie's own page. So the copy tells a parent to find Dashie
 * in the list and turn it on; it must not promise "we'll take you there".
 */
object KidLockOverlayNeed {
    const val WARNING = "Needs “Display over other apps”"
    const val SHEET_LINE = "The kid lock needs “Display over other apps” turned on for Dashie, or it can’t come back " +
        "after a restart or take the screen back at lock time. Tap Allow, find Dashie in the list and turn it on."

    private val LOCK_IN_USE = setOf("always", "schedule", "outside-window", "unlock-for")

    /**
     * Can this build be granted "Display over other apps" at all? Not the Dashie Kids STORE build: it does not declare
     * SYSTEM_ALERT_WINDOW (John 10-23, D-A: the kid lock is in-app only for v1), so every warning and every Allow would
     * send a parent to a switch Dashie is not in. One seam for all three surfaces (the Parents alert, the lock sheet,
     * the Control Center card). A var so one JVM can test both.
     */
    @Volatile
    internal var overlayGrantable: Boolean = !com.dashieapp.Dashie.BuildConfig.KIDS_STORE_BUILD

    /** Pure. [reason] = [KidLockState.Verdict.reason]; [canDraw] = BackgroundLaunchExemption.canDrawOverlays. */
    fun needsOverlay(reason: String?, canDraw: Boolean): Boolean = overlayGrantable && !canDraw && reason in LOCK_IN_USE
}
