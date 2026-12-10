package com.dashieapp.Dashie.halite.settings.dialogs

import android.app.Activity
import android.app.AlertDialog
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.pages.sports.TeamConfirm
import com.dashieapp.Dashie.halite.sidebar.dialogs.DialogHelper

/**
 * Boards **A3, A4 and A5** — the youth team page's remove dialogs: the per-calendar confirm, the
 * remove-everywhere confirm, the blocking progress sheet, and the result.
 *
 * Phase 3 unit 3. The words all arrive already written, in [TeamConfirm] and the progress/result titles
 * from the payload (`JS_KOTLIN_CONTRACTS` row **274**).
 *
 * 🔴 **ONE CONFIRM SERVES A3 AND A4, and that is the whole point of the payload.** The two differ only in
 * the sentences they carry — *"Take Osceola's 16 games off Dad work?"* versus *"Remove Osceola's 16
 * imported games?"* — so a second function would exist purely to hold a second copy of the same layout
 * and the same button wiring. Nothing here knows which board it is drawing, which is why neither board can
 * drift from the phone's wording independently.
 *
 * 🔴 **NOTHING IN THIS FILE WORDS A DESTRUCTIVE SENTENCE.** Every title, body, button and progress line is
 * a string JS sent. The only strings authored here are [DONE] and [UNREACHABLE] — a dismissal and a
 * failure-to-dispatch notice, neither of which names a team, a calendar or a count. ⇒ if a dialog needs one
 * more line of copy, it goes in `team-page-prompts.js`.
 *
 * ⚠️ **THE RESULT DIALOG OFFERS NO RETRY, DELIBERATELY — a recorded deviation from the structure doc's §4,
 * which described this file as *"the result dialog with `Try the N again`"*.** Three reasons, in order of
 * weight: the phone's own team-page remove-all passes **no** `retryLabel` to `op-progress-sheet`
 * (`youth-team-page-actions.js:139`), so a retry button here would be a control the tablet has and the
 * phone does not; `getYouthTeamRemoveAllProgress` returns `failed` as a **boolean**, so there is no N to
 * name and Kotlin must not invent one; and JS's own failure sentence already tells the household what to do
 * — *"Updates are off, so nothing comes back — try again to finish"* — where the retry is re-tapping the
 * control they already have. If retry is wanted later it is a payload field plus a bridge count, not a
 * button added here.
 */
object YouthTeamRemoveDialogs {

    private const val TAG = "YouthTeamDialogs"

    /**
     * The result dialog's only button. Chrome: it dismisses and names nothing, so it is not payload copy.
     * Matches `op-progress-sheet.js`'s own Done.
     */
    const val DONE = "Done"

    /** When the dispatch does not go out. The same sentence [UnfavoriteCalendarPrompt] uses. */
    const val UNREACHABLE = UnfavoriteCalendarPrompt.UNREACHABLE

    /**
     * The progress count, and **the one place it is formatted**.
     *
     * Matches `op-progress-sheet.js:30` exactly, including the `…` for a run whose total is not known yet:
     * a run that has started but cannot yet say how many games it will touch must not read "0 of 0", which
     * on a destructive operation looks like it did nothing.
     *
     * ⚖️ **A STATED EXCEPTION TO ROW 274's RULE, and the only one in this unit.** By the rule I wrote — *a
     * string naming anything that varies per count belongs in the payload* — this would travel from JS. It
     * does not, because it is proportionate not to: the two numbers are identical on both surfaces and only
     * the separator could ever differ, the line is transient and nothing is acted on from it, and the
     * alternative costs a new shared module (`op-progress-sheet.js` is already served, so adding an export
     * to it is the D-586 link-time hazard) for a cosmetic join. **If this line ever needs a word beyond
     * "of" — a unit, a plural, anything that reads differently in another language — it moves to the
     * payload and this comment is the reason it was cheap to leave until then.**
     */
    fun countText(done: Int, total: Int): String = if (total > 0) "$done of $total" else "…"

