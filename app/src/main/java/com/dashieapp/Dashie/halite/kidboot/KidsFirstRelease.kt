package com.dashieapp.Dashie.halite.kidboot

/**
 * Dashie Kids' FIRST RELEASE cut (John 11-19: "for the first release to keep the app simpler ... this stripped down
 * version can be ready to ship sooner with less need to thoroughly test everything while meeting the main requirement
 * of giving kids a place to see their events and complete their tasks").
 *
 * ONE switch for the native half, so putting a surface back is a one-line change here. The web half (no Home screen,
 * the four menu tiles) is dashieapp_staging js/shared/kid-tablet/kid-first-release.js. Read through [KidsSurfaceGate]
 * and the schemas, so it only ever applies in a dashieKids* build; the family app is unchanged.
 */
object KidsFirstRelease {
    /** "Hide the home screen and home icon": the kid strip's Home button. */
    const val HOME_BUTTON = false

    /** "Don't allow locking dashie": the kid lock is treated as no-access (no tile, no chip, never locks). */
    const val KID_LOCK = false

    /** "In settings, hide bedtime and screen sections." Hidden only: values already stored keep applying. */
    const val BEDTIME_SECTION = false
    const val SCREEN_SECTION = false

    /** "Change 'Exit Dashie once' to just 'Exit Dashie' with no subtext." */
    const val EXIT_SUBTITLE = false
}
