package com.dashieapp.Dashie.halite.settings.dialogs

import android.app.Activity
import android.content.Intent
import android.util.Log

/**
 * "No account needed for Home Assistant" — shown first when someone taps Sign In or Create an
 * Account on Settings → Account on a tablet where Home Assistant is set up
 * (`ConnectionPreferences.isHaUrlConfigured`). Copy approved by John, 2026-10-05 (U's mockup).
 *
 * Scope is deliberately the Account page ONLY (John 2026-10-05: *"we are not trying to upsell
 * directly within HA. So we just want this to happen when they try and click sign up or sign in
 * on the account page."*). Every other way into sign-in is unchanged.
 *
 * "Continue to sign in" fires the NORMAL sign-in — the same broadcast these rows sent before the
 * dialog existed (mode=create for Create, none for Sign In), NOT flow=voice. So the tablet waits on
 * "Finish setting up on your phone" exactly as on a non-HA tablet. John, 2026-10-05: *"the only
 * difference between HA and non-HA is the option for an early exit that doesn't start a trial"* —
 * that exit (and the trial question) lives on the web side, not here.
 */
object HaNoAccountDialog {

    private const val TAG = "HaNoAccountDialog"

    const val TITLE = "No account needed for Home Assistant"
    const val MESSAGE = "Dashie works with Home Assistant without an account.\n\n" +
        "Adding an account enables you to use Dashie's cloud-based features such as calendar, " +
        "photos, weather, tasks and cloud voice & AI (beta)."

    /**
     * @param create true for "Create an Account" (sends mode=create), false for "Sign In".
     * @param onContinue runs after the sign-in broadcast — the caller closes Settings.
     */
    fun show(activity: Activity, create: Boolean, onContinue: () -> Unit) {
        Log.i(TAG, "HA_NO_ACCOUNT_DIALOG shown (create=$create)")
        CloudDialogScaffold(activity, TITLE, MESSAGE).apply {
            addButton("Continue to sign in", primary = true) {
                Log.i(TAG, "HA_NO_ACCOUNT_DIALOG continue (create=$create) → normal sign-in")
                activity.sendBroadcast(
                    Intent("com.dashieapp.Dashie.ACTION_DASHIE_SIGN_IN").apply {
                        setPackage(activity.packageName)
                        if (create) putExtra("mode", "create")
                    }
                )
                onContinue()
            }
            addButton("Go Back") {
                Log.i(TAG, "HA_NO_ACCOUNT_DIALOG go back (create=$create)")
            }
        }.show()
    }
}
