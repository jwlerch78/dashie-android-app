package com.dashieapp.Dashie.halite.settings.pages.sports

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.dialogs.YouthTeamRemoveDialogs
import com.dashieapp.Dashie.halite.settings.schemas.SportsYouthTeamPageSchema

/**
 * Phase 3 unit 4b: what makes board A1's new controls actually do something.
 *
 * In its own file because `SportsBridgeWiring.kt` is at 768 of its 800-line max — the reason §4 allocated
 * file 15 — and because everything here is one concern: the team page's four destructive-or-mutating
 * actions, their dialogs, and the one poll loop A5 needs.
 *
 * 🔴 **EVERY ACTION HERE IS GATED ON WORDS FROM THE PAYLOAD, FOUND BY ID.** No action runs without a
 * confirm, and no confirm is shown without JS's sentence for that exact calendar — `removeFor(calendarId)`
 * returning null means *do not ask and do not act*, never "ask with a sentence of our own". That is the
 * rule row 274 exists to hold, and this file is where it is either kept or broken.
 *
 * 🔴 **AND THE JS GATE IS THE REAL ONE.** The bridge refuses every mutating member without
 * `confirmed: true`, so a bug here cannot silently delete a season — it produces a refusal we then have to
 * report. The dialogs are the household's protection; the bridge's gate is the code's.
 *
 * ⚠️ **`dispatchYouth` AND `SportsYouthSession.requests` ARE REUSED, NOT RE-IMPLEMENTED.** One seq space
 * means a team-page answer and a roster answer can never be matched to each other's request, and one
 * timeout path means a lost answer cannot leave a progress sheet up forever. The only thing this family
 * adds is its own result type and the `tp-` op prefix (see [TeamPageScripts]).
 */
internal object TeamPageSession {
    /** The team whose page is open, or null. An answer for any other team is dropped. */
    var teamId: String? = null
    var page: com.dashieapp.Dashie.halite.settings.pages.sports.YouthTeamPage? = null

    /**
     * The seq of the LATEST page read. Only that answer may replace [page].
     *
     * 🔴 WITHOUT THIS, AN EARLIER TEAM'S LATE ANSWER REDRAWS THE OPEN TEAM — the same defect
     * `SportsYouthSession.sourceSeq` exists to prevent, and it matters more here: this payload carries the
     * per-calendar CONFIRM SENTENCES, so a stale page would offer to take another team's games off a
     * calendar, naming that other team, from the screen the household is looking at.
     */
    var pageSeq: Int = -1
    var loading = false

    /** A5's run: the poll token, the sheet it is reporting into, and the pending tick. */
    var runToken: String? = null
    var progress: YouthTeamRemoveDialogs.Handle? = null
    private var tick: Runnable? = null

    private val handler = Handler(Looper.getMainLooper())

    fun schedule(afterMs: Long, body: () -> Unit) {
        cancelTick()
        val r = Runnable { body() }
        tick = r
        handler.postDelayed(r, afterMs)
    }

    fun cancelTick() {
        tick?.let { handler.removeCallbacks(it) }
        tick = null
    }

    fun closeProgress() {
        progress?.dismiss()
        progress = null
    }

    /**
     * Leaving the team page. 🔴 THE TICK AND THE SHEET GO, THE RUN DOES NOT — the walk continues in JS and
     * the household's calendars still end up correct. What must not survive is a timer polling for a screen
     * that is gone, or a dialog on a dead window.
     */
    fun forget() {
        cancelTick()
        closeProgress()
        runToken = null
        teamId = null
        page = null
        pageSeq = -1
        loading = false
    }
}

/** How often A5 re-asks. ~2 polls a second: fast enough to look live, slow enough to cost nothing. */
private const val POLL_MS = 500L

/**
 * The controls this build can actually service, which is what [SportsYouthTeamPageSchema.teamPageSections]
 * gates every row on.
 *
 * 🔴 **THREE ARE DELIBERATELY ABSENT: check-now, game-length and arrive-early.** Each needs a source
 * operation that is not exposed to this surface, so drawing them would make the dead control board A1
 * forbids — *"on a wall it looks like the widget died"*. `toggle-updates` IS here because its handler
 * already exists (`ACTION_SOURCE_UPDATES`, D-429 C5 ②) and the schema's Toggle reuses that exact key and
 * callback rather than adding a second one.
 */
