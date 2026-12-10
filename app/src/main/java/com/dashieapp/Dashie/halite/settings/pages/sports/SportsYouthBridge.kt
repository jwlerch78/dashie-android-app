package com.dashieapp.Dashie.halite.settings.pages.sports

import com.dashieapp.Dashie.halite.preferences.SportsRoster
import com.dashieapp.Dashie.halite.settings.schemas.YouthCalendar
import com.dashieapp.Dashie.halite.settings.schemas.YouthKid
import com.dashieapp.Dashie.halite.settings.schemas.YouthSource
import com.dashieapp.Dashie.halite.settings.schemas.YouthSport
import org.json.JSONArray
import org.json.JSONObject

/**
 * The scripts the native youth-team screens inject (Thread A s198; contract row 107).
 *
 * 🔴 EVERY MEMBER IS CALLED BY ITS FULL LITERAL NAME. `lint:bridge-members` greps Kotlin for `dashieSports.<name>(` to
 * prove each member exists in JS; an alias or an interpolated name would hide the call from it. The `typeof` guard may
 * interpolate (no parenthesis follows it), the call may not.
 *
 * Every script answers through ONE callback, `DashieNative.onSportsYouthResult`, carrying `{op, seq, …}` — one
 * forwarder instead of four, because `DashieJSBridge.kt` has no room for four (O -79). An old dashboard without the
 * member answers `{ok: false, error: 'update needed'}` instead of throwing into an async IIFE nobody sees.
 */
object YouthScripts {

    fun listCalendars(seq: Int): String = script("calendars", seq, "listYouthTeamCalendars", """
        const list = await window.dashieSports.listYouthTeamCalendars();
        send({ok: true, list: Array.isArray(list) ? list : []});""")

    fun listSports(seq: Int): String = script("sports", seq, "listYouthSports", """
        const list = await window.dashieSports.listYouthSports();
        send({ok: true, list: Array.isArray(list) ? list : []});""")

    /**
     * Each kids' team's players, for the summary line (John, 2026-09-16: "soccer - 1 calendar - jack, charlie"). Players
     * are the children assigned to the team's calendars — JS decides that (`youth-team-players.js`), Kotlin only renders.
     */
    fun listPlayers(seq: Int): String = script("players", seq, "listYouthTeamPlayers", """
        const list = await window.dashieSports.listYouthTeamPlayers();
        send({ok: true, list: Array.isArray(list) ? list : []});""")

    /**
     * The children this household could put on a team, for the "Who plays" picker (contract row 107).
     *
     * 📌 A different question from [listPlayers], which answers *which names does each team show*. This one is
     * household-wide and carries ids, so a row can be ticked — the property that lets a household CORRECT a
     * wrong derivation rather than only read it.
     */
    fun kids(seq: Int): String = script("kids", seq, "listYouthTeamKids", """
        const list = await window.dashieSports.listYouthTeamKids();
        send({ok: true, list: Array.isArray(list) ? list : []});""")

