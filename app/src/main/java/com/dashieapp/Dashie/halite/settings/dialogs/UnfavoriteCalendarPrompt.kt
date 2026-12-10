package com.dashieapp.Dashie.halite.settings.dialogs

import android.app.Activity
import android.app.AlertDialog
import android.util.Log
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.pages.sports.pushUnfavoriteActionToJs
import com.dashieapp.Dashie.halite.sidebar.dialogs.DialogHelper

/**
 * "Hide the Chiefs' games too?" — asked once, on the tablet, when a household removes a pro team.
 *
 * ⚖️ John, 2026-11-15: *"Favorite toggle should provide an option to remove it from the calendar too. This
 * might be a good time to solidify a favorite as calendar vs being a favorite in the sports section vs
 * both"*, then *"Agree with that"* on the model — following a team and showing its games are TWO facts,
 * the answer **hides, never unsubscribes, unless you explicitly say remove from Google.**
 *
 * 🔴 2026-11-17 — ALWAYS ASK. John moved the model to asking on both the add and the remove and had the
 * remembered-answer setting deleted. ⇒ the "asks the first time and remembers" half is SUPERSEDED, the
 * 11-16 ruling that it *"should be changeable in settings"* is superseded with it, and the Sports page's
 * "When you remove a team" row — which that ruling created — is GONE. [BODY] no longer advertises it.
 *
 * ## Why this file exists: the tablet was silently not asking (D-620)
 *
 * `offerUnfavoritePrompt` is computed in `sports-bridge.js` for every writer and was returned by every
 * roster write — and nothing on the device read it. The web widget's team page asked; Settings → Sports →
 * Your teams did not, so the same action on the same household's two surfaces behaved differently and
 * nothing said so. That is the authored-but-unreached shape, and it is why the signal now has a listener.
 *
 * ## The copy is a MIRROR, under contract, and that is the load-bearing fact here
 *
 * 🔴 EVERY STRING BELOW IS MIRRORED IN `js/shared/sports/unfavorite-calendar-prompt.js` AND GATED by
 * `npm run lint:unfavorite-prompt-copy` (contracts row 270). Two surfaces ask ONE question, and a
 * household that sees a warmer sentence on the tablet than in the browser is being asked two different
 * things. This is the same arrangement row 158 makes for the Event Theme prompt next door.
 *
 * ⚠️ [possessive] IS BORROWED FROM [EventThemePrompt], NOT RE-IMPLEMENTED. Nearly every US pro team name
 * is plural, so a flat `+ "'s"` gives "Buccaneers's" for most of the teams a household follows — and that
 * rule is already mirrored under row 158. A third copy would be a third place for it to drift.
 *
 * ⚠️ AND THE BODY'S FIRST SENTENCE IS NOT DECORATION. A household reading "hide" could reasonably fear
 * Dashie is about to remove a calendar from their Google account — which is EXACTLY what the old code did,
 * silently, on every unfavorite. Saying the subscription stays is what makes the choice safe to make, so
 * it is the one line that must not be trimmed for brevity.
 */
object UnfavoriteCalendarPrompt {

    private const val TAG = "UnfavoriteCalPrompt"

    /** When the dispatch does not go out. Same sentence the Event Theme prompt uses. */
    const val UNREACHABLE = "Couldn't reach the dashboard — no change saved"

    fun title(teamName: String?): String =
        if (teamName.isNullOrBlank()) "Hide this team's games too?"
        else "Hide ${EventThemePrompt.possessive(teamName)} games too?"

    /**
     * 🔴 THE SECOND SENTENCE WAS REMOVED 2026-11-17 — *"Dashie will remember your answer; you can change
     * it in Settings."* John moved the model to always-ask and had the remembered-answer setting
     * deleted, so it promised a Settings row that no longer exists and a memory nothing keeps. A body
     * that over-promises is worse than a shorter one: a household who reads it, goes looking and finds
     * nothing has been told Dashie is broken.
     * ⚠️ Changing this REQUIRES the same edit to `unfavorite-calendar-prompt.js`'s `PROMPT_BODY` in the
     * same change — `lint:unfavorite-prompt-copy` (row 270) reds otherwise.
     */
    const val BODY = "Hiding just switches the games off in Dashie — the calendar stays on your Google " +
        "account, so you can switch it back on any time."

    const val KEEP = "Keep them"
    const val HIDE = "Hide them"

