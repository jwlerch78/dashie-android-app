package com.dashieapp.Dashie.halite.settings.pages.family

import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.preferences.GeneralPreferences
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.travel.HomeAddressClient

/**
 * "Home Address" on the Family page — the ORIGIN for drive time and "leave by" on the sports event cards.
 *
 * John, 2026-09-19: *"use family zip and let's add a home address section to settings as part of this. I
 * think we have it in locations widget functionality, but we should expose it in normal settings without
 * that turned on."* So it lives beside Zip Code, not on the gps-gated Locations page.
 *
 * ── WHY THERE IS A CONFIRMATION STEP ──────────────────────────────────────────────────────────────────────
 * 🔴 A MIS-GEOCODED ADDRESS IS SILENT AND PERMANENT. It does not error; it just measures every drive from
 * the wrong place forever, and no screen ever says so. Pressing Save therefore geocodes first and shows
 * what the address RESOLVED TO ("Found: 14720 Ed Radice Dr, Tampa, FL 33626"). That moment is the only
 * chance the household gets to notice.
 *
 * ── AND WHY VERIFICATION NEVER BLOCKS THE SAVE ────────────────────────────────────────────────────────────
 * An unreachable function, an expired token, a kiosk with no account: none of those mean the typed address
 * is wrong, and none of them may stop a parent editing a setting. Those cases save the text as typed and
 * say plainly that drive times fall back to the family ZIP until it resolves — which is simply the
 * behaviour of a household that has not set an address at all.
 *
 * Separate file rather than more of `FamilySettings.kt`, which is already 711 lines against a 600 max.
 */