internal val TEAM_PAGE_WIRED: Set<String> = setOf(
    SportsYouthTeamPageSchema.CONTROL_REMOVE_CALENDAR,
    SportsYouthTeamPageSchema.CONTROL_ADD_CALENDAR,
    SportsYouthTeamPageSchema.CONTROL_TOGGLE_UPDATES,
    SportsYouthTeamPageSchema.CONTROL_REMOVE_ALL,
    SportsYouthTeamPageSchema.CONTROL_DELETE_TEAM
)

// ─── reads ──────────────────────────────────────────────────────────────────────────────────────────

/**
 * Ask for one team's page. Cleared first, so the screen never shows the PREVIOUS team's calendars and
 * counts while the answer is in flight — the `loadYouthSourceFromJs` rule, and here the stale data would
 * include destructive confirm sentences naming the wrong team.
 */
internal fun SettingsActivity.loadTeamPageFromJs(teamId: String) {
    TeamPageSession.page = null
    TeamPageSession.teamId = teamId
    TeamPageSession.loading = true
    val sent = dispatchYouth(TeamPageScripts.OP_PAGE, dropToast = null) { seq ->
        TeamPageSession.pageSeq = seq
        TeamPageScripts.page(seq, teamId)
    }
    if (!sent) TeamPageSession.loading = false
}

// ─── the four actions, each behind JS's own confirm ──────────────────────────────────────────────────

/** A3: take one calendar's copies off. */
internal fun SettingsActivity.confirmRemoveTeamCalendar(calendarId: String) {
    val page = TeamPageSession.page ?: return dropNoPage("remove-calendar")
    val teamId = TeamPageSession.teamId ?: return dropNoPage("remove-calendar")
    // BY ID. A null answer is a refusal, not a prompt to invent wording.
    val words = page.prompts.removeFor(calendarId) ?: run {
        Log.w(TAG_YOUTH, "DROP: TEAM-PAGE remove-calendar — no confirm wording for $calendarId; it is not a " +
            "row of this page, so NOTHING is removed and nothing is asked")
        return
    }
    if (page.caps.removeFromCalendar == false) {
        Log.w(TAG_YOUTH, "DROP: TEAM-PAGE remove-calendar — the source cannot remove from a calendar; not asked")
        return
    }
    YouthTeamRemoveDialogs.confirm(this, words.confirm) {
        TeamPageSession.progress = YouthTeamRemoveDialogs.progress(this, words.progressTitle)
        if (!dispatchYouth(TeamPageScripts.OP_REMOVE_CALENDAR, YOUTH_NO_CHANGE) { seq ->
                TeamPageScripts.removeFromCalendar(seq, teamId, calendarId)
            }
        ) TeamPageSession.closeProgress()
    }
}

/** A1's "Add to another calendar", after the household picked which. */
internal fun SettingsActivity.addTeamCalendar(calendarId: String) {
    val page = TeamPageSession.page ?: return dropNoPage("add-calendar")
    val teamId = TeamPageSession.teamId ?: return dropNoPage("add-calendar")
    if (page.spareCalendars.none { it.calendarId == calendarId }) {
        Log.w(TAG_YOUTH, "DROP: TEAM-PAGE add-calendar — $calendarId is not a spare for this team; nothing added")
        return
    }
    // ⚖️ NO CONFIRM, deliberately, and `team-page-prompts.js` says why: adding games to a calendar the
    // household just picked is not destructive and is undone by the Remove beside it. The CHOICE is the
    // confirmation. JS still requires `confirmed: true` for the op, which the script passes.
    TeamPageSession.progress = YouthTeamRemoveDialogs.progress(
        this,
        page.prompts.addProgressFor(calendarId) ?: ""
    )
    if (!dispatchYouth(TeamPageScripts.OP_ADD_CALENDAR, YOUTH_NO_CHANGE) { seq ->
            TeamPageScripts.addToCalendar(seq, teamId, calendarId)
        }
    ) TeamPageSession.closeProgress()
}

