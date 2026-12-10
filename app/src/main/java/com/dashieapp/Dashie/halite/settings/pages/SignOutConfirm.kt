package com.dashieapp.Dashie.halite.settings.pages

import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.SettingsActivity

/** The Account page's sign-out confirm, unchanged from before the move. */
internal const val ACCOUNT_SIGN_OUT_MESSAGE = "Sign out of your Dashie account? The device will return to kiosk mode."

/** Dashie Kids: a signed-out Kids tablet stays a kid tablet by build and goes to the sign-in page (A4), not kiosk. */
internal const val KIDS_SIGN_OUT_MESSAGE = "Sign out of Dashie Kids? This tablet goes back to the sign-in screen."

/**
 * The ONE sign-out confirm (`ext:sign_out`). Moved verbatim out of [createAccountFragment] (KS 10-17) so the Account
 * page and Dashie Kids' Tablet settings share it; only [message] differs. Confirm → clear cookies, broadcast
 * ACTION_DASHIE_SIGN_OUT, close Settings without re-showing the Control Center.
 */
internal fun SettingsActivity.confirmSignOut(message: String) {
    val dialogView = layoutInflater.inflate(R.layout.dialog_confirm, null)
    dialogView.findViewById<android.widget.TextView>(R.id.dialogTitle).text = "Sign Out"
    dialogView.findViewById<android.widget.TextView>(R.id.dialogMessage).text =
        message

    val dialog = android.app.AlertDialog.Builder(this)
        .setView(dialogView)
        .setCancelable(true)
        .create()
    dialog.window?.let { w ->
        w.setBackgroundDrawableResource(android.R.color.transparent)
        // Explicit dim — without this, the dialog renders flat
        // on top of the SettingsActivity content with no visual
        // separation, looking like part of the settings page.
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w.setDimAmount(0.6f)
    }

    val negativeBtn = dialogView.findViewById<android.widget.Button>(R.id.buttonNegative)
    negativeBtn.setOnClickListener { dialog.dismiss() }
    val positiveBtn = dialogView.findViewById<android.widget.Button>(R.id.buttonPositive)
    positiveBtn.apply {
        text = "Sign Out"
        setOnClickListener {
            dialog.dismiss()
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            sendBroadcast(
                android.content.Intent("com.dashieapp.Dashie.ACTION_DASHIE_SIGN_OUT").apply {
                    setPackage(packageName)
                }
            )
            setResult(SettingsActivity.RESULT_CLOSE_NO_CC)
            finish()
        }
    }

    dialog.show()
    // Item 21: focus the Cancel button on open so d-pad
    // immediately operates on the dialog (no hidden first-
    // press needed to land focus). Cancel is the safer
    // default for a destructive action.
    //
    // isFocusable (not isFocusableInTouchMode): d-pad devices
    // run in non-touch mode where isFocusable + requestFocus()
    // is enough. Setting isFocusableInTouchMode makes the
    // FIRST tap on a touchscreen only grab focus — the click
    // lands on the second tap. Leaving it off gives touch
    // devices a normal single-tap activation.
    negativeBtn.isFocusable = true
    positiveBtn.isFocusable = true
    negativeBtn.nextFocusRightId = R.id.buttonPositive
    positiveBtn.nextFocusLeftId = R.id.buttonNegative
    negativeBtn.post { negativeBtn.requestFocus() }
}
