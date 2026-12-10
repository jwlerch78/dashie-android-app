package com.dashieapp.Dashie.halite.settings.dialogs

import android.app.Activity
import android.app.AlertDialog
import android.util.Log
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.pages.sports.pushTeamCalendarOnToJs
import com.dashieapp.Dashie.halite.sidebar.dialogs.DialogHelper

/**
 * "Put the Oilers games on your calendar too?" — the ADD ask, native half.
 *
 * ⚖️ John, 2026-11-18, verbatim and complete: *"I think an ask before putting the events on the calendar
 * makes sense. We can skip the sportsconnect link."*
 *
 * 🔴 NOTHING HAS REACHED GOOGLE WHEN THIS OPENS, and that ordering is the entire feature. Following a team
 * used to subscribe IMMEDIATELY — a Google write plus a scope prompt — so a dialog afterwards was a
 * notification about something already done. 📌 John's original complaint: *"about 20 seconds later it
 * said it was adding the edmonton oilers to the calendar."* `SportsSettings.toggleSportsTeam` now sets
 * `calendarHidden` on a new follow (B15), so this is a real question.
 *
 * 🔴 WHICH MAKES THIS THE MIRROR OF [UnfavoriteCalendarPrompt] WITH THE DEFAULT INVERTED, and the
 * difference decides the button wiring. There, the destructive act had already happened and BOTH the
 * dismissal and "Keep them" had to be handled (they differ in what was remembered). Here the safe state
 * is where we start: **"Just follow" and a dismissal are already true, so neither dispatches anything.**
 * Only the accept acts. ⚠️ Do not copy that file's reasoning about dismissals — only its shape.
 *
 * ⚠️ [possessive] IS BORROWED FROM [EventThemePrompt], NOT RE-IMPLEMENTED, exactly as the remove prompt
 * borrows it: nearly every US pro team name is plural, so a flat `+ "'s"` gives "Buccaneers's". Row 158
 * already mirrors that rule and a third copy is a third place for it to drift.
 *
 * 🔴 THE COPY IS A HAND-MIRROR OF `ADD_ASK` IN `js/shared/sports/favorite-level.js` AND IS GATED.
 * `lint:add-prompt-copy` compares both halves of the title, both halves of the body, and the two buttons.
 * Changing a word here REQUIRES the same edit there in the same commit, or the gate reds.
 * ⚠️ Note the asymmetry inside the strings, which is deliberate and easy to "tidy" wrongly: the TITLE
 * interpolates the team name RAW (*"the Oilers games"*) while the BODY uses the POSSESSIVE
 * (*"the Oilers' schedule"*). Making them consistent breaks one of the two sentences.
 */
object AddToCalendarPrompt {

    private const val TAG = "AddToCalPrompt"

    /** When the dispatch does not go out. Same sentence the other two prompts use. */
    const val UNREACHABLE = "Couldn't reach the dashboard — no change saved"

    fun title(teamName: String?): String =
        if (teamName.isNullOrBlank()) "Put this team's games on your calendar too?"
        else "Put the $teamName games on your calendar too?"

    fun body(teamName: String?): String =
        if (teamName.isNullOrBlank()) "Dashie can add the schedule to your Google account as its own calendar."
        else "Dashie can add ${EventThemePrompt.possessive(teamName)} schedule to your Google account as " +
            "its own calendar."

    /** The decline. 🔴 NOT "Cancel" — the follow already happened and only the calendar is in question. */
    const val DECLINE = "Just follow"

    const val ACCEPT = "Add to calendar"

    /**
     * Ask the household. Does nothing on a finishing activity, because a dialog on a dead window throws
     * and the follow that already succeeded must not be reported as a failure.
     *
     * @param teamName  the team just followed, for [title] and [body]
     * @param teamsJson the entries a yes applies to, as JSON text. Handed straight to JS unparsed: the
     *   payload IS the subject, and the roster on this device is already correct either way.
     */
    fun offer(activity: Activity, teamName: String?, teamsJson: String) {
        if (activity.isFinishing || activity.isDestroyed) {
            // Loud, because the alternative reading is "the prompt is broken". ⚠️ It says what DID happen
            // rather than what is stored: the team is followed with its games off, which is recoverable
            // from the team's own screen — that is the sentence a reader actually needs.
            Log.w(TAG, "DROP: add-to-calendar prompt — the settings screen is already going away; not " +
                "asking. The team IS followed and its games are OFF (the safe state); the toggle on the " +
                "team's own screen is the way back")
            return
        }

        val view = activity.layoutInflater.inflate(R.layout.dialog_confirm, null)
        view.findViewById<TextView>(R.id.dialogTitle).text = title(teamName)
        view.findViewById<TextView>(R.id.dialogMessage).text = body(teamName)

        val dialog = AlertDialog.Builder(activity).setView(view)
            // ⚠️ CANCELABLE ON PURPOSE, matching the web sheet's ×. Here it costs the household nothing:
            // their games are already off, so Back and a tap outside leave them exactly where they were.
            .setCancelable(true)
            .create().apply {
                window?.apply {
                    setBackgroundDrawableResource(android.R.color.transparent)
                    addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    attributes = attributes?.apply { dimAmount = 0.5f }
                }
            }

        // 🔴 NO DISPATCH ON A DISMISSAL, and unlike the remove prompt that is not a subtle distinction
        // about memory — it is simply already the state. A write here could only fail, and a failure
        // would have to be reported to a household who chose the thing that was already true.
        dialog.setOnCancelListener {
            Log.i(TAG, "SPORTS: add-to-calendar prompt dismissed; the team stays followed with its games " +
                "OFF, which is what it already was (will not ask again for this follow)")
        }

        view.findViewById<Button>(R.id.buttonNegative).apply {
            text = DECLINE
            setOnClickListener {
                // Same as the dismissal, deliberately: the only difference is that they said so.
                Log.i(TAG, "SPORTS: add-to-calendar prompt declined ('$DECLINE'); games stay OFF, nothing " +
                    "dispatched and nothing touched on Google")
                dialog.dismiss()
            }
        }
        view.findViewById<Button>(R.id.buttonPositive).apply {
            text = ACCEPT
            setOnClickListener { add(activity, dialog, teamsJson) }
        }

        dialog.show()
        DialogHelper.applyImmersiveModeToDialog(dialog)
    }

    /**
     * Dispatch the yes and close — or keep the dialog OPEN and say why.
     *
     * 🔴 THE DIALOG STAYS OPEN ON A FAILED DISPATCH, matching both the web sheet and the remove prompt,
     * and for the sharper version of the same reason. Closing would leave the household believing they
     * had said yes while their games are still off — and the only other way back is the toggle on the
     * team's own Settings screen, which they have no reason to go looking for. The buttons stay live, so
     * the Toast plus the open dialog reads as "that didn't take, try again".
     */
    private fun add(activity: Activity, dialog: AlertDialog, teamsJson: String) {
        if (!pushTeamCalendarOnToJs(teamsJson)) {
            Log.w(TAG, "DROP: add-to-calendar prompt — the yes could not be dispatched to the dashboard; " +
                "the games are still OFF and the dialog is left open to retry")
            android.widget.Toast.makeText(activity, UNREACHABLE, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        Log.i(TAG, "SPORTS: add-to-calendar prompt accepted ('$ACCEPT') — dispatched to JS, which clears " +
            "calendarHidden and reconciles the subscription")
        dialog.dismiss()
    }
}