/** A4: off every calendar, then A5's progress sheet. */
internal fun SettingsActivity.confirmRemoveTeamGamesEverywhere() {
    val page = TeamPageSession.page ?: return dropNoPage("remove-all")
    val teamId = TeamPageSession.teamId ?: return dropNoPage("remove-all")
    val words = page.prompts.removeAll ?: run {
        // Matches the payload's own gate: no words means JS did not offer it, and JS not offering it means
        // the op would refuse or throw (a feed team, or games we could not count).
        Log.w(TAG_YOUTH, "DROP: TEAM-PAGE remove-all — JS sent no wording, so it is not offered; nothing done")
        return
    }
    YouthTeamRemoveDialogs.confirm(this, words.confirm) {
        TeamPageSession.progress = YouthTeamRemoveDialogs.progress(this, words.progressTitle)
        if (!dispatchYouth(TeamPageScripts.OP_REMOVE_ALL, YOUTH_NO_CHANGE) { seq ->
                TeamPageScripts.startRemoveAll(seq, teamId)
            }
        ) TeamPageSession.closeProgress()
    }
}

/** The team and its games together. */
internal fun SettingsActivity.confirmDeleteTeamAndGames() {
    val page = TeamPageSession.page ?: return dropNoPage("delete-team")
    val teamId = TeamPageSession.teamId ?: return dropNoPage("delete-team")
    val confirm = page.prompts.deleteTeam ?: run {
        Log.w(TAG_YOUTH, "DROP: TEAM-PAGE delete-team — no confirm wording; nothing asked and nothing deleted")
        return
    }
    YouthTeamRemoveDialogs.confirm(this, confirm) {
        dispatchYouth(TeamPageScripts.OP_DELETE, YOUTH_NO_CHANGE) { seq ->
            TeamPageScripts.deleteTeam(seq, teamId)
        }
    }
}

private fun SettingsActivity.dropNoPage(what: String) {
    Log.w(TAG_YOUTH, "DROP: TEAM-PAGE $what — no page is loaded for this screen; nothing done")
}

// ─── answers ────────────────────────────────────────────────────────────────────────────────────────

/**
 * Every team-page answer. Routed here by one line in `handleYouthResult`, which is what let this family
 * avoid adding cases to [YouthResult]'s exhaustive `when`s.
 *
 * ⚠️ The seq is accepted against the SHARED tracker, with the op it was sent as, so a stale or duplicated
 * answer changes nothing — and the poll is exempt, because A5 sends many and each is its own request.
 */
