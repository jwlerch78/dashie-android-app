package com.dashieapp.Dashie.halite.settings.dialogs

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.settings.pages.sports.TeamConfirm
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * A3/A4/A5's dialogs ([YouthTeamRemoveDialogs]).
 *
 * 🔴 **THE LEGS THAT MATTER ARE THE SAFETY ONES**: that the progress dialog cannot be dismissed, that Back
 * is swallowed while a run is deleting a child's games, and that every destructive word on screen is the
 * one JS sent. The run cannot be aborted once started — `removeTeamGamesEverywhere` turns updates off
 * first and then walks — so a dismissable sheet would offer a Cancel that cancels nothing and would hide a
 * live deletion.
 *
 * ⚠️ The confirm words come from a PARSED [TeamConfirm], not a hand-built one, for the reason six wrong
 * field names cost a session: a fixture written without opening the producer cannot disagree with its
 * author. These go through `TeamConfirm.parse` on the shape `team-page-prompts.js:42` documents.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouthTeamRemoveDialogsTest {

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    /** A3's words for one calendar, exactly as `teamPagePrompts` emits them. */
    private fun removeConfirm(): TeamConfirm = TeamConfirm.parse(
        JSONObject(
            """
            {"title": "Take Osceola's 16 games off Dad work?",
             "message": "Its games come off this calendar only. New games from the schedule will stop going here.",
             "confirmText": "Remove from Dad work", "cancelText": "Cancel", "destructive": true}
            """.trimIndent()
        )
    )!!

    private fun latest(): AlertDialog = ShadowDialog.getLatestDialog() as AlertDialog

    // ─── countText: the one line this file formats ──────────────────────────────────────────────────

    /**
     * 🔴 `…` RATHER THAN "0 of 0" WHILE THE TOTAL IS UNKNOWN. A run that has started but cannot yet say how
     * many games it will touch must not read as having done nothing — on a destructive operation that is
     * the difference between "working" and "broken" to the household watching it.
     */
    @Test
    fun `the progress count matches the phone's, and says nothing it cannot know`() {
        assertEquals("7 of 16", YouthTeamRemoveDialogs.countText(7, 16))
        assertEquals("0 of 16", YouthTeamRemoveDialogs.countText(0, 16))
        assertEquals("16 of 16", YouthTeamRemoveDialogs.countText(16, 16))
        assertEquals("…", YouthTeamRemoveDialogs.countText(0, 0))
        assertEquals("a total we do not have is not a zero", "…", YouthTeamRemoveDialogs.countText(3, 0))
    }

    // ─── A3 / A4: the confirm ───────────────────────────────────────────────────────────────────────

    /** Every string on screen is JS's. Kotlin contributes the layout and nothing else. */
    @Test
    fun `the confirm draws JS's four strings verbatim`() {
        val words = removeConfirm()
        assertTrue(YouthTeamRemoveDialogs.confirm(activity(), words) {})
        val view = latest().findViewById<View>(R.id.dialogTitle).rootView

        assertEquals("Take Osceola's 16 games off Dad work?", view.findViewById<TextView>(R.id.dialogTitle).text)
        assertEquals(words.message, view.findViewById<TextView>(R.id.dialogMessage).text)
        assertEquals("Remove from Dad work", view.findViewById<Button>(R.id.buttonPositive).text)
        assertEquals("Cancel", view.findViewById<Button>(R.id.buttonNegative).text)
    }

    /**
     * ⚠️ CANCELABLE ON PURPOSE. A household deciding whether to take a season of their child's games off a
     * calendar must have a way out that is not one of the two answers — the same rule
     * [UnfavoriteCalendarPrompt] follows. Contrast the progress dialog two legs down.
     */
    @Test
    fun `the confirm can be dismissed without answering, and dismissing does nothing`() {
        var confirmed = 0
        YouthTeamRemoveDialogs.confirm(activity(), removeConfirm()) { confirmed++ }
        val dialog = latest()
        assertTrue("Back and a tap outside must be a way out", shadowOf(dialog).isCancelable)

        dialog.cancel()
        // Idled for the same reason as the result leg below: without it this would pass by having never
        // run the listener at all, which is a green that measures nothing.
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("a dismissal is not an answer", 0, confirmed)
    }

    /** The positive button is the ONLY path to the act. */
    @Test
    fun `only the confirm button acts, and the negative one never does`() {
        var confirmed = 0
        YouthTeamRemoveDialogs.confirm(activity(), removeConfirm()) { confirmed++ }
        val root = latest().findViewById<View>(R.id.dialogTitle).rootView

        root.findViewById<Button>(R.id.buttonNegative).performClick()
        assertEquals(0, confirmed)

        root.findViewById<Button>(R.id.buttonPositive).performClick()
        assertEquals(1, confirmed)
    }

    /**
     * An empty `message` is a real payload — JS sends one for a confirm whose title says everything (its
     * `deleteTeam` confirm does, when the team has no note). The row collapses rather than leaving a gap
     * that reads as a line which failed to load.
     */
    @Test
    fun `a confirm with no message collapses the row instead of showing a blank`() {
        val titleOnly = TeamConfirm.parse(
            JSONObject("""{"title": "Delete team and its games?", "message": "", "confirmText": "Delete", "cancelText": "Cancel", "destructive": true}""")
        )!!
        YouthTeamRemoveDialogs.confirm(activity(), titleOnly) {}
        val root = latest().findViewById<View>(R.id.dialogTitle).rootView
        assertEquals(View.GONE, root.findViewById<TextView>(R.id.dialogMessage).visibility)

        // Control: a message that IS there is shown, so the leg above is not passing on a broken lookup.
        YouthTeamRemoveDialogs.confirm(activity(), removeConfirm()) {}
        val withMsg = latest().findViewById<View>(R.id.dialogTitle).rootView
        assertEquals(View.VISIBLE, withMsg.findViewById<TextView>(R.id.dialogMessage).visibility)
    }

    /**
     * `destructive: true` is JS's judgement about the ACT, and it must reach the button — otherwise the
     * payload carries a field the renderer silently drops, which is the shape that cost six bugs upstream.
     * The control is a non-destructive confirm keeping the primary background.
     */
    @Test
    fun `a destructive confirm wears the danger button, and a plain one does not`() {
        YouthTeamRemoveDialogs.confirm(activity(), removeConfirm()) {}
        val danger = latest().findViewById<View>(R.id.dialogTitle).rootView
            .findViewById<Button>(R.id.buttonPositive)
        assertEquals(R.drawable.button_danger, shadowOf(danger.background).createdFromResId)

        val gentle = TeamConfirm.parse(
            JSONObject("""{"title": "Add these games to Gran?", "message": "m", "confirmText": "Add", "cancelText": "Cancel", "destructive": false}""")
        )!!
        YouthTeamRemoveDialogs.confirm(activity(), gentle) {}
        val plain = latest().findViewById<View>(R.id.dialogTitle).rootView
            .findViewById<Button>(R.id.buttonPositive)
        assertEquals(
            "a non-destructive confirm keeps the primary styling",
            R.drawable.button_primary, shadowOf(plain.background).createdFromResId
        )
    }

    // ─── A5: progress ───────────────────────────────────────────────────────────────────────────────

    /**
     * 🔴 THE SAFETY LEG. The run cannot be stopped once started, so the sheet must not offer to stop it.
     */
    @Test
    fun `the progress dialog cannot be dismissed and swallows Back`() {
        val handle = YouthTeamRemoveDialogs.progress(activity(), "Removing from Dad work")
        assertNotNull(handle)
        val dialog = latest()
        assertFalse("a Cancel here would cancel nothing", shadowOf(dialog).isCancelable)

        assertTrue("Back is eaten while games are being deleted", YouthTeamRemoveDialogs.swallowsBack(KeyEvent.KEYCODE_BACK))
        // 🔴 BACK ONLY: swallowing everything would trap a d-pad household with no way to move focus, and
        // the volume keys are the device's, not this screen's.
        assertFalse(YouthTeamRemoveDialogs.swallowsBack(KeyEvent.KEYCODE_DPAD_CENTER))
        assertFalse(YouthTeamRemoveDialogs.swallowsBack(KeyEvent.KEYCODE_VOLUME_UP))
        assertFalse(YouthTeamRemoveDialogs.swallowsBack(KeyEvent.KEYCODE_DPAD_DOWN))
    }

    /** The title is JS's, and the count tracks the poll. */
    @Test
    fun `the progress dialog shows JS's title and the live count`() {
        val handle = YouthTeamRemoveDialogs.progress(activity(), "Removing Osceola's games")!!
        val root = latest().findViewById<View>(R.id.teamOpProgressTitle).rootView
        assertEquals("Removing Osceola's games", root.findViewById<TextView>(R.id.teamOpProgressTitle).text)
        assertEquals("before the first poll answers", "…", root.findViewById<TextView>(R.id.teamOpProgressCount).text)

        handle.update(7, 16)
        assertEquals("7 of 16", root.findViewById<TextView>(R.id.teamOpProgressCount).text)
        handle.update(16, 16)
        assertEquals("16 of 16", root.findViewById<TextView>(R.id.teamOpProgressCount).text)
    }

    /** A late poll after the sheet closed must not throw — the run outlives the dialog. */
    @Test
    fun `updating or dismissing after the sheet closed is harmless`() {
        val handle = YouthTeamRemoveDialogs.progress(activity(), "Removing Osceola's games")!!
        handle.dismiss()
        handle.update(9, 16)
        handle.dismiss()
        assertFalse(latest().isShowing)
    }

    // ─── A5: the result ─────────────────────────────────────────────────────────────────────────────

    /**
     * JS's title and JS's sentence, one button. ⚠️ NO RETRY, a recorded deviation: the phone's team-page
     * remove-all passes no `retryLabel`, `failed` is a boolean so there is no N to name, and JS's own
     * failure sentence already says to try again.
     */
    @Test
    fun `the result shows JS's words with a single Done`() {
        var done = 0
        assertTrue(
            YouthTeamRemoveDialogs.result(
                activity(), "Osceola's games",
                "Some of Osceola's games are still on a calendar. Updates are off, so nothing comes back — try again to finish."
            ) { done++ }
        )
        val root = latest().findViewById<View>(R.id.dialogTitle).rootView
        assertEquals("Osceola's games", root.findViewById<TextView>(R.id.dialogTitle).text)
        assertTrue(root.findViewById<TextView>(R.id.dialogMessage).text.contains("try again to finish"))
        assertEquals(View.GONE, root.findViewById<Button>(R.id.buttonNegative).visibility)
        assertEquals(YouthTeamRemoveDialogs.DONE, root.findViewById<Button>(R.id.buttonPositive).text)

        root.findViewById<Button>(R.id.buttonPositive).performClick()
        assertEquals(1, done)
    }

    /**
     * A dismissed result still tells the caller it is finished, so a screen does not wait forever.
     *
     * ⚠️ THE `idle()` IS LOAD-BEARING, not boilerplate: `Dialog.cancel()` delivers its listener through a
     * Handler message, and Robolectric's looper is PAUSED by default, so without it the callback has simply
     * not run yet and the leg fails claiming the listener is missing. The first version of this test did
     * exactly that — an instrument artefact that reads as a product bug.
     */
    @Test
    fun `dismissing the result still reports done`() {
        var done = 0
        YouthTeamRemoveDialogs.result(activity(), "Osceola's games", "All off.") { done++ }
        latest().cancel()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, done)
    }

    // ─── the screen going away ──────────────────────────────────────────────────────────────────────

    /**
     * Every one of these is shown AFTER an operation the household asked for, so a dead window must cost
     * the dialog and nothing else — never an exception reported as the operation having failed.
     */
    @Test
    fun `a finishing screen loses the dialog, not the operation`() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        controller.get().finish()
        val dying = controller.get()

        var confirmed = 0
        assertFalse(YouthTeamRemoveDialogs.confirm(dying, removeConfirm()) { confirmed++ })
        assertNull(YouthTeamRemoveDialogs.progress(dying, "Removing Osceola's games"))
        assertFalse(YouthTeamRemoveDialogs.result(dying, "Osceola's games", "All off.") {})
        assertEquals("and nothing was run on the way out", 0, confirmed)
    }
}
