package com.dashieapp.Dashie.halite.settings.pages.sports

import android.util.Log
import android.widget.Toast
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.settings.SettingsActivity
import com.dashieapp.Dashie.halite.settings.schema.wiring.YouthTeamEditState
import com.dashieapp.Dashie.halite.settings.dialogs.EventThemePrompt
import com.dashieapp.Dashie.halite.settings.schemas.YouthCalendar
import com.dashieapp.Dashie.halite.settings.schemas.YouthSport
import org.json.JSONArray

/**
 * The native youth-team screens' round trips to `window.dashieSports` (Thread A s198; O -79 approved
 * `staging 80bce1413`): sending a request, the one answer listener, the 15 s expiry, and what each answer does.
 * The screens themselves are `SportsYouthSettings.kt`.
 *
 * 🔴 ONE WRITE PATH. Every change is `saveYouthTeam` / `removeYouthTeam` — the methods the phone's web form calls —
 * through [YouthScripts]; Kotlin never edits the roster itself. The mirror (contract row 107) is written only from the roster JS returns
 * after a successful save, verbatim, because a local save does not reach Kotlin until the next cloud converge
 * (`settings-store.js:722`).
 *
 * 🔴 NO OPTIMISTIC UI. Save shows "Saving…" until the answer lands; a refusal keeps the draft and shows JS's own
 * words; no answer in 15 s is a `DROP:` and a Toast; a late or unknown answer is a `DROP:` and is not applied.
 */
internal object SportsYouthSession {
    var calendars: List<YouthCalendar> = emptyList()
    var calendarsLoading = false
    var sports: List<YouthSport> = emptyList()
    var sportsLoading = false
    /** teamId → the kids on it (2026-09-16), for the Kids' teams summary lines. */
    var players: Map<String, List<String>> = emptyMap()
    var playersLoading = false
    /** The pickable children for the "Who plays" screen. Household-wide, so fetched once per page. */
    var kids: List<com.dashieapp.Dashie.halite.settings.schemas.YouthKid> = emptyList()
    var kidsLoading = false
    /** D-429 C5 ②: the open team's import source (JS-worded), or null = no "Check for updates" row. */
    var source: com.dashieapp.Dashie.halite.settings.schemas.YouthSource? = null
    /** Which team [source] belongs to — an answer for a team no longer open is dropped, never shown on another team. */
    var sourceTeamId: String? = null
    /** The seq of the LATEST source read: only that answer may set [source] (an earlier team's late answer is dropped). */
    var sourceSeq: Int = -1
    var sourceLoading = false
    val requests = YouthRequests()
}

internal const val TAG_YOUTH = "SportsYouth"
internal const val YOUTH_TEAM_TAG = "sports_youth_team"
internal const val YOUTH_NO_CHANGE = "Couldn't reach the dashboard — no change saved"

/** Register the one answer listener. Re-assigned on every dispatch, like the Sports page's other listeners. */
internal fun SettingsActivity.wireYouthResults() {
    com.dashieapp.Dashie.halite.settings.sportsDelegateOrDrop(
        site = "wireYouthResults",
        lost = "the youth-team answer listener"
    )?.let { delegate -> delegate.onSportsYouthResult = { json -> runOnUiThread { handleYouthResult(json) } } }
}

/** Send one youth request. False when it did not go out, and then the caller changes nothing. */
internal fun SettingsActivity.dispatchYouth(op: String, dropToast: String?, build: (Int) -> String): Boolean {
    val wv = SettingsActivity.webViewProvider?.invoke() ?: run {
        Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH $op — no dashboard WebView; nothing sent")
        dropToast?.let { Toast.makeText(applicationContext, it, Toast.LENGTH_SHORT).show() }
        return false
    }
    wireYouthResults()
    val seq = SportsYouthSession.requests.start(op)
    val js = build(seq)
    wv.post { wv.evaluateJavascript(js, null) }
    android.os.Handler(android.os.Looper.getMainLooper())
        .postDelayed({ expireYouthRequests() }, YouthRequests.TIMEOUT_MS)
    Log.i(TAG_YOUTH, "SPORTS-YOUTH: $op seq=$seq dispatched")
    return true
}