internal fun SettingsActivity.handleTeamPageResult(result: TeamPageResult) {
    val op = when (result) {
        is TeamPageResult.Unreadable -> {
            Log.w(TAG_YOUTH, "DROP: TEAM-PAGE answer unreadable (${result.reason}); ignored")
            TeamPageSession.loading = false
            TeamPageSession.closeProgress()
            refreshSportsScreens()
            return
        }
        is TeamPageResult.Page -> TeamPageScripts.OP_PAGE
        is TeamPageResult.CalendarOp -> result.op
        is TeamPageResult.RemoveAllStarted -> TeamPageScripts.OP_REMOVE_ALL
        is TeamPageResult.RemoveAllProgress -> TeamPageScripts.OP_PROGRESS
        is TeamPageResult.Deleted -> TeamPageScripts.OP_DELETE
        is TeamPageResult.Failed -> result.op
    }
    if (!SportsYouthSession.requests.accept(result.seq, op)) {
        Log.w(TAG_YOUTH, "DROP: TEAM-PAGE $op seq=${result.seq} — stale or unknown answer; ignored")
        return
    }

    when (result) {
        is TeamPageResult.Page -> {
            if (result.seq != TeamPageSession.pageSeq) {
                // An earlier team's answer. Dropping it is the whole point of `pageSeq`: this payload
                // carries destructive confirm sentences, and showing another team's would offer to remove
                // games the household is not looking at.
                Log.w(TAG_YOUTH, "DROP: TEAM-PAGE page seq=${result.seq} — for a team screen no longer open; ignored")
            } else {
                TeamPageSession.loading = false
                TeamPageSession.page = result.page
            }
        }

        is TeamPageResult.CalendarOp -> {
            TeamPageSession.closeProgress()
            // JS's sentence, verbatim — the same thing the phone shows for the same op.
            if (result.message.isNotEmpty()) {
                Toast.makeText(applicationContext, result.message, Toast.LENGTH_LONG).show()
            }
            // The counts and the calendar rows have changed, so re-read rather than patch them here.
            TeamPageSession.teamId?.let { loadTeamPageFromJs(it) }
        }

        is TeamPageResult.RemoveAllStarted -> {
            TeamPageSession.runToken = result.token
            Log.i(TAG_YOUTH, "TEAM-PAGE: remove-all started token=${result.token}")
            pollTeamRemoveAll()
        }

        is TeamPageResult.RemoveAllProgress -> {
            TeamPageSession.progress?.update(result.done, result.total)
            if (!result.finished) {
                // 🔴 ONLY `finished` ENDS THE SHEET. An unknown token arrives as Failed, never here, so a
                // run we cannot follow can never be reported as done.
                pollTeamRemoveAll()
            } else {
                TeamPageSession.cancelTick()
                TeamPageSession.closeProgress()
                TeamPageSession.runToken = null
                val title = TeamPageSession.page?.prompts?.removeAll?.resultTitle.orEmpty()
                // A5's result, in JS's words. It already distinguishes success from a partial run, so
                // nothing here reads `failed` to re-word it.
                YouthTeamRemoveDialogs.result(this, title, result.message) {
                    TeamPageSession.teamId?.let { loadTeamPageFromJs(it) }
                    refreshSportsScreens()
                }
                Log.i(TAG_YOUTH, "TEAM-PAGE: remove-all finished failed=${result.failed}")
            }
        }

        is TeamPageResult.Deleted -> {
            Log.i(TAG_YOUTH, "TEAM-PAGE: delete ok closed=${result.closed}")
            // The roster JS just stored, mirrored verbatim (contract row 107) — without this the Kids'
            // teams list keeps showing the team until the next sync, which reads as the delete failing.
            val mirror = result.teams?.let { YouthResult.mirrorJson(it) }
            if (mirror != null) {
                HalitePreferences(this).sports.selectedTeamsJson = mirror
            } else {
                Log.w(TAG_YOUTH, "DROP: TEAM-PAGE delete ok but " +
                    (if (result.teams == null) "this dashboard returned no roster" else "the returned roster is unreadable") +
                    "; the Kids' teams list refreshes at the next sync")
            }
            TeamPageSession.forget()
            if (result.closed) {
                supportFragmentManager.popBackStack(
                    YOUTH_TEAM_TAG, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE
                )
            }
            loadYouthPlayersFromJs()
        }

        is TeamPageResult.Failed -> {
            TeamPageSession.loading = false
            TeamPageSession.cancelTick()
            TeamPageSession.closeProgress()
            if (op == TeamPageScripts.OP_PROGRESS) TeamPageSession.runToken = null
            if (result.updateNeeded) {
                Log.w(TAG_YOUTH, "DROP: TEAM-PAGE $op — this dashboard's dashieSports predates the team page; nothing written")
            } else {
                Log.w(TAG_YOUTH, "TEAM-PAGE: $op refused by the dashboard: ${result.error}")
            }
            // ⚠️ NO EXEMPTION LIST, unlike `youthFailureToast`: every op in this family is something the
            // household just tapped, so silence after a tap on a destructive control must never happen.
            Toast.makeText(applicationContext, teamPageFailureToast(result), Toast.LENGTH_LONG).show()
        }

        is TeamPageResult.Unreadable -> Unit // handled above
    }
    refreshSportsScreens()
}

/**
 * One tick of A5's poll.
 *
 * ⚠️ POLLED RATHER THAN PUSHED because Settings has no JS→Kotlin push channel (§3 of the structure doc:
 * zero hits for `postMessage`/`onSettingsEvent` under `halite/settings/`). The run state lives in the JS
 * module keyed by token, so a poll that arrives after the run finished still returns the finished tally and
 * its sentence — the result cannot be missed by a late poll.
 */
private fun SettingsActivity.pollTeamRemoveAll() {
    val token = TeamPageSession.runToken ?: return
    TeamPageSession.schedule(POLL_MS) {
        // Re-read inside the tick: the screen may have closed, and then the run continues in JS without us.
        val live = TeamPageSession.runToken
        if (live == null || isDestroyed) {
            Log.i(TAG_YOUTH, "TEAM-PAGE: poll stopped; the run continues in the dashboard")
            return@schedule
        }
        dispatchYouth(TeamPageScripts.OP_PROGRESS, dropToast = null) { seq ->
            TeamPageScripts.progress(seq, live)
        }
    }
    Log.i(TAG_YOUTH, "TEAM-PAGE: polling token=$token")
}