    /** @param draftJson [com.dashieapp.Dashie.halite.settings.schema.wiring.YouthTeamEditState.toDraftJson] */
    fun save(seq: Int, draftJson: String): String = script("save", seq, "saveYouthTeam", """
        const r = await window.dashieSports.saveYouthTeam(${JSONObject.quote(draftJson)});
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    fun remove(seq: Int, teamId: String): String = script("remove", seq, "removeYouthTeam", """
        const r = await window.dashieSports.removeYouthTeam(${JSONObject.quote(teamId)});
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    /**
     * D-429 C5 ②: the team's import source for the "Check for updates" row. JS answers `source: null` when the team has
     * no linked source (or this runtime has no import service — kiosk), and the screen then draws no row.
     */
    fun source(seq: Int, teamId: String): String = script("source", seq, "getYouthTeamSource", """
        const r = await window.dashieSports.getYouthTeamSource(${JSONObject.quote(teamId)});
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    /** `on` is written as a JS boolean LITERAL, never a string ("false" would be truthy on the JS side). */
    fun setSource(seq: Int, teamId: String, on: Boolean): String = script("source-set", seq, "setYouthTeamSourceUpdates", """
        const r = await window.dashieSports.setYouthTeamSourceUpdates(${JSONObject.quote(teamId)}, $on);
        send(r && typeof r === 'object' ? r : {ok: false, error: 'no answer'});""")

    // Arguments are JSON-quoted (`JSONObject.quote`), never concatenated: a team name is household text, and a quote in
    // it must not be able to close the string and run as code.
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
 * The `onSportsYouthResult` payload, parsed where it is testable without a bridge (this delegate family's rule).
 */
sealed class YouthResult {
    abstract val seq: Int

    data class Calendars(override val seq: Int, val list: List<YouthCalendar>) : YouthResult()
    data class Sports(override val seq: Int, val list: List<YouthSport>) : YouthResult()
    /** teamId → player names, in JS's order. */
    data class Players(override val seq: Int, val byTeam: Map<String, List<String>>) : YouthResult()
    /** The pickable children, household-wide, in the family's display order as JS sent them. */
    data class Kids(override val seq: Int, val list: List<YouthKid>) : YouthResult()

    /**
     * @param teams the roster exactly as JS saved it, or null from a dashboard that does not return one yet
     * @param offerThemePrompt JS's own answer to "should the game-day theme prompt open now?" — computed once in
     *   `saveRoster` for all three writers (`sports-theme-prompt.js`). 🔴 NEVER RE-DERIVED HERE: the rule is
     *   kind-shaped and caps the prompt at two asks by construction, and a second implementation would drift
     *   from it immediately. An older dashboard omits the field, which reads as false — correctly, since a
     *   dashboard that cannot compute the signal must not have a prompt guessed on its behalf.
     * @param teamName the saved team's name, for the prompt's own sentence (`EventThemePrompt.title`).
     */
    data class Saved(
        override val seq: Int,
        val teamId: String?,
        val teams: JSONArray?,
        val renameFailed: Int,
        val offerThemePrompt: Boolean = false,
        val teamName: String? = null
    ) : YouthResult()
    data class Removed(override val seq: Int, val teamId: String?, val teams: JSONArray?) : YouthResult()
    /** D-429 C5 ②: the team's source, or null = no "Check for updates" row. */
    data class Source(override val seq: Int, val source: YouthSource?) : YouthResult()
    data class SourceSet(override val seq: Int, val source: YouthSource?) : YouthResult()

    /** JS's own refusal text, kept verbatim for the screen. */
    data class Failed(override val seq: Int, val op: String, val error: String) : YouthResult() {
        /** The dashboard predates the member: the only outcome is a Toast; nothing is written. */
        val updateNeeded: Boolean get() = error == UPDATE_NEEDED
    }

    data class Unreadable(val reason: String) : YouthResult() {
        override val seq: Int get() = -1
    }

    companion object {
        const val UPDATE_NEEDED = "update needed"

        fun parse(json: String): YouthResult {
            val o = try { JSONObject(json) } catch (e: Exception) { return Unreadable("not JSON: ${e.message}") }
            val op = o.opt("op") as? String ?: return Unreadable("no op")
            val seq = (o.opt("seq") as? Number)?.toInt() ?: return Unreadable("no seq")
            if (o.opt("ok") != true) {
                return Failed(seq, op, (o.opt("error") as? String)?.takeIf { it.isNotEmpty() } ?: "$op failed")
            }
            return when (op) {
                "calendars" -> Calendars(seq, calendars(o.optJSONArray("list")))
                "sports" -> Sports(seq, sports(o.optJSONArray("list")))
                "players" -> Players(seq, players(o.optJSONArray("list")))
                "kids" -> Kids(seq, kids(o.optJSONArray("list")))
                "save" -> Saved(
                    seq, teamIdOf(o), teamsOf(o), o.optJSONArray("renameFailed")?.length() ?: 0,
                    // Strict `== true`: a dashboard that predates the signal omits the key, and `optBoolean`'s
                    // coercion would read a stray string as an instruction to interrupt the household.
                    offerThemePrompt = o.opt("offerThemePrompt") == true,
                    teamName = o.optJSONObject("team")?.let { text(it, "name") }
                )
                "remove" -> Removed(seq, teamIdOf(o), teamsOf(o))
                "source" -> Source(seq, sourceOf(o.opt("source")))
                "source-set" -> SourceSet(seq, sourceOf(o.opt("source")))
                else -> Unreadable("unknown op $op")
            }
        }

        /**
         * The mirror value (contract row 107) for a roster JS returned, or null when this build cannot read it — never written then, so a
         * refused shape cannot replace a readable mirror. Serialized through [SportsRoster] (one container author).
         */
        fun mirrorJson(teams: JSONArray): String? {
            val serialized = SportsRoster.serialize(teams)
            return if (SportsRoster.parse(serialized) is SportsRoster.Result.Ok) serialized else null
        }

        /** Strict: a real boolean AND a non-empty sentence, or no source at all — never a row with an invented sentence. */
        private fun sourceOf(v: Any?): YouthSource? {
            val o = v as? JSONObject ?: return null
            val on = o.opt("checkUpdates") as? Boolean ?: return null
            val words = text(o, "statusText") ?: return null
            return YouthSource(on, words)
        }

        private fun text(o: JSONObject, key: String): String? = (o.opt(key) as? String)?.takeIf { it.isNotEmpty() }

        private fun teamIdOf(o: JSONObject): String? = o.optJSONObject("team")?.let { text(it, "id") }

        /** `saveRoster` returns the entries; a `{version, teams}` container is accepted too. */
        private fun teamsOf(o: JSONObject): JSONArray? = when (val t = o.opt("teams")) {
            is JSONArray -> t
            is JSONObject -> t.optJSONArray("teams")
            else -> null
        }

        private fun calendars(arr: JSONArray?): List<YouthCalendar> = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val c = arr!!.optJSONObject(i) ?: return@mapNotNull null
            val id = text(c, "prefixedId") ?: return@mapNotNull null   // a row with no id can never be picked
            YouthCalendar(
                prefixedId = id,
                name = text(c, "name") ?: id,
                color = text(c, "color").orEmpty(),
                looksLikeClub = c.opt("looksLikeClub") == true,
                teamId = text(c, "teamId"),       // JSON null stays null — never the string "null"
                teamName = text(c, "teamName")
            )
        }

        /** A row with no id can never be ticked, and one with no name is a blank tickable row — both dropped. */
        private fun kids(arr: JSONArray?): List<YouthKid> = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val o = arr!!.optJSONObject(i) ?: return@mapNotNull null
            val id = text(o, "id") ?: return@mapNotNull null
            val name = text(o, "name") ?: return@mapNotNull null
            YouthKid(id, name)
        }

        private fun players(arr: JSONArray?): Map<String, List<String>> = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val row = arr!!.optJSONObject(i) ?: return@mapNotNull null
            val teamId = text(row, "teamId") ?: return@mapNotNull null
            val names = row.optJSONArray("names")
            teamId to (0 until (names?.length() ?: 0)).mapNotNull { j -> (names!!.opt(j) as? String)?.takeIf { it.isNotEmpty() } }
        }.toMap()

        private fun sports(arr: JSONArray?): List<YouthSport> = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val s = arr!!.optJSONObject(i) ?: return@mapNotNull null
            val key = text(s, "key") ?: return@mapNotNull null
            YouthSport(key, text(s, "label").orEmpty())
        }
    }
}

/**
 * Which youth requests are out. An answer is applied only for a request still pending with the op it was sent as, and
 * exactly once; a request unanswered for [TIMEOUT_MS] expires, so "Saving…" can never outlive a lost answer.
 */
class YouthRequests(
    private val now: () -> Long = System::currentTimeMillis,
    private val timeoutMs: Long = TIMEOUT_MS
) {
    companion object {
        const val TIMEOUT_MS = 15_000L
    }

    private var next = 1
    private val pending = LinkedHashMap<Int, Pair<String, Long>>()

    @Synchronized fun start(op: String): Int {
        val seq = next++
        pending[seq] = op to now()
        return seq
    }

    @Synchronized fun accept(seq: Int, op: String): Boolean {
        val p = pending[seq] ?: return false
        if (p.first != op) return false
        pending.remove(seq)
        return true
    }

    @Synchronized fun expire(): List<Pair<Int, String>> {
        val t = now()
        val expired = pending.filter { t - it.value.second >= timeoutMs }.map { it.key to it.value.first }
        expired.forEach { pending.remove(it.first) }
        return expired
    }
}

/** The line shown when the dashboard predates the youth screens. */
const val YOUTH_UPDATE_TOAST = "The dashboard needs an update before teams can be edited"

/**
 * What a refusal shows. An old dashboard (any op but the sport list, whose screen already says so) gets the update
 * line — on a new APK over old JS that Toast is the ONLY visible outcome, and nothing is written. A write shows JS's
 * own words; a list failure shows nothing (its screen renders the empty state).
 */
fun youthFailureToast(failed: YouthResult.Failed): String? = when {
    // The Sport screen already says "needs an update" in place, so a Toast would say it twice; the players only add
    // names to a summary line, so an old dashboard just shows the line without them.
    // ⚠️ `kids` IS EXEMPT TOO, added 2026-09-28 after tracing what an OLD DASHBOARD does. It is fetched on every
    // Sports page open, so without the exemption a household on a dashboard that predates `listYouthTeamKids`
    // gets an "update needed" Toast every time they open Settings › Sports — for a picker they may never open.
    // The picker's own screen says what it cannot do; a Toast on page entry is noise about a read that degrades.
    // ⚠️ `source` (D-429 C5 ②) IS EXEMPT FOR THE SAME REASON: it is read on every team-screen open. `source-set` is NOT:
    // the household pressed the switch, so an old dashboard must say why nothing changed.
    failed.updateNeeded -> if (failed.op == "sports" || failed.op == "players" || failed.op == "kids" || failed.op == "source") null
        else YOUTH_UPDATE_TOAST
    failed.op == "save" || failed.op == "remove" -> failed.error
    else -> null
}
