package com.dashieapp.Dashie.halite.settings.pages.sports

import org.json.JSONArray
import org.json.JSONObject

/**
 * The six team-page scripts the native screens inject, and the answers they come back with
 * (`JS_KOTLIN_CONTRACTS` row **274**; the JS half shipped in phase 2, `dashieapp_staging` `29ea5cc18`).
 *
 * Phase 3 unit 4's wire half.
 *
 * 🔴 **EVERY MEMBER IS CALLED BY ITS FULL LITERAL NAME.** `lint:bridge-members` greps Kotlin for
 * `dashieSports.<name>(` to prove the member exists in JS; an alias or an interpolated name hides the call
 * from it. The `typeof` guard may interpolate (no parenthesis follows it); the call may not. ⇒ **this file
 * is the moment row 274's six members come under that gate** — until now it recorded them as green with no
 * native caller.
 *
 * 🔴 **`confirmed: true` IS PASSED AS A JS BOOLEAN LITERAL, and only from a path that has shown a dialog.**
 * The bridge fails closed without it (`error: "not confirmed"`), which is the only thing standing between a
 * native caller and removing a season of a child's games with nothing asked. A `"true"` string would also
 * be accepted by JS, but writing the literal keeps the intent visible here.
 *
 * ## Why these results are their own type and not [YouthResult] cases
 *
 * ⚠️ **A RECORDED DEVIATION FROM THE PLAN, and it REMOVES a hazard the plan was built around.** §4 had the
 * team page's answers arriving as new `YouthResult` subclasses plus a ~70-line dispatch edit. `YouthResult`
 * is a sealed class with two exhaustive `when`s over it (`SportsYouthDispatch.kt`), and Kotlin 2.2.0 with
 * same-package subclassing means **adding a case breaks the build for every other thread in this shared
 * clone until the dispatch handles it** — which is why that work was scheduled as one indivisible commit.
 *
 * Giving the team page its own result type costs nothing and buys that back: no existing `when` changes
 * shape, so nothing breaks mid-landing and the unit can be reviewed in pieces. 📌 The seam that actually
 * matters is still SHARED: **one native callback** (`DashieNative.onSportsYouthResult`) carries both
 * families, so there is no second `@JavascriptInterface` method (O -79's rule), and the `tp-` op prefix
 * makes the two namespaces incapable of colliding. [handles] is the one-line router.
 */
object TeamPageScripts {

    /**
     * Every op this family answers to. 🔴 THE PREFIX IS LOAD-BEARING: it is what lets [TeamPageResult.parse]
     * decline another family's answer without knowing anything about it, and what guarantees a new op here
     * can never shadow one of `YouthScripts`'.
     */
    const val PREFIX = "tp-"

    const val OP_PAGE = "tp-page"
    const val OP_REMOVE_CALENDAR = "tp-remove-cal"
    const val OP_ADD_CALENDAR = "tp-add-cal"
    const val OP_REMOVE_ALL = "tp-remove-all"
    const val OP_PROGRESS = "tp-progress"
    const val OP_DELETE = "tp-delete"