internal fun SettingsActivity.showEditHomeAddressDialog() {
    val generalPrefs = GeneralPreferences(this)
    val current = generalPrefs.homeAddress

    val input = android.widget.EditText(this)
    input.setText(current)
    input.hint = "1234 Oak St, Tampa, FL 33647"
    input.setPadding(48, 32, 48, 16)

    // The line that carries the whole point of the dialog: what the geocoder made of what was typed.
    val status = android.widget.TextView(this)
    status.setPadding(48, 0, 48, 24)
    status.textSize = 14f
    status.text = if (current.isEmpty()) {
        "Used to work out drive time and when to leave for games. Without it, drives are measured from your zip code."
    } else ""

    val dialogView = layoutInflater.inflate(R.layout.dialog_confirm, null)
    dialogView.findViewById<android.widget.TextView>(R.id.dialogTitle).text = "Home Address"
    val messageView = dialogView.findViewById<android.widget.TextView>(R.id.dialogMessage)
    val container = messageView?.parent as? android.view.ViewGroup
    if (container != null && messageView != null) {
        val idx = container.indexOfChild(messageView)
        container.removeView(messageView)
        // 🔴 ONE child, not two. `dialog_confirm`'s message sits inside a ScrollView, and a
        // ScrollView hosts exactly one direct child — adding the input and the status line
        // separately threw `IllegalStateException: ScrollView can host only one direct child`
        // the instant the row was tapped (crash on John's Samsung, 2026-09-25, HomeAddressDialog.kt:54).
        //
        // The Zip Code dialog this was modelled on adds a SINGLE view, which is why it never hit
        // this and why the pattern looked safe to copy. Anything that needs two views here has to
        // bring its own container.
        val stack = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(input)
            addView(status)
        }
        container.addView(stack, idx)
    }

    val dialog = android.app.AlertDialog.Builder(this)
        .setView(dialogView)
        .setCancelable(true)
        .create()
    dialog.window?.apply {
        setBackgroundDrawableResource(android.R.color.transparent)
        addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        attributes = attributes?.apply { dimAmount = 0.5f }
    }

    dialogView.findViewById<android.widget.Button>(R.id.buttonNegative).apply {
        text = "Cancel"
        setOnClickListener { dialog.dismiss() }
    }

    val saveButton = dialogView.findViewById<android.widget.Button>(R.id.buttonPositive)
    // Two presses, deliberately: the first CHECKS, the second COMMITS what was shown. `pendingSave` is
    // what makes the second press mean "yes, that place" rather than "check it again".
    var pendingSave = false
    saveButton.apply {
        text = "Check"
        setOnClickListener {
            val typed = input.text.toString().trim()

            // Clearing the field is a legitimate edit — there is nothing to verify, so it commits at once.
            if (typed.isEmpty()) {
                commitHomeAddress(generalPrefs, "")
                dialog.dismiss()
                return@setOnClickListener
            }
            if (pendingSave) {
                commitHomeAddress(generalPrefs, typed)
                dialog.dismiss()
                return@setOnClickListener
            }

            isEnabled = false
            text = "Checking…"
            status.text = ""
            HomeAddressClient.verify(typed) { result ->
                runOnUiThread {
                    isEnabled = true
                    when (result) {
                        is HomeAddressClient.Result.Found -> {
                            status.text = "Found: ${result.label}\n\nSave if that is right."
                            text = "Save"
                            pendingSave = true
                        }
                        is HomeAddressClient.Result.NotFound -> {
                            // Not a refusal — they may know the address better than the geocoder does.
                            status.text = "We could not find that address. Check it, or save it as typed."
                            text = "Save anyway"
                            pendingSave = true
                        }
                        is HomeAddressClient.Result.Unverified -> {
                            status.text = "Could not check the address right now. It will be saved as " +
                                "typed; drive times use your zip code until it resolves."
                            text = "Save anyway"
                            pendingSave = true
                        }
                    }
                }
            }
        }
    }

    // 🔒 A GATE READS THIS (dashieapp_staging `npm run lint:home-address-confirm`, contract row 186): it finds
    // the flag guarding `commitHomeAddress(…, typed)` and requires afterTextChanged to set it false. Renaming
    // the flag is fine; renaming commitHomeAddress or moving the reset out of afterTextChanged turns it red —
    // update the gate with it. The phone editor (home-address-confirm.js) holds the same rule.
    // Editing after a check invalidates the confirmation: the next press must check the NEW text, or a
    // parent could confirm one address and save a different one.
    input.addTextChangedListener(object : android.text.TextWatcher {
        override fun afterTextChanged(s: android.text.Editable?) {
            if (pendingSave) {
                pendingSave = false
                saveButton.text = "Check"
                status.text = ""
            }
        }
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
    })

    dialog.show()
}

/**
 * Write it natively AND into the webapp's settings store, the same two-sided save the Zip Code dialog does
 * (`FamilySettings.showEditFamilyZipDialog`). The native write is what this screen reads back; the JS write
 * is what reaches `user_settings`, which is where the `event-travel` function looks for it.
 */
private fun SettingsActivity.commitHomeAddress(generalPrefs: GeneralPreferences, address: String) {
    generalPrefs.homeAddress = address
    val escaped = address.replace("\\", "\\\\").replace("'", "\\'")
    SettingsActivity.webViewRef?.get()?.let { wv ->
        wv.post {
            wv.evaluateJavascript(
                """
                (async () => {
                    try {
                        if (window.DashieNative && window.DashieNative.setHomeAddress) {
                            window.DashieNative.setHomeAddress('$escaped');
                        }
                        if (window.settingsStore) {
                            window.settingsStore.set('family.homeAddress', '$escaped');
                            await window.settingsStore.save();
                        }
                    } catch (e) {
                        console.error('[Dashie] Failed to save home address', e);
                    }
                })()
                """.trimIndent(),
            ) {
                runOnUiThread {
                    supportFragmentManager.fragments.filterIsInstance<
                        com.dashieapp.Dashie.halite.settings.schema.SchemaSettingsFragment>()
                        .forEach { frag -> frag.refresh() }
                }
            }
        }
    }
}