private fun SettingsActivity.expireYouthRequests() {
    for ((seq, op) in SportsYouthSession.requests.expire()) {
        Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH $op seq=$seq — no answer in ${YouthRequests.TIMEOUT_MS / 1000} s")
        when (op) {
            "calendars" -> SportsYouthSession.calendarsLoading = false
            "sports" -> SportsYouthSession.sportsLoading = false
            "players" -> SportsYouthSession.playersLoading = false
            "kids" -> SportsYouthSession.kidsLoading = false
            "source" -> SportsYouthSession.sourceLoading = false
            // 🔴 A LOST TEAM-PAGE ANSWER MUST TAKE THE PROGRESS SHEET WITH IT. That sheet is deliberately
            // not cancellable, so without this a dropped answer would leave a household staring at a
            // spinner they cannot dismiss, over a run whose outcome they can never learn — strictly worse
            // than the "Saving…" case this timeout was built for. The `else` below would also have reset
            // `YouthTeamEditState.saving`, which belongs to a form this family does not use.
            TeamPageScripts.OP_PAGE, TeamPageScripts.OP_REMOVE_CALENDAR, TeamPageScripts.OP_ADD_CALENDAR,
            TeamPageScripts.OP_REMOVE_ALL, TeamPageScripts.OP_PROGRESS, TeamPageScripts.OP_DELETE -> {
                TeamPageSession.loading = false
                TeamPageSession.cancelTick()
                TeamPageSession.closeProgress()
                if (op == TeamPageScripts.OP_PROGRESS) TeamPageSession.runToken = null
                // Quiet for the page READ: its screen shows what it has, and a Toast on a failed refresh
                // would fire on every team opened against an unreachable dashboard. Loud for everything
                // else, because the household tapped it.
                if (op != TeamPageScripts.OP_PAGE) {
                    Toast.makeText(applicationContext, "No answer from the dashboard — no change saved", Toast.LENGTH_LONG).show()
                }
            }
            else -> {
                YouthTeamEditState.saving = false
                Toast.makeText(applicationContext, "No answer from the dashboard — no change saved", Toast.LENGTH_LONG).show()
            }
        }
    }
    if (!isDestroyed) refreshSportsScreens()
}

/** The sport list, for the Sport screen and the Kids' teams sublabels. Quiet on a missing WebView (page open). */
internal fun SettingsActivity.loadYouthSportsFromJs() {
    if (SportsYouthSession.sportsLoading) return
    SportsYouthSession.sportsLoading = true
    if (!dispatchYouth("sports", null) { YouthScripts.listSports(it) }) SportsYouthSession.sportsLoading = false
}

/**
 * The pickable children for the "Who plays" picker. Quiet on a missing WebView, like the sport list.
 *
 * 📌 Fetched on page entry rather than when the picker opens: it is household-wide, so one read serves every
 * team screen, and a picker that had to wait for a round trip on open would show "Loading…" on every visit.
 */
internal fun SettingsActivity.loadYouthKidsFromJs() {
    if (SportsYouthSession.kidsLoading) return
    SportsYouthSession.kidsLoading = true
    if (!dispatchYouth("kids", dropToast = null) { seq -> YouthScripts.kids(seq) }) {
        SportsYouthSession.kidsLoading = false
    }
}

/** Each team's players, for the Kids' teams summary lines. Quiet on a missing WebView, like the sport list. */
internal fun SettingsActivity.loadYouthPlayersFromJs() {
    if (SportsYouthSession.playersLoading) return
    SportsYouthSession.playersLoading = true
    if (!dispatchYouth("players", null) { YouthScripts.listPlayers(it) }) SportsYouthSession.playersLoading = false
}

/**
 * D-429 C5 ②: the open team's import source, for the "Check for updates" row. Quiet on a missing WebView (no row).
 * Cleared first, so a team screen never shows the PREVIOUS team's switch while the answer is in flight.
 */
internal fun SettingsActivity.loadYouthSourceFromJs(teamId: String) {
    SportsYouthSession.source = null
    SportsYouthSession.sourceTeamId = teamId
    SportsYouthSession.sourceLoading = true
    if (!dispatchYouth("source", dropToast = null) { seq -> SportsYouthSession.sourceSeq = seq; YouthScripts.source(seq, teamId) }) {
        SportsYouthSession.sourceLoading = false
    }
}

/** D-429 C5 ②: the household flipped "Check for updates". JS writes it and answers with the new worded state. */
internal fun SettingsActivity.setYouthSourceFromJs(on: Boolean) {
    val teamId = SportsYouthSession.sourceTeamId ?: run {
        Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH source-set — no team's source is open; nothing sent")
        return
    }
    dispatchYouth("source-set", YOUTH_NO_CHANGE) { seq -> YouthScripts.setSource(seq, teamId, on) }
}

internal fun SettingsActivity.loadYouthCalendarsFromJs() {
    SportsYouthSession.calendarsLoading = true
    if (!dispatchYouth("calendars", "Couldn't reach the dashboard") { YouthScripts.listCalendars(it) }) {
        SportsYouthSession.calendarsLoading = false
    }
}