    /**
     * Which keys the progress dialog eats. A separate function so the safety property can be ASSERTED
     * rather than described — a swallow written inline in a lambda is reachable only by driving a real
     * dialog, which is how "not cancellable" becomes a comment nobody can check.
     *
     * 🔴 BACK ONLY. Swallowing everything would trap a d-pad household on the dialog with no way to move
     * focus, and the volume keys belong to the device, not to this screen.
     */
    fun swallowsBack(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_BACK

    /**
     * **A3 / A4.** Ask, in JS's words. Returns false without asking when the screen is already going away.
     *
     * @param words the confirm's sentences. [TeamConfirm.destructive] decides the button's styling and
     *   nothing else — it is JS's judgement about the act, not a restatement of which dialog this is.
     * @param onConfirmed run ONLY on the positive button. A cancel, a Back and a tap outside all do nothing
     *   and write nothing.
     */
    fun confirm(activity: Activity, words: TeamConfirm, onConfirmed: () -> Unit): Boolean {
        if (!alive(activity, "confirm '${words.title}'")) return false

        val view = activity.layoutInflater.inflate(R.layout.dialog_confirm, null)
        view.findViewById<TextView>(R.id.dialogTitle).text = words.title
        view.findViewById<TextView>(R.id.dialogMessage).apply {
            text = words.message
            // An empty message is a real payload — JS sends `message: ''` for a confirm whose title says
            // everything. Collapsing the view is the honest rendering; a blank gap reads as a missing line.
            visibility = if (words.message.isEmpty()) View.GONE else View.VISIBLE
        }

        val dialog = AlertDialog.Builder(activity).setView(view)
            // ⚠️ CANCELABLE, matching both the phone's sheet and UnfavoriteCalendarPrompt: Back and a tap
            // outside are the DISMISSAL, the outcome that does nothing. A household that wants to think
            // about deleting a season of their child's games must have a way out that is not one of the two
            // answers. (The PROGRESS dialog is the opposite, and for the opposite reason — see `progress`.)
            .setCancelable(true)
            .create().apply { dim() }

        dialog.setOnCancelListener {
            Log.i(TAG, "TEAM-REMOVE: confirm dismissed without an answer; nothing done")
        }

        view.findViewById<Button>(R.id.buttonNegative).apply {
            // JS's cancel word, with a fallback only because an empty button is unpressable. `Cancel` is
            // what `team-page-prompts.js` sends for every one of these, so the fallback should never show.
            text = words.cancelText.ifEmpty { "Cancel" }
            setOnClickListener {
                Log.i(TAG, "TEAM-REMOVE: declined at the confirm; nothing done")
                dialog.dismiss()
            }
        }
        view.findViewById<Button>(R.id.buttonPositive).apply {
            text = words.confirmText.ifEmpty { DONE }
            if (words.destructive) setBackgroundResource(R.drawable.button_danger)
            setOnClickListener {
                dialog.dismiss()
                onConfirmed()
            }
        }

        dialog.show()
        DialogHelper.applyImmersiveModeToDialog(dialog)
        return true
    }

    /**
     * **A5.** The blocking progress dialog. Returns null when the screen is going away — the caller should
     * still run the operation, because the household's calendars matter more than the sheet.
     *
     * 🔴 **NOT CANCELLABLE, AND BACK IS SWALLOWED. THAT IS A SAFETY PROPERTY, NOT A STYLING CHOICE.** The
     * run cannot be stopped: `removeTeamGamesEverywhere` turns the source's updates OFF FIRST (O's ruling,
     * so nothing comes back) and then walks the calendars, and there is no bridge member to abort it
     * mid-walk. A dismissable sheet would therefore offer a Cancel that cancels nothing — and worse, it
     * would hide a run that is still deleting a child's games, leaving the household with no way to learn
     * whether it finished. Swallowing Back keeps the one honest state on screen until the result replaces
     * it.
     */
    fun progress(activity: Activity, title: String): Handle? {
        if (!alive(activity, "progress '$title'")) return null

        val view = activity.layoutInflater.inflate(R.layout.dialog_team_op_progress, null)
        view.findViewById<TextView>(R.id.teamOpProgressTitle).text = title
        val count = view.findViewById<TextView>(R.id.teamOpProgressCount)
        count.text = countText(0, 0)

        val dialog = AlertDialog.Builder(activity).setView(view)
            .setCancelable(false)
            .create().apply { dim() }

        // `setCancelable(false)` already blocks a tap outside, but NOT every Back: a hardware Back on a
        // d-pad remote still reaches the dialog. [swallowsBack] decides, so the property is assertable.
        dialog.setOnKeyListener { _, keyCode, event ->
            val back = swallowsBack(keyCode)
            if (back && event.action == KeyEvent.ACTION_DOWN) {
                Log.i(TAG, "TEAM-REMOVE: Back swallowed during the run; it cannot be cancelled once started")
            }
            back
        }

        dialog.show()
        DialogHelper.applyImmersiveModeToDialog(dialog)
        return Handle(dialog, count)
    }

    /** A live progress dialog. [update] is safe to call at any rate, including after [dismiss]. */
    class Handle(private val dialog: AlertDialog, private val count: TextView) {
        private var closed = false

        fun update(done: Int, total: Int) {
            if (closed) return
            count.text = countText(done, total)
        }

        fun dismiss() {
            if (closed) return
            closed = true
            // `isShowing` guards the case where the activity went away underneath a poll — dismissing a
            // dialog on a dead window throws, and the run it was reporting on may well have succeeded.
            if (dialog.isShowing) runCatching { dialog.dismiss() }
                .onFailure { Log.w(TAG, "DROP: progress dialog could not be dismissed; the run itself is unaffected", it) }
        }
    }

    /**
     * **A5's result.** JS's `resultTitle` and JS's sentence, with one button that closes.
     *
     * ⚠️ IT DOES NOT DISTINGUISH SUCCESS FROM FAILURE IN ITS CHROME, because JS's sentence already does —
     * *"Osceola's games are off every calendar"* versus *"Some of Osceola's games are still on a calendar.
     * Updates are off, so nothing comes back — try again to finish."* Adding a tick or a warning icon here
     * would mean Kotlin deciding which of those it had been handed, i.e. parsing a sentence to re-derive a
     * state the bridge already reports. The caller has `failed` if it ever needs to branch.
     */
    fun result(activity: Activity, title: String, message: String, onDone: () -> Unit = {}): Boolean {
        if (!alive(activity, "result '$title'")) return false

        val view = activity.layoutInflater.inflate(R.layout.dialog_confirm, null)
        view.findViewById<TextView>(R.id.dialogTitle).text = title
        view.findViewById<TextView>(R.id.dialogMessage).text = message
        // One button: there is nothing to decline about a result. The negative slot is removed rather than
        // relabelled, so no second control can be tabbed to on a d-pad.
        view.findViewById<Button>(R.id.buttonNegative).visibility = View.GONE

        val dialog = AlertDialog.Builder(activity).setView(view).setCancelable(true).create().apply { dim() }
        view.findViewById<Button>(R.id.buttonPositive).apply {
            text = DONE
            setOnClickListener { dialog.dismiss(); onDone() }
        }
        dialog.setOnCancelListener { onDone() }

        dialog.show()
        DialogHelper.applyImmersiveModeToDialog(dialog)
        return true
    }

    /**
     * A dialog on a finishing activity throws, and every one of these is shown AFTER an operation the
     * household already asked for. So the refusal is loud and says what did NOT happen to their data —
     * which is the thing a reader of this log actually needs (the [UnfavoriteCalendarPrompt] rule).
     */
    private fun alive(activity: Activity, what: String): Boolean {
        if (!activity.isFinishing && !activity.isDestroyed) return true
        Log.w(TAG, "DROP: youth team $what — the settings screen is already going away, so it is not shown. " +
            "Nothing about the operation itself changed; only the dialog is lost")
        return false
    }

    private fun AlertDialog.dim() {
        window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes?.apply { dimAmount = 0.5f }
        }
    }
}