    fun page(seq: Int, teamId: String): String = script(OP_PAGE, seq, "getYouthTeamPage", """
        const r = await window.dashieSports.getYouthTeamPage(${q(teamId)});
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    fun removeFromCalendar(seq: Int, teamId: String, calendarId: String): String =
        script(OP_REMOVE_CALENDAR, seq, "removeYouthTeamGamesFromCalendar", """
        const r = await window.dashieSports.removeYouthTeamGamesFromCalendar(${q(teamId)}, ${q(calendarId)}, true);
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    fun addToCalendar(seq: Int, teamId: String, calendarId: String): String =
        script(OP_ADD_CALENDAR, seq, "addYouthTeamGamesToCalendar", """
        const r = await window.dashieSports.addYouthTeamGamesToCalendar(${q(teamId)}, ${q(calendarId)}, true);
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    fun startRemoveAll(seq: Int, teamId: String): String =
        script(OP_REMOVE_ALL, seq, "startYouthTeamRemoveAll", """
        const r = await window.dashieSports.startYouthTeamRemoveAll(${q(teamId)}, true);
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    /**
     * A5's poll. ⚠️ Sent repeatedly while the sheet is up, so it must stay side-effect free on the JS side —
     * it is, by construction: the run state lives in the module keyed by token and the member only reads it.
     */
    fun progress(seq: Int, token: String): String =
        script(OP_PROGRESS, seq, "getYouthTeamRemoveAllProgress", """
        const r = await window.dashieSports.getYouthTeamRemoveAllProgress(${q(token)});
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    fun deleteTeam(seq: Int, teamId: String): String =
        script(OP_DELETE, seq, "deleteYouthTeamAndGames", """
        const r = await window.dashieSports.deleteYouthTeamAndGames(${q(teamId)}, true);
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    /**
     * Arguments are JSON-quoted, never concatenated: a calendar id and a team id are household data, and a
     * quote in either must not be able to close the string and run as code.
     */
    private fun q(v: String) = JSONObject.quote(v)

    /**
     * The same envelope `YouthScripts.script` uses, and the same single callback — one forwarder for both
     * families. An old dashboard without the member answers `update needed` instead of throwing into an
     * async IIFE nobody sees.
     */
    private fun script(op: String, seq: Int, member: String, call: String): String = """
(async () => {
    const seq = $seq;
    const send = (o) => window.DashieNative.onSportsYouthResult(JSON.stringify(Object.assign({}, o, {op: '$op', seq: seq})));
    try {
        if (!window.dashieSports || typeof window.dashieSports.$member !== 'function') {
            send({ok: false, error: '${YouthResult.UPDATE_NEEDED}'});
            return;
        }$call
    } catch (e) {
        send({ok: false, error: (e && e.message) || '$op failed'});
    }
})()
""".trim()
}

/**
 * One team-page answer, parsed where it is testable without a bridge.
 *
 * 🔴 **THE PARSE IS TESTED AGAINST A FIXTURE THE PRODUCER WROTE**, not one written here:
 * `app/src/test/resources/sports/team-page-bridge-results.json` is generated by
 * `scripts/gen-team-page-fixture.mjs` driving the real bridge, and `npm run lint:team-page-fixture` fails
 * when it and the JS disagree. That exists because six wrong field names survived a **mutation-proven**
 * suite on 2026-11-17: mutate a parse and its hand-written fixture stops matching, so the leg reds and the
 * mutant dies — the suite passes its own strictest standard while being wrong about the wire, because
 * nothing in that loop ever touches the producer (trap 521). ⇒ **do not add a hand-written JSON literal to
 * this file's tests; add a capture to the generator.**
 */
sealed class TeamPageResult {
    abstract val seq: Int

    /** `getYouthTeamPage` — the whole screen. */
    data class Page(override val seq: Int, val page: YouthTeamPage) : TeamPageResult()

    /**
     * A per-calendar add or remove. [message] is JS's sentence and the ONLY thing shown.
     *
     * ⚠️ `tally` IS DELIBERATELY NOT READ. The wire carries one, but it holds the counts JS already turned
     * into [message] (`calendarOpSentence`) — reading it to render a number of our own would be Kotlin
     * re-deriving the sentence it was handed, which is how two surfaces end up reporting the same operation
     * differently. It is named here so the omission is a decision rather than an oversight.
     */
    data class CalendarOp(
        override val seq: Int,
        val op: String,
        val changed: Boolean,
        val message: String
    ) : TeamPageResult()

    /** `startYouthTeamRemoveAll` — the poll token. */
    data class RemoveAllStarted(override val seq: Int, val token: String) : TeamPageResult()

    /**
     * One poll. 🔴 [finished] IS THE ONLY THING THAT MAY CLOSE THE SHEET. An unknown token answers
     * `{ok: false}` and so arrives here as [Failed], never as a finished run — the bridge is explicit that
     * answering `finished: true` for a token it never issued would close the tablet's progress sheet over a
     * run that is still deleting games.
     */
    data class RemoveAllProgress(
        override val seq: Int,
        val done: Int,
        val total: Int,
        val finished: Boolean,
        val message: String,
        val failed: Boolean
    ) : TeamPageResult()

    /**
     * `deleteYouthTeamAndGames`. [closed] = JS says the screen should go.
     *
     * 🔴 [teams] IS THE ROSTER, AND IT MUST BE MIRRORED. Native Settings mirror JS's roster verbatim
     * (contract row 107), so without it the tablet deletes a team, closes the screen, and the Kids' teams
     * list still shows the team until the next sync — which a household reads as the delete having failed,
     * so they delete it again. JS forwards it as of `dashieapp_staging` 2026-11-17; a dashboard that
     * returns none sends `null`, which is NOT a failure (the delete happened) and must be logged rather
     * than mirrored as an empty list.
     */
    data class Deleted(
        override val seq: Int,
        val changed: Boolean,
        val closed: Boolean,
        val teams: JSONArray?
    ) : TeamPageResult()

    /** JS's own refusal text, verbatim. */
    data class Failed(override val seq: Int, val op: String, val error: String) : TeamPageResult() {
        val updateNeeded: Boolean get() = error == YouthResult.UPDATE_NEEDED
    }

    data class Unreadable(val op: String, val reason: String) : TeamPageResult() {
        override val seq: Int get() = -1
    }

    companion object {
        /** Does this answer belong to the team page? Cheap, and the only thing the dispatch needs to ask. */
        fun handles(json: String): Boolean = opOf(json)?.startsWith(TeamPageScripts.PREFIX) == true

        private fun opOf(json: String): String? =
            try { JSONObject(json).opt("op") as? String } catch (e: Exception) { null }

        /**
         * Parse one answer, or return null when it is **not this family's** — which is what lets the dispatch
         * route with one line and no knowledge of either namespace.
         */
        fun parse(json: String): TeamPageResult? {
            val o = try { JSONObject(json) } catch (e: Exception) { return null }
            val op = (o.opt("op") as? String)?.takeIf { it.startsWith(TeamPageScripts.PREFIX) } ?: return null
            val seq = (o.opt("seq") as? Number)?.toInt() ?: return Unreadable(op, "no seq")
            if (o.opt("ok") != true) {
                return Failed(seq, op, (o.opt("error") as? String)?.takeIf { it.isNotEmpty() } ?: "$op failed")
            }
            return when (op) {
                TeamPageScripts.OP_PAGE -> YouthTeamPage.parse(o.optJSONObject("page"))
                    ?.let { Page(seq, it) }
                    // 🔴 AN UNREADABLE PAGE IS NOT AN EMPTY PAGE. Drawing a half-parsed screen would put rows
                    // a household can act on next to counts that came from nowhere, so this is a refusal.
                    ?: Unreadable(op, "the page could not be read")
                TeamPageScripts.OP_REMOVE_CALENDAR, TeamPageScripts.OP_ADD_CALENDAR -> CalendarOp(
                    seq = seq,
                    op = op,
                    changed = o.opt("changed") == true,
                    message = o.optString("message", "")
                )
                TeamPageScripts.OP_REMOVE_ALL ->
                    (o.opt("token") as? String)?.takeIf { it.isNotEmpty() }?.let { RemoveAllStarted(seq, it) }
                        // No token means nothing to poll: reporting a start we cannot follow would leave the
                        // sheet up forever with no way to learn the run's outcome.
                        ?: Unreadable(op, "started with no token")
                TeamPageScripts.OP_PROGRESS -> RemoveAllProgress(
                    seq = seq,
                    done = (o.opt("done") as? Number)?.toInt() ?: 0,
                    total = (o.opt("total") as? Number)?.toInt() ?: 0,
                    // Strict `== true`: a missing key must read as "still running", never as finished.
                    finished = o.opt("finished") == true,
                    message = o.optString("message", ""),
                    failed = o.opt("failed") == true
                )
                TeamPageScripts.OP_DELETE -> Deleted(
                    seq = seq,
                    changed = o.opt("changed") == true,
                    closed = o.opt("closed") == true,
                    // JSON null stays null — never an empty array, which would mirror a roster of no teams.
                    teams = o.opt("teams") as? JSONArray
                )
                else -> Unreadable(op, "unknown team-page op $op")
            }
        }
    }
}

/**
 * What a team-page refusal shows.
 *
 * ⚠️ EVERY ONE OF THESE OPS IS SOMETHING THE HOUSEHOLD JUST ASKED FOR — there is no read-on-open among them
 * — so unlike `youthFailureToast` there is no exemption list: silence after a tap on a destructive control
 * is the one outcome that must never happen. An old dashboard gets the update line; anything else gets JS's
 * own words.
 */
fun teamPageFailureToast(failed: TeamPageResult.Failed): String = when {
    failed.updateNeeded -> YOUTH_UPDATE_TOAST
    else -> failed.error
}