    /**
     * Ask the household. Does nothing on a finishing activity, because a dialog on a dead window throws
     * and the roster write that already succeeded must not be reported as a failure.
     *
     * @param teamName  the team that just left, for [title]
     * @param teamsJson the entries the answer applies to, as the JSON text JS sent. Handed straight back
     *   unparsed — the teams have ALREADY left the roster, so there is nothing on the device to look them
     *   up in and the payload IS the subject.
     */
    fun offer(activity: Activity, teamName: String?, teamsJson: String) {
        if (activity.isFinishing || activity.isDestroyed) {
            // Loud, because the alternative reading is "the prompt is broken". ⚠️ It does NOT claim what
            // is stored — the household may have answered long ago. What is safe to say is what did not
            // happen to the calendar, which is the thing a reader actually needs.
            Log.w(TAG, "DROP: unfavorite prompt — the settings screen is already going away; not asking. " +
                "The calendar is UNCHANGED (the safe action already ran), so the ask is simply lost")
            return
        }

        val view = activity.layoutInflater.inflate(R.layout.dialog_confirm, null)
        view.findViewById<TextView>(R.id.dialogTitle).text = title(teamName)
        view.findViewById<TextView>(R.id.dialogMessage).text = BODY

        val dialog = AlertDialog.Builder(activity).setView(view)
            // ⚠️ CANCELABLE ON PURPOSE, matching the web sheet's ×. Back and a tap outside are the
            // DISMISSAL — the outcome that writes nothing. Forcing an answer from a household that wants
            // to think about it means the only way out is one of the two real answers.
            .setCancelable(true)
            .create().apply {
                window?.apply {
                    setBackgroundDrawableResource(android.R.color.transparent)
                    addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    attributes = attributes?.apply { dimAmount = 0.5f }
                }
            }

        // 🔴 NO WRITE HERE, AND THE ABSENCE IS THE FEATURE. A dismissal leaves `sports.unfavoriteCalendar`
        // untouched so "never asked" survives as a state — and it leaves the CALENDAR untouched too, which
        // is the same thing "Keep them" does. The two differ only in what is REMEMBERED, which is exactly
        // the distinction the web sheet's header spells out.
        dialog.setOnCancelListener {
            Log.i(TAG, "UNFAVORITE: prompt dismissed without an answer; nothing written and the calendar " +
                "is unchanged (will ask again)")
        }

        view.findViewById<Button>(R.id.buttonNegative).apply {
            text = KEEP
            setOnClickListener { store(activity, dialog, "keep", teamsJson) }
        }
        view.findViewById<Button>(R.id.buttonPositive).apply {
            text = HIDE
            setOnClickListener { store(activity, dialog, "hide", teamsJson) }
        }

        dialog.show()
        DialogHelper.applyImmersiveModeToDialog(dialog)
    }

    /**
     * Dispatch a real answer and close — or keep the dialog OPEN and say why.
     *
     * 🔴 NOTHING IS COMMITTED UNTIL THE DISPATCH SUCCEEDS, and the rule outlived the pref it was written
     * for. It was Debbie's rule — as in `pushGameDayFlagToJs`, `toggleSportsTeam` and the Event Theme
     * prompt — that optimistic UI which cannot observe failure is a lie: writing the mirror regardless
     * would have left the Sports page's row stating an answer `user_settings` never received. There is no
     * mirror and no row since 2026-11-17, but the dialog must still not CLOSE on a failed dispatch, which
     * is the same rule applied to the only state left — whether the household BELIEVES they answered.
     *
     * ⚠️ AND THE DIALOG STAYS OPEN ON FAILURE, matching the web sheet. Closing it would leave the
     * household believing they had answered while nothing was written — so the games stay visible AND they
     * are asked again next time, with nothing connecting the two. The buttons are still live, so the Toast
     * plus the open dialog reads as "that didn't take, try again".
     */
    private fun store(activity: Activity, dialog: AlertDialog, value: String, teamsJson: String) {
        if (!pushUnfavoriteActionToJs(value, teamsJson)) {
            Log.w(TAG, "DROP: unfavorite prompt — the answer ($value) could not be dispatched to the " +
                "dashboard; nothing written, the calendar is unchanged, and the prompt is left open to retry")
            android.widget.Toast.makeText(activity, UNREACHABLE, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        // 🔴 THE MIRROR WRITE IS GONE (2026-11-17): it set `sports.unfavoriteCalendar` so the Sports
        // page's "When you remove a team" row read correctly the moment this closed. Always-ask deleted
        // the pref and the row, so there is nothing to mirror — the answer now applies to the team's
        // calendar and is forgotten, and the household is asked again on their next unfavorite.
        Log.i(TAG, "UNFAVORITE: prompt answered '$value' — applied, not remembered (always ask)")
        dialog.dismiss()
    }
}
