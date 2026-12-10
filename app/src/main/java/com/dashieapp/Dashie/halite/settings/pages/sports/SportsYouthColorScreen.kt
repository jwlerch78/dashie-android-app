package com.dashieapp.Dashie.halite.settings.pages.sports

import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment
import com.dashieapp.Dashie.halite.settings.schemas.SportsYouthColorSchema
import com.dashieapp.Dashie.halite.settings.schemas.SportsYouthSchema
import com.dashieapp.Dashie.halite.sidebar.dialogs.DialogHelper

/**
 * The youth team's color screen on a D-pad (John, 2026-09-14; O -79 approved `staging 8f5a47d7d`): a palette to pick
 * from, plus "Other color…" for a typed code. Both write the draft through the ONE value-provider key
 * [SportsYouthColorSchema.keyFor] — the same setter the text row used — so `toDraftJson` → `saveYouthTeam` is unchanged and
 * JS remains the only validator of a hex. Native decides no color rule.
 */
internal fun SettingsActivity.showYouthColorScreen(field: String) {
    if (field != SportsYouthSchema.FIELD_MAIN && field != SportsYouthSchema.FIELD_SECOND) {
        Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH color screen for unknown field '$field' — not opened")
        return
    }
    val key = SportsYouthColorSchema.keyFor(field)
    val fragment = SchemaSettingsFragment.create(
        schemaProvider = {
            SportsYouthColorSchema.createColorScreen(field, schemaContext.valueProvider.getString(key) ?: "")
        },
        valueProvider = schemaContext.valueProvider,
        callbackRegistry = schemaContext.callbackRegistry,
        navigationCallback = { target ->
            val pick = SportsYouthColorSchema.parsePickColor(target)
            when {
                pick != null -> {
                    if (pick.field != field) {
                        Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH pick for field '${pick.field}' on the '$field' screen — ignored")
                    } else {
                        schemaContext.valueProvider.setString(key, pick.hex)
                        Log.i(TAG_YOUTH, "SPORTS-YOUTH: color $field = '${pick.hex.ifEmpty { "none" }}' picked")
                        supportFragmentManager.popBackStack()
                        refreshSportsScreens()
                    }
                    true
                }
                target == SportsYouthSchema.NAV_COLOR_OTHER_PREFIX + field -> { showYouthColorCodeDialog(field); true }
                target.startsWith(SportsYouthSchema.NAV_PICK_COLOR_PREFIX) -> {
                    Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH unreadable color pick '$target' — ignored"); true
                }
                else -> false
            }
        }
    )
    showFragment(fragment, "sports_youth_color")
}

/** "Other color…": the typed code, in the same `dialog_input` the text rows use; OK writes the key and closes the screen. */
private fun SettingsActivity.showYouthColorCodeDialog(field: String) {
    val key = SportsYouthColorSchema.keyFor(field)
    val current = schemaContext.valueProvider.getString(key) ?: ""
    val dialogView = layoutInflater.inflate(R.layout.dialog_input, null)
    dialogView.findViewById<TextView>(R.id.dialogTitle).text =
        if (field == SportsYouthSchema.FIELD_SECOND) "Second color — a code like #FFB612" else "Main color — a code like #1E88E5"
    val input = dialogView.findViewById<EditText>(R.id.dialogInput)
    input.hint = "#1E88E5"
    if (current.isNotEmpty()) {
        input.setText(current)
        input.setSelection(current.length)
    }
    val dialog = android.app.AlertDialog.Builder(this).setView(dialogView).setCancelable(true).create()
    dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
    dialogView.findViewById<Button>(R.id.buttonNegative).setOnClickListener { dialog.dismiss() }
    dialogView.findViewById<Button>(R.id.buttonPositive).setOnClickListener {
        val entered = input.text.toString().trim()
        schemaContext.valueProvider.setString(key, entered)
        Log.i(TAG_YOUTH, "SPORTS-YOUTH: color $field = '${entered.ifEmpty { "none" }}' typed")
        dialog.dismiss()
        supportFragmentManager.popBackStack()
        refreshSportsScreens()
    }
    dialog.show()
    DialogHelper.applyImmersiveModeToDialog(dialog)
}
