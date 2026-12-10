package com.dashieapp.Dashie.halite.settings

import android.app.Activity
import android.content.Context
import android.content.Intent

/**
 * Where Settings returns when it closes, declared by the CALLER at launch (Thread A s198, O -12 approved
 * `staging c254bf313`).
 *
 * The Control Center and the JS bridge launcher share MainActivity's `settingsActivityLauncher`, and
 * Settings closed with RESULT_REOPEN_CC for both — so Settings opened from the dashboard (the header
 * chooser's "Change default theme", the TV calendar focus overlay, the rotator menu) put the Control
 * Center up on the first Back. A dashboard caller now says so in the Intent, and Settings returns
 * RESULT_CLOSE_NO_CC, whose MainActivity branch hides the Control Center (a no-op when it is not showing).
 * The Control Center's own launch carries no extra and is unchanged.
 */
object SettingsReturnTarget {

    const val EXTRA_RETURN_TO_DASHBOARD = "return_to_dashboard"

    /** The Settings Intent for a caller on the dashboard. */
    fun dashboardIntent(context: Context, page: String): Intent =
        Intent(context, SettingsActivity::class.java)
            .putExtra("navigate_to", page)
            .putExtra(EXTRA_RETURN_TO_DASHBOARD, true)

    /** The result Settings closes with for [intent]. */
    fun closeResult(intent: Intent?): Int =
        if (returnsToDashboard(intent) || kidsApp()) SettingsActivity.RESULT_CLOSE_NO_CC else SettingsActivity.RESULT_REOPEN_CC

    /**
     * Call first in onCreate: SettingsActivity's denied PIN, feature gate and missing-page exits `finish()`
     * without a result, and MainActivity shows the Control Center for RESULT_CANCELED. Only a dashboard
     * launch is marked, so the Control Center path keeps exactly the result it had.
     */
    fun markEntry(activity: Activity) {
        if (returnsToDashboard(activity.intent) || kidsApp()) activity.setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
    }

    /** Dashie Kids has no Control Center (KidsSurfaceGate), so Settings always returns to the kid view. */
    private fun kidsApp() = com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate.refuseControlCenter()

    private fun returnsToDashboard(intent: Intent?) =
        intent?.getBooleanExtra(EXTRA_RETURN_TO_DASHBOARD, false) == true
}
