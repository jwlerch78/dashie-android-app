package com.dashieapp.Dashie.halite.billing

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.dashieapp.Dashie.R

/**
 * "Enter promo code" — [PromoCodeClient.CODE_LENGTH] characters (letters or digits since 2026-09-17),
 * auto-submitting on the last one.
 *
 * Structure deliberately mirrors `LockDialogs.showPinInputDialog`: a 1dp off-screen [EditText]
 * holding the real text, boxes that only DISPLAY it, and submit-on-length rather than an OK button.
 * ⚠️ The one deliberate divergence is `inputType` — **capitalised TEXT, not number**. A numeric
 * keyboard cannot enter characters, and on a TV remote it fails without ever looking broken.
 *
 * @param onRedeemed invoked on the UI thread after a SUCCESSFUL redemption, so the caller can
 *        refresh whatever it is showing (the Account row, or the trial-expired overlay, which
 *        should dismiss — the household is no longer expired).
 */
class PromoCodeDialog(
    private val activity: Activity,
    private val surface: String,
    private val jwtProvider: () -> String,
    private val deviceIdProvider: () -> String? = { null },
    private val stableDeviceIdProvider: () -> String? = { null },
    private val onRedeemed: (PromoCodeClient.Outcome) -> Unit,
) {
    companion object {
        private const val TAG = "PromoCode"

        /**
         * One box per character, added to [container]. The count comes from [PromoCodeClient.CODE_LENGTH],
         * not the layout, so the length is written down once on this side.
         */
        internal fun inflateLetterBoxes(inflater: LayoutInflater, container: LinearLayout): List<TextView> {
            val last = PromoCodeClient.CODE_LENGTH - 1
            return List(PromoCodeClient.CODE_LENGTH) { i ->
                val box = inflater.inflate(R.layout.item_promo_letter_box, container, false) as TextView
                if (i == last) (box.layoutParams as LinearLayout.LayoutParams).marginEnd = 0
                container.addView(box)
                box
            }
        }
    }

    fun show() {
        val view = activity.layoutInflater.inflate(R.layout.dialog_promo_code, null)

        val letters = inflateLetterBoxes(activity.layoutInflater, view.findViewById(R.id.codeContainer))
        val hidden = view.findViewById<EditText>(R.id.hiddenCodeInput)
        hidden.filters = arrayOf(InputFilter.LengthFilter(PromoCodeClient.CODE_LENGTH))
        val error = view.findViewById<TextView>(R.id.textError)
        val progress = view.findViewById<ProgressBar>(R.id.progress)
        val cancel = view.findViewById<Button>(R.id.buttonCancel)

        val dialog = AlertDialog.Builder(activity)
            .setView(view)
            .setCancelable(true)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        view.findViewById<LinearLayout>(R.id.codeContainer).setOnClickListener {
            hidden.requestFocus(); showKeyboard(hidden)
        }
        dialog.setOnShowListener { hidden.requestFocus(); showKeyboard(hidden) }
        cancel.setOnClickListener { dialog.dismiss() }

        var submitting = false

        // The box that takes the NEXT letter is highlighted while the hidden input has focus
        // (promo_letter_box's activated state). Without it the dialog showed identical grey
        // boxes and nothing said where typing would go (John, Fire TV, 2026-09-13).
        fun highlight(textLength: Int, focused: Boolean) {
            val active = if (focused && !submitting) minOf(textLength, letters.size - 1) else -1
            letters.forEachIndexed { i, box -> box.isActivated = i == active }
        }
        hidden.setOnFocusChangeListener { _, hasFocus -> highlight(hidden.text.length, hasFocus) }

        hidden.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val text = (s?.toString() ?: "").uppercase()
                letters.forEachIndexed { i, box -> box.text = text.getOrNull(i)?.toString() ?: "" }
                highlight(text.length, hidden.hasFocus())

                // Typing again clears the previous refusal — leaving it up makes a fresh attempt
                // look like it failed instantly.
                if (text.isNotEmpty() && error.visibility == View.VISIBLE) error.visibility = View.GONE

                if (text.length < PromoCodeClient.CODE_LENGTH || submitting) return
                submitting = true
                highlight(text.length, focused = false)
                hidden.isEnabled = false
                progress.visibility = View.VISIBLE
                hideKeyboard(hidden)

                PromoCodeClient.redeem(
                    jwt = jwtProvider(),
                    code = text,
                    surface = surface,
                    deviceId = deviceIdProvider(),
                    stableDeviceId = stableDeviceIdProvider(),
                ) { outcome ->
                    activity.runOnUiThread {
                        progress.visibility = View.GONE
                        if (outcome.redeemed) {
                            // The dialog STAYS, turned into the success state, and OK closes it.
                            // It used to dismiss at once, so a good code looked identical to a
                            // cancelled one (PC s2, 2026-09-13). The caller's refresh runs now,
                            // behind the success state, so the page is current when OK is pressed.
                            showSuccess(view, dialog, outcome)
                            onRedeemed(outcome)
                        } else {
                            // 🔴 The SERVER's message, verbatim. Never a locally-derived string:
                            // the copy is deliberately blurred on whether a code exists, and a
                            // Kotlin message table would leak the distinction back.
                            error.text = outcome.message
                            error.visibility = View.VISIBLE
                            // Let them try again: clear the boxes and re-arm.
                            submitting = false
                            hidden.isEnabled = true
                            hidden.setText("")
                            hidden.requestFocus()
                            showKeyboard(hidden)
                        }
                    }
                }
            }
        })

        dialog.show()
        Log.i(TAG, "promo dialog shown (surface=$surface)")
    }

    /**
     * The success state: the same three lines as the web wizard's success screen (John, 2026-09-13)
     * — the code's heading, the server's day line in orange, then the campaign's own sentence.
     * 🔴 All three are SERVER copy, rendered verbatim. The only local string is the heading fallback,
     * reached only from a function older than `success_title`.
     */
    private fun showSuccess(view: View, dialog: AlertDialog, outcome: PromoCodeClient.Outcome) {
        listOf(R.id.dialogTitle, R.id.dialogSubtitle, R.id.codeContainer, R.id.textError,
            R.id.progress, R.id.buttonCancel).forEach { view.findViewById<View>(it).visibility = View.GONE }

        view.findViewById<TextView>(R.id.successTitle).text = outcome.successTitle ?: "Promo code applied"
        view.findViewById<TextView>(R.id.successHighlight).text = outcome.message
        view.findViewById<TextView>(R.id.successBody).apply {
            text = outcome.successMessage.orEmpty()
            visibility = if (outcome.successMessage == null) View.GONE else View.VISIBLE
        }
        view.findViewById<View>(R.id.successContainer).visibility = View.VISIBLE
        view.findViewById<Button>(R.id.buttonOk).apply {
            setOnClickListener { dialog.dismiss() }
            // D-pad: focus lands on the one control, so a remote's centre press closes the dialog.
            requestFocus()
        }
        // The heading TEXT, not a flag: the server resolves the default itself ("Promo Code Success!"),
        // so a `customTitle=true` flag was true on every redeem and said nothing. The text says which
        // case this was. `title=null` means a function older than `success_title`.
        Log.i(TAG, "promo success shown (surface=$surface, title=${outcome.successTitle?.let { "\"$it\"" }}, body=${outcome.successMessage != null})")
    }

    private fun showKeyboard(v: View) {
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard(v: View) {
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(v.windowToken, 0)
    }
}