/** Every youth answer. Applied only for a pending request with the op it was sent as. */
internal fun SettingsActivity.handleYouthResult(json: String) {
    // 🔴 THE TEAM PAGE'S ANSWERS ARE ROUTED OFF FIRST, and this one line is why phase 3 did not need to add
    // cases to [YouthResult] — a sealed class with two exhaustive `when`s below, where a new case breaks the
    // build for every other thread in this shared clone until both are updated. `TeamPageResult.parse`
    // returns null for anything that is not a `tp-` op, so this cannot swallow an answer of this family's.
    // The seam that matters is still shared: ONE callback carries both, which is why the route is here and
    // not in a second @JavascriptInterface method (O -79).
    TeamPageResult.parse(json)?.let { handleTeamPageResult(it); return }

    val result = YouthResult.parse(json)
    val op = when (result) {
        is YouthResult.Unreadable -> {
            Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH answer unreadable (${result.reason}); ignored")
            return
        }
        is YouthResult.Calendars -> "calendars"
        is YouthResult.Sports -> "sports"
        is YouthResult.Players -> "players"
        is YouthResult.Kids -> "kids"
        is YouthResult.Saved -> "save"
        is YouthResult.Removed -> "remove"
        is YouthResult.Source -> "source"
        is YouthResult.SourceSet -> "source-set"
        is YouthResult.Failed -> result.op
    }
    if (!SportsYouthSession.requests.accept(result.seq, op)) {
        Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH $op seq=${result.seq} — stale or unknown answer; ignored")
        return
    }
    when (result) {
        is YouthResult.Calendars -> {
            SportsYouthSession.calendars = result.list
            SportsYouthSession.calendarsLoading = false
        }
        is YouthResult.Sports -> {
            SportsYouthSession.sports = result.list
            SportsYouthSession.sportsLoading = false
        }
        is YouthResult.Players -> {
            SportsYouthSession.players = result.byTeam
            SportsYouthSession.playersLoading = false
        }
        is YouthResult.Kids -> {
            SportsYouthSession.kids = result.list
            SportsYouthSession.kidsLoading = false
        }
        is YouthResult.Saved -> {
            Log.i(TAG_YOUTH, "SPORTS-YOUTH: save ok team=${result.teamId}")
            finishYouthWrite(result.teams, "save")
            if (result.renameFailed > 0) {
                Toast.makeText(applicationContext, "Team saved, but ${result.renameFailed} calendar name(s) could not be updated",
                    Toast.LENGTH_LONG).show()
            }
            // ⚖️ John, 2026-09-24: prompt on the FIRST sports activation. The decision is JS's
            // (`shouldOfferThemePrompt`, computed once in `saveRoster` for all three writers) and arrives on the
            // save answer; this only renders it.
            //
            // 🔴 AFTER `finishYouthWrite`, NEVER BEFORE. That call closes the team screen, so asking first would
            // put the dialog behind a screen that is about to pop — on the tablet it reads as a prompt that
            // flashed and vanished, which is worse than no prompt because the household saw something happen.
            //
            // ⚠️ AND AFTER THE RENAME TOAST, so a save with a real problem to report says that first rather than
            // burying it under a question about theming.
            if (result.offerThemePrompt) {
                EventThemePrompt.offer(this, result.teamName)
            }
        }
        is YouthResult.Removed -> {
            Log.i(TAG_YOUTH, "SPORTS-YOUTH: remove ok team=${result.teamId}")
            finishYouthWrite(result.teams, "remove")
        }
        is YouthResult.Source -> {
            if (result.seq != SportsYouthSession.sourceSeq) {
                Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH source seq=${result.seq} — answer for a team screen no longer open; ignored")
            } else {
                SportsYouthSession.sourceLoading = false
                SportsYouthSession.source = result.source
            }
        }
        is YouthResult.SourceSet -> {
            // JS answers with the NEW worded state; keep the old one only if it sent none (never invent a sentence).
            SportsYouthSession.source = result.source ?: SportsYouthSession.source
        }
        is YouthResult.Failed -> {
            when (op) {
                "calendars" -> SportsYouthSession.calendarsLoading = false
                "sports" -> SportsYouthSession.sportsLoading = false
                "players" -> SportsYouthSession.playersLoading = false
                "source" -> SportsYouthSession.sourceLoading = false
                "source-set" -> Unit // the switch re-reads SportsYouthSession.source, which did not change
                else -> YouthTeamEditState.saving = false
            }
            if (result.updateNeeded) {
                Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH $op — the dashboard's dashieSports predates the youth screens; nothing written")
            } else {
                Log.w(TAG_YOUTH, "SPORTS-YOUTH: $op refused by the dashboard: ${result.error}")
            }
            youthFailureToast(result)?.let { Toast.makeText(applicationContext, it, Toast.LENGTH_LONG).show() }
        }
        is YouthResult.Unreadable -> Unit
    }
    refreshSportsScreens()
}

/** After a successful write: mirror JS's roster verbatim (contract row 107) (when this dashboard returned one), then close the team. */
private fun SettingsActivity.finishYouthWrite(teams: JSONArray?, op: String) {
    YouthTeamEditState.saving = false
    val mirror = teams?.let { YouthResult.mirrorJson(it) }
    if (mirror != null) {
        HalitePreferences(this).sports.selectedTeamsJson = mirror
    } else {
        Log.w(TAG_YOUTH, "DROP: SPORTS-YOUTH $op ok but " +
            (if (teams == null) "this dashboard returned no roster" else "the returned roster is unreadable") +
            "; the Kids' teams list refreshes at the next sync")
    }
    supportFragmentManager.popBackStack(YOUTH_TEAM_TAG, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
    // A save can change the team's calendars, and so who plays on it.
    loadYouthPlayersFromJs()
}
