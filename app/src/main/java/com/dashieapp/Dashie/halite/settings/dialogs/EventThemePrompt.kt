package com.dashieapp.Dashie.halite.settings.dialogs

import android.app.Activity
import android.app.AlertDialog
import android.util.Log
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.settings.pages.sports.pushGameDayFlagToJs
import com.dashieapp.Dashie.halite.sidebar.dialogs.DialogHelper

/**
 * "Show Flag Football's colors on game day?" — asked once, on the tablet, when a household first activates
 * anything sports-related.
 *
 * ⚖️ John, 2026-09-24: *"let's prompt when they activate anything sports related for the first time to see if
 * they want to turn it on."* He had just declined the alternative — reverse `eventTheme.enabled` to ON for
 * every household — so his earlier ruling stands rather than being quietly overturned: *"This is default off.
 * Not default on."* Nothing takes over a dashboard nobody opted in.
 *
 * ## Why a prompt exists at all: the feature was failing as an ABSENCE
 *
 * `eventTheme.enabled` defaults off in both layers (`SportsPreferences.kt:154`; the JS controller requires a
 * strict `=== true`). John found it off at his sister-in-law's household: teams followed, dashboard never
 * themed, and **nothing on screen saying why**. A feature invisible to everyone who never opened one Settings
 * row is the hardest kind of failure to notice and the least likely to be reported.
 *
 * ## 🔴 THIS FILE DECIDES NOTHING. It asks, and it stores the answer.
 *
 * WHETHER to ask is [com.dashieapp.Dashie.halite.settings.pages.sports.SportsYouthBridge]'s `offerThemePrompt`,
 * which JS computes ONCE inside `saveRoster` for all three writers (`sports-theme-prompt.js`
 * `shouldOfferThemePrompt`). Kotlin must never re-derive it — the rule is kind-shaped and it caps the prompt at
 * two asks by construction, which a second implementation would drift from immediately.
 *
 * ## ⚠️ THREE OUTCOMES, AND THE THIRD IS THE ONE TO GET RIGHT
 *
 * `eventTheme.enabled` is a TRI-STATE and the whole feature rests on it:
 * - **absent** ⇒ never asked ⇒ ask
 * - **true** ⇒ on ⇒ never ask again
 * - **false** ⇒ declined SO FAR ⇒ ask once more on a first team of a NEW KIND (John, 2026-09-28: *"A decline
 *   is NOT final — ask again on a later team."*)
 *
 * So **dismissing is not declining.** Back, or a tap outside, writes NOTHING — [onCancel] deliberately has no
 * write in it — and the household is asked again next time they add a team. Only "No thanks" writes `false`.
 * The cost of getting this backwards is asymmetric: asking twice is a mild annoyance, while recording a
 * decline nobody made silently disables the feature, which is the defect this whole path exists to prevent.
 *
 * 🔴 AND THAT IS ALSO WHY THERE IS STILL NO `nativeGet` FOR THIS KEY, and why one must never be added.
 * `getBoolean(KEY, false)` collapses absent and false into one answer, and the FIRST ask depends entirely on
 * "absent" surviving as a state distinct from "declined". The gentler meaning of `false` makes that matter
 * MORE, not less: absent is now the only state meaning "never asked", and it is the state the feature opens on.
 *
 * ## The copy is MIRRORED, not re-written (contract row 158)
 *
 * `js/shared/sports/event-theme-prompt-sheet.js` asks the same question on the surfaces Kotlin cannot reach (a
 * browser, the desktop app, the phone's web Settings). A household seeing a warmer sentence on the tablet than
 * in the browser is being asked two different things, so the strings live in named constants on both sides.
 *
 * ⚖️ **The team is NAMED, and that is load-bearing rather than decorative.** The prompt can fire twice — once
 * per team KIND — and John's "a decline is not final" only holds if the second ask is visibly a different
 * question. *"Show Flag Football's colors on game day?"* is obviously not the sentence they declined about the
 * Buccaneers. A generic re-ask would be nagging on a timer, which he did not ask for.
 */
object EventThemePrompt {

    private const val TAG = "EventThemePrompt"

    // ── The copy. MIRRORED in `event-theme-prompt-sheet.js` — contract row 158. ──────────────────────────
    /**
     * A team name in the possessive. 🔴 MIRRORED in `event-theme-prompt-sheet.js#possessive` (row 158).
     *
     * ⚠️ A NAME ENDING IN `s` TAKES THE APOSTROPHE ALONE, and that is the MAJORITY case once the pro path
     * is wired, not an edge: nearly every US pro team name is plural — Buccaneers, Chiefs, Bills, Ravens,
     * Chargers. A flat `+ "'s"` renders *"Show Buccaneers's colors on game day?"* for most of the teams a
     * household follows, in the one sentence this whole feature exists to put in front of them.
     *
     * 📌 The youth case that shipped first hides it completely — *"Flag Football's colors"* is correct — so
     * nothing about the working feature pointed at this.
     */
    fun possessive(name: String): String = if (name.endsWith("s")) "$name'" else "$name's"

