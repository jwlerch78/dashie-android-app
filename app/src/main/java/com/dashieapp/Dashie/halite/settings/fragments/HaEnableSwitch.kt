package com.dashieapp.Dashie.halite.settings.fragments

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Log
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences

/**
 * "Enable Home Assistant" (`home_assistant.enabled` → [ConnectionPreferences.haEnabled]): what flipping it DOES, in one
 * place. MOVED here (HC 11-12, part C) from SettingsCallbackWiring's toggle interceptor when the row left Advanced for
 * Settings → Smart Home → Connections → Home Assistant ([SmartHomeHaFragment]); no schema row uses the key any more, so
 * the interceptor would have been dead code and the page a second copy.
 *
 *  - ON: set it, then tell JS (sidebar / rotator / photo source picker re-render without a reload).
 *  - OFF: confirm first ("Disable Home Assistant?"), then set it, deactivate an armed screensaver (its settings entry hides
 *    with the advanced controls, so leaving it armed would strand the user), then tell JS.
 */
object HaEnableSwitch {
    private const val TAG = "HaEnableSwitch"

    fun set(activity: Activity, on: Boolean, done: (applied: Boolean) -> Unit) {
        val ctx = activity.applicationContext
        if (on) { apply(ctx, true); done(true); return }
        val view = activity.layoutInflater.inflate(com.dashieapp.Dashie.R.layout.dialog_confirm, null)
        view.findViewById<android.widget.TextView>(com.dashieapp.Dashie.R.id.dialogTitle).text = "Disable Home Assistant?"
        view.findViewById<android.widget.TextView>(com.dashieapp.Dashie.R.id.dialogMessage).text =
            "This hides Home Assistant pages and advanced tablet controls on this device. You can re-enable it any time."
        val dialog = android.app.AlertDialog.Builder(activity).setView(view).setCancelable(true)
            .setOnCancelListener { done(false) }.create()
        dialog.window?.let { w ->
            w.setBackgroundDrawableResource(android.R.color.transparent)
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.6f)
        }
        val cancelBtn = view.findViewById<android.widget.Button>(com.dashieapp.Dashie.R.id.buttonNegative)
        val confirmBtn = view.findViewById<android.widget.Button>(com.dashieapp.Dashie.R.id.buttonPositive)
        cancelBtn.text = "Cancel"; confirmBtn.text = "Disable"
        cancelBtn.setOnClickListener { dialog.dismiss(); done(false) }
        confirmBtn.setOnClickListener { dialog.dismiss(); apply(ctx, false); done(true) }
        dialog.show()
        // D-pad focus default → Cancel (safer for a destructive toggle).
        cancelBtn.isFocusable = true; confirmBtn.isFocusable = true
        cancelBtn.nextFocusRightId = com.dashieapp.Dashie.R.id.buttonPositive
        confirmBtn.nextFocusLeftId = com.dashieapp.Dashie.R.id.buttonNegative
        cancelBtn.post { cancelBtn.requestFocus() }
    }

    private fun apply(ctx: Context, on: Boolean) {
        ConnectionPreferences(ctx).haEnabled = on
        Log.i(TAG, "SMARTHOME_HA_PAGE enable_home_assistant=$on")
        if (!on) deactivateScreensaverIfActive(ctx)
        // ACTION_HA_ENABLED_CHANGED → MainBroadcastManager → `native-settings-changed` in the WebView: the JS listener
        // re-reads getHaConnectionSettings() and rebuilds the layout (HA icon, photo source picker, rotator).
        ctx.sendBroadcast(Intent("com.dashieapp.Dashie.ACTION_HA_ENABLED_CHANGED").setPackage(ctx.packageName))
    }

    private fun deactivateScreensaverIfActive(ctx: Context) {
        val prefs = HalitePreferences(ctx)
        if (prefs.screensaver.screensaverTimeout <= 0) return
        prefs.screensaver.screensaverTimeout = 0
        Log.i(TAG, "🖥️ HA disabled → deactivating screensaver (timeout 0)")
        ctx.sendBroadcast(Intent("com.dashieapp.Dashie.ACTION_SCREENSAVER_SETTINGS_CHANGED").setPackage(ctx.packageName))
    }
}