    /** @param teamName the team that triggered the ask; blank falls back to a sentence that still reads. */
    fun title(teamName: String?): String =
        if (teamName.isNullOrBlank()) "Show your team colors on game day?"
        else "Show ${possessive(teamName)} colors on game day?"

    const val BODY = "On a day one of your teams plays, Dashie can wear that team's colors and cheer them " +
        "on. It goes back to your normal theme the next morning."
    const val YES = "Yes, do that"
    const val NO = "No thanks"

    /** Shown when the answer could not be dispatched — the same words the toggle interceptor uses. */
    const val UNREACHABLE = "Couldn't reach the dashboard — no change saved"

    /**
     * Ask the household. Safe to call from any youth/pro write's success path; does nothing on a finishing
     * activity, because a dialog on a dead window throws and a save that already succeeded must not be
     * reported as a failure.
     *
     * @param teamName the team just added, for [title]
     */
    fun offer(activity: Activity, teamName: String?) {
        if (activity.isFinishing || activity.isDestroyed) {
            // Loud, because the alternative reading is "the prompt is broken". The answer is unwritten and
            // `eventTheme.enabled` stays ABSENT, so the household is asked again on their next team — the
            // tri-state makes this recoverable rather than a missed one-shot.
            Log.w(TAG, "DROP: event-theme prompt — the settings screen is already going away; not asking. " +
                "eventTheme.enabled stays absent, so the next team asks again")
            return
        }

        val view = activity.layoutInflater.inflate(R.layout.dialog_confirm, null)
        view.findViewById<TextView>(R.id.dialogTitle).text = title(teamName)
        view.findViewById<TextView>(R.id.dialogMessage).text = BODY

        val dialog = AlertDialog.Builder(activity).setView(view)
            // ⚠️ CANCELABLE ON PURPOSE. Back and a tap outside are the dismissal — the outcome that writes
            // nothing. Making this modal-with-no-exit would force an answer out of a household that wants to
            // think about it, and the only answer they could give to get rid of it is one of the two real ones.
            .setCancelable(true)
            .create().apply {
                window?.apply {
                    setBackgroundDrawableResource(android.R.color.transparent)
                    addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    attributes = attributes?.apply { dimAmount = 0.5f }
                }
            }

        // 🔴 NO WRITE HERE, AND THE ABSENCE IS THE FEATURE. See the class KDoc: a dismissal must leave
        // `eventTheme.enabled` untouched so "never asked" survives as a state.
        dialog.setOnCancelListener {
            Log.i(TAG, "EVENTTHEME: prompt dismissed without an answer; nothing written (will ask again)")
        }

        view.findViewById<Button>(R.id.buttonNegative).apply {
            text = NO
            setOnClickListener { store(activity, dialog, enabled = false) }
        }
        view.findViewById<Button>(R.id.buttonPositive).apply {
            text = YES
            setOnClickListener { store(activity, dialog, enabled = true) }
        }

        dialog.show()
        DialogHelper.applyImmersiveModeToDialog(dialog)
    }

    /**
     * Store a real answer and close — or keep the dialog OPEN and say why.
     *
     * 🔴 THE MIRROR IS WRITTEN ONLY AFTER THE DISPATCH SUCCEEDS, which is Debbie's rule as already written
     * into `pushGameDayFlagToJs` and `toggleSportsTeam`: optimistic UI that cannot observe failure is a lie.
     * Writing the pref regardless would leave the Event Themes rows switched ON while `user_settings` said
     * OFF, and the next boot would silently put them back — the household would conclude the setting does not
     * stick, with nothing in the log naming why.
     *
     * ⚠️ AND THE DIALOG STAYS OPEN ON FAILURE, deliberately, matching the web sheet. Closing it would leave
     * them believing they had answered while the key is untouched — and for a YES that means the feature they
     * just turned on does nothing, with no way to tell why. The buttons are still live, so the Toast plus the
     * open dialog reads as "that didn't take, try again".
     */
    private fun store(activity: Activity, dialog: AlertDialog, enabled: Boolean) {
        if (!pushGameDayFlagToJs(enabled)) {
            Log.w(TAG, "DROP: event-theme prompt — the answer ($enabled) could not be dispatched to the " +
                "dashboard; nothing written and the prompt is left open to retry")
            android.widget.Toast.makeText(activity, UNREACHABLE, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        // The display mirror, so the Event Themes rows on the Sports and Theme pages read correctly the
        // moment this closes. JS remains the owner; its push back through `setEventThemeEnabled` overwrites
        // this with the persisted truth.
        HalitePreferences(activity).sports.eventThemeEnabled = enabled
        Log.i(TAG, "EVENTTHEME: prompt answered ${if (enabled) "YES" else "NO"} — eventTheme.enabled = $enabled")
        dialog.dismiss()
    }
}
