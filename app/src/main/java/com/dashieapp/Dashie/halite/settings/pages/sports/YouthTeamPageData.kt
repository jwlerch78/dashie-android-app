package com.dashieapp.Dashie.halite.settings.pages.sports

import org.json.JSONArray
import org.json.JSONObject

/**
 * The youth TEAM PAGE payload, parsed where it is testable without a bridge (this delegate family's rule).
 *
 * Phase 3 of John's v4 team page; the JS half shipped first (`dashieapp_staging` `29ea5cc18`, contract row **274**).
 * Boards A1–A5, which John approved 2026-11-17 (*"The mock up looks good."*).
 *
 * 🔴 KOTLIN RENDERS AND WORDS NOTHING. Every count, status line, confirm title, button label, progress line and
 * result sentence in here is a STRING JS SENT. Board A1 states the rule: *"Every count, status line and result
 * sentence is the JS sentence passed over the bridge … Kotlin draws the rows and dialogs only, so the two surfaces
 * can't say different things."* ⇒ **if a screen needs one more line of copy, the fix is in `team-page-prompts.js`,
 * not here.** That is a decision procedure, not an aspiration: the cheap move will always be to type the sentence
 * in Kotlin and move on, and that is the moment this comment has to fire.
 *
 * 🔴 [TeamPagePrompts.removeCalendar] AND [AddPrompts.progressTitle] ARE KEYED BY `calendarId`, NEVER POSITIONAL,
 * and this is the one agreement in the payload that drifts SILENTLY. `lint:bridge-members` is name-only and runs
 * Kotlin→JS, so it cannot see the payload's shape at all — a positional read here would pass every gate in the
 * staging repo and still put the wrong calendar's name in a destructive confirm. Row 274 records the obligation
 * this file discharges: a parse test that reads the prompts BY ID. [YouthTeamPageDataTest] holds it, and it was
 * shown to fail against a positional parse by injection rather than assumed to.
 */
data class YouthTeamPage(
    val name: String,
    val sub: String,
    /**
     * 🔴 `false` IS NOT "zero games" — it is "we could not ask", and conflating them is the bug the whole board
     * exists to fix. When false, JS has already emptied every games-derived field, so a renderer that simply draws
     * what it is given prints nothing. Never substitute a 0 here: "0 · 0 to play" tells a household their child's
     * team has no games.
     */
    val gamesKnown: Boolean,
    val stats: List<TeamStat>,
    /** A1's Games row — TWO already-worded strings, or null when the games are unknown. */
    val gamesRow: TeamGamesRow?,
    /**
     * ⚠️ PHONE-ONLY, kept because it is in the payload and dropping a field silently is worse than carrying
     * one. `team-page-view.js:62` is explicit: *"the phone's button and, on Android, nothing: A1 opens the
     * screen from the row."* The schema must NOT draw it — doing so was a bug in unit 2's first draft, which
     * used it as the Games row's label and so replaced A1's count with the phone's button text.
     */
    val allGamesLabel: String,
    val sections: List<TeamGameSection>,
    val calendars: List<TeamCalendarRow>,
    val spareCalendars: List<TeamSpareCalendar>,
    val canAddCalendar: Boolean,
    /**
     * The "Add to another calendar" row's label and the calendars section's footer — the SAME sentences the
     * phone draws, which is why they travel instead of being typed on each side. Both were Kotlin literals
     * until `lint:discovery` flagged the mirror on 11-17; eliminating it was the standing-rule-1 answer.
     */
    val addCalendarLabel: String,
    val calendarsNote: String,
    /** The server's answers about what may be done, passed through. See [TeamCaps]. */
    val caps: TeamCaps,
    val schedule: TeamSchedule?,
    val removeAll: TeamDestructiveSection,
    val deleteTeam: TeamDestructiveSection,
    val colors: TeamColors,
    val prompts: TeamPagePrompts
) {
    companion object {
        /**
         * Parse `getYouthTeamPage`'s `page`. Returns null for anything unreadable — a half-parsed page would draw
         * rows a household could act on while the counts beside them came from nowhere.
         */
        fun parse(o: JSONObject?): YouthTeamPage? {
            if (o == null) return null
            val name = o.opt("name") as? String ?: return null
            return YouthTeamPage(
                name = name,
                sub = o.optString("sub", ""),
                // Strict `== true`: `optBoolean` would read a MISSING key as false, which is the honest default
                // here, but it would also read the string "false" as true. The payload always carries a real boolean.
                gamesKnown = o.opt("gamesKnown") == true,
                stats = stats(o.optJSONArray("stats")),
                gamesRow = TeamGamesRow.parse(o.optJSONObject("gamesRow")),
                allGamesLabel = o.optString("allGamesLabel", ""),
                sections = sections(o.optJSONArray("sections")),
                calendars = calendarRows(o.optJSONArray("calendars")),
                spareCalendars = spares(o.optJSONArray("spareCalendars")),
                canAddCalendar = o.opt("canAddCalendar") == true,
                addCalendarLabel = o.optString("addCalendarLabel", ""),
                calendarsNote = o.optString("calendarsNote", ""),
                caps = TeamCaps.parse(o.optJSONObject("caps")),
                schedule = TeamSchedule.parse(o.optJSONObject("schedule")),
                removeAll = TeamDestructiveSection.parse(o.optJSONObject("removeAll")),
                deleteTeam = TeamDestructiveSection.alwaysOffered(o.optJSONObject("deleteTeam")),
                colors = TeamColors.parse(o.optJSONObject("colors")),
                prompts = TeamPagePrompts.parse(o.optJSONObject("prompts"))
            )
        }

        private fun stats(a: JSONArray?): List<TeamStat> = a.map { o ->
            TeamStat(n = o.optString("n", ""), label = o.optString("label", ""))
        }

        private fun sections(a: JSONArray?): List<TeamGameSection> = a.mapNotNull { o ->
            val key = o.opt("key") as? String ?: return@mapNotNull null
            TeamGameSection(
                key = key,
                // ⚠️ DRAWN VERBATIM, no formatting and no count of our own — contract row 272. Composing this
                // string here would put the tablet and the phone one word apart.
                header = o.optString("header", ""),
                played = o.opt("played") == true,
                rows = o.optJSONArray("rows").map { r ->
                    TeamGameRow(
                        dateText = r.optString("dateText", ""),
                        title = r.optString("title", ""),
                        sub = r.optString("sub", ""),
                        side = (r.opt("side") as? String)?.takeIf { it.isNotEmpty() },
                        // Absent on every payload written before 11-19, and absent on every unplayed game, so
                        // the same read covers an old webapp and a game with no final — both are null.
                        resultText = (r.opt("resultText") as? String)?.takeIf { it.isNotEmpty() }
                    )
                }
            )
        }

        private fun calendarRows(a: JSONArray?): List<TeamCalendarRow> = a.mapNotNull { o ->
            val id = o.opt("calendarId") as? String ?: return@mapNotNull null
            TeamCalendarRow(
                calendarId = id,
                name = o.optString("name", ""),
                color = (o.opt("color") as? String)?.takeIf { it.isNotEmpty() },
                // A calendar this account no longer has is STILL A ROW (board A1) — shown muted and still
                // removable. Dropping it would under-report where a household's games actually are.
                missing = o.opt("missing") == true,
                countText = o.optString("countText", "")
            )
        }

        private fun spares(a: JSONArray?): List<TeamSpareCalendar> = a.mapNotNull { o ->
            val id = o.opt("calendarId") as? String ?: return@mapNotNull null
            TeamSpareCalendar(id, o.optString("name", ""), (o.opt("color") as? String)?.takeIf { it.isNotEmpty() })
        }
    }
}

/**
 * A1's Games row: [value] is `16 · 11 to play`, [sub] is `Next: Nov 16 · @ Dunedin · 6:00 PM`.
 *
 * 🔴 THIS WAS PARSED AS A SINGLE STRING, and `gamesRow` has only ever been an OBJECT
 * (`team-page-view.js:52`). `as? String` on a JSONObject yields null, so A1's Games row would have shown
 * its label and NOTHING ELSE — no count, no next game — which is the entire content of the row. Sixth of
 * the six payload-shape bugs found by reading the JS rather than trusting a fixture.
 *
 * ⚠️ BOTH NUMBERS COME FROM THE SECTIONS, not from a raw list, so that this row and the Games screen it
 * opens cannot disagree by a game on the days a family is actually looking. Never recompute either here.
 */
data class TeamGamesRow(val value: String, val sub: String) {
    companion object {
        fun parse(o: JSONObject?): TeamGamesRow? {
            if (o == null) return null
            val value = (o.opt("value") as? String)?.takeIf { it.isNotEmpty() } ?: return null
            return TeamGamesRow(value, o.optString("sub", ""))
        }
    }
}

/** One of the three stat tiles. Both halves are JS's strings — `n` is NOT a number here, by design. */
data class TeamStat(val n: String, val label: String)

/** One section of the Games screen. [header] is drawn verbatim (row 272). */
data class TeamGameSection(val key: String, val header: String, val played: Boolean, val rows: List<TeamGameRow>)

/**
 * One game, in `previewRow` form (js/shared/import/setup/found-screen.js:41) — the shape BOTH surfaces draw.
 *
 * 🔴 THIS TYPE READ `detail` AND HAD NO `mon`/`day`. `previewRow` has only ever returned
 * `{mon, day, title, sub, side}`. Every game row on the tablet would have drawn its title with an empty
 * second line and NO DATE AT ALL — the date is the one thing a schedule screen exists to show. Found by
 * reading `previewRow`, not by a gate; the fixture had invented `detail`, so the suite agreed with the bug.
 *
 * ⚠️ [side] IS A KEY, NOT A LABEL: `"home"`, `"away"`, or null when the title could not be split into two
 * teams. The phone maps it (`youth-team-page.js:66`). Anything else is null here, so an unrecognised value
 * draws no pill rather than mislabelling which team was at home — the phone's `=== 'home' ? … : 'Away'`
 * would call an unknown value "Away", and a wrong home/away is a false statement about a household's game.
 */
data class TeamGameRow(
    /**
     * The date as ONE string ("Nov 16"), joined in JS (`gameRowFor`, team-page-view.js) because an Android
     * settings row has no two-line date block to stack `mon` over `day` in.
     *
     * 🔴 THE JOIN IS DELIBERATELY NOT DONE HERE. It would have been the only place Kotlin composes
     * user-visible text, and this payload exists so that it never does. `mon` and `day` still travel for the
     * phone, which stacks them; this field is the same date for the surface that cannot.
     * ⚠️ EMPTY when the date could not be read — never a placeholder, and never re-derived from anything else.
     */
    val dateText: String,
    val title: String,
    val sub: String,
    val side: String?,
    /**
     * A played game's final, pre-joined by JS as `"L 3-7"` — null on a game with no result.
     *
     * 🔴 PRE-JOINED FOR THE SAME REASON [dateText] IS, and this is the field where the temptation is
     * strongest: JS also sends `result: {letter, score}`, which the phone uses to style a coloured pill. It
     * would be one line to read those two here and compose "L" + " " + "3-7" — and that would make this the
     * only place Kotlin authors user-visible text, which is the thing row 272 exists to prevent. We have no
     * pill widget on a settings row, so the text IS the rendering.
     *
     * ⚠️ NULL IS THE COMMON CASE, not an error: most rows on this screen are games not yet played. A
     * placeholder here would put a dash or an empty value on every upcoming game.
     * ⚠️ AND NULL ALSO MEANS "WE REFUSED IT". JS declines to send a result when the final line's outcome
     * letter contradicts its scores (a score hand-edited in Google Calendar after the import wrote it) —
     * `game-result-words.js` treats a wrong score on a child's game as worse than no score, and warns rather
     * than guessing. Nothing to do here; the row simply has no result, which is the correct outcome.
     */
    val resultText: String?
)

/** A calendar the team's games are ACTUALLY on. [missing] = this account no longer has it. */
data class TeamCalendarRow(
    val calendarId: String,
    val name: String,
    val color: String?,
    val missing: Boolean,
    val countText: String
)

/** A calendar the games are NOT on — the choices for "Add to another calendar". */
data class TeamSpareCalendar(val calendarId: String, val name: String, val color: String?)

/**
 * The server's capability answers, forwarded by the view model so that **no surface draws a control the
 * service would refuse** — board A1's dead-control rule.
 *
 * 🔴 THIS WHOLE CLASS WAS MISSING until the schema was written, and its absence was the dangerous kind: the
 * payload carries `caps`, the phone gates its per-calendar **Remove** button on it
 * (`youth-team-page.js:106` — `view.caps?.removeFromCalendar !== false`), and Kotlin simply did not read it.
 * The tablet would therefore have drawn a Remove button on every calendar row of a team whose source cannot
 * remove from a calendar. The bridge does not re-check this capability, so the tap would not have produced a
 * clean refusal — it would have reached the service and failed there, which on a destructive control is the
 * worst of the three outcomes.
 *
 * ⚠️ [removeFromCalendar] IS DELIBERATELY NULLABLE: the parse REPORTS what JS sent and never decides the gate
 * (the [YouthTeamPage.gamesKnown] rule). Null = the key was absent. The gate itself — *draw unless explicitly
 * false* — belongs to the renderer and is written ONCE, in the schema, to the phone's exact `!== false`
 * semantics, so the two surfaces cannot disagree about a team at the boundary.
 */
data class TeamCaps(val removeFromCalendar: Boolean?) {
    companion object {
        fun parse(o: JSONObject?): TeamCaps = TeamCaps(
            removeFromCalendar = (o?.opt("removeFromCalendar") as? Boolean)
        )
    }
}

/**
 * A1's Schedule section — drawn ONLY for a team a schedule link became (absent otherwise, never disabled).
 * ⚠️ [gameLength] and [arriveEarly] are null unless the household chose them; the server does not return them, so a
 * default shown as a fact would be a guess about their own setting. Omit the row rather than invent a value.
 */
data class TeamSchedule(
    /** JS's label for the updates row. Kotlin does NOT spell "Keep up to date" — see [parse]'s null rule. */
    val keepUpToDateLabel: String,
    val keepUpToDate: Boolean,
    val statusText: String,
    /** Row labels, shared with the phone for the same reason [YouthTeamPage.addCalendarLabel] is. */
    val gameLengthLabel: String,
    val arriveEarlyLabel: String,
    /** JS's label for the check-now control. Null when JS sent none ⇒ draw no such row. */
    val checkNowLabel: String?,
    val gameLength: String?,
    val arriveEarly: String?
) {
    companion object {
        /**
         * 🔴 THE THREE BUGS THIS FUNCTION HAD, ALL FOUND BY READING `scheduleBlock` (team-page-view.js:217)
         * WHILE WRITING THE SCHEMA — not by any gate, because no gate in either repo reads the payload's shape.
         * Row 274 says so; this is the first time that warning was cashed, and it was cashed against its own author.
         *
         *  1. It read `checkUpdates`. **JS has never sent that key** — it sends `keepUpToDate`. The toggle would
         *     have rendered OFF on every team forever, including teams that are up to date, and a household
         *     switching it on would have seen it snap back. A wrong key reads as a false value, so there is no
         *     error anywhere: the row is simply, quietly, always wrong.
         *  2. It carried no `keepUpToDateLabel` / `checkNowLabel`, so the schema would have had to SPELL both
         *     labels in Kotlin — the one thing board A1 forbids. The missing field did not look like a words
         *     violation; it looked like an absent feature, which is how that rule gets broken by accident.
         *  3. It returned null when `statusText` was EMPTY. JS emits `String(source.statusText ?? '')`, so an
         *     empty status is a real payload — and the phone still draws the section. The tablet would have
         *     dropped the whole Schedule section instead, silently, for exactly the teams whose status we could
         *     not word.
         *
         * ⇒ the discriminator is now [keepUpToDateLabel]: no words for the row means we cannot draw the row,
         * which is fail-closed in the direction the words rule already points. It is a JS constant, so a real
         * payload always carries it.
         */
        fun parse(o: JSONObject?): TeamSchedule? {
            if (o == null) return null
            val label = (o.opt("keepUpToDateLabel") as? String)?.takeIf { it.isNotEmpty() } ?: return null
            return TeamSchedule(
                keepUpToDateLabel = label,
                keepUpToDate = o.opt("keepUpToDate") == true,
                statusText = o.optString("statusText", ""),
                gameLengthLabel = o.optString("gameLengthLabel", ""),
                arriveEarlyLabel = o.optString("arriveEarlyLabel", ""),
                checkNowLabel = (o.opt("checkNowLabel") as? String)?.takeIf { it.isNotEmpty() },
                gameLength = (o.opt("gameLength") as? String)?.takeIf { it.isNotEmpty() },
                arriveEarly = (o.opt("arriveEarly") as? String)?.takeIf { it.isNotEmpty() }
            )
        }
    }
}

/**
 * One of the two destructive sections. [offered] is JS's decision and the ONLY gate a renderer needs.
 * 🔴 `offered: false` is not a styling hint — for remove-all it covers games we could not count AND a team made
 * from a calendar FEED, whose server op 404s and THROWS (D-636). Draw the control and a household taps into a
 * failure; the bridge refuses it anyway (`error: "not offered"`), so drawing it can only produce a dead control.
 */
data class TeamDestructiveSection(val offered: Boolean, val label: String, val note: String) {
    companion object {
        /**
         * 🔴 FAILS CLOSED: a section whose payload we could not read, or that carries no `offered`, is NOT offered.
         *
         * ⚠️ My first version of this read `o.opt("offered") == true || (o != null && !o.has("offered"))` — offered
         * when the key is ABSENT — so that one function could serve both sections, because JS's `deleteTeam` carries
         * no `offered` field. That fails OPEN: a `removeAll` payload that lost its key would have drawn the control
         * that wipes every game of a child's team from every calendar. Use [alwaysOffered] for the section that
         * genuinely has no gate, and never let a missing key mean yes.
         */
        fun parse(o: JSONObject?): TeamDestructiveSection = TeamDestructiveSection(
            offered = o?.opt("offered") == true,
            label = o?.optString("label", "") ?: "",
            note = o?.optString("note", "") ?: ""
        )

        /**
         * Delete-team, which has no `offered` gate in the payload and needs none: deleting a team never required
         * the game count that gates remove-all, so it is offered even on a `gamesKnown: false` page.
         */
        fun alwaysOffered(o: JSONObject?): TeamDestructiveSection = TeamDestructiveSection(
            offered = true,
            label = o?.optString("label", "") ?: "",
            note = o?.optString("note", "") ?: ""
        )
    }
}

/** Forwarded, never re-derived: a blank stays blank, so an unset colour draws no chip rather than a wrong one. */
data class TeamColors(val main: String?, val second: String?) {
    companion object {
        fun parse(o: JSONObject?): TeamColors = TeamColors(
            main = (o?.opt("main") as? String)?.takeIf { it.isNotEmpty() },
            second = (o?.opt("second") as? String)?.takeIf { it.isNotEmpty() }
        )
    }
}

/** One dialog's words. Every field is JS's string; nothing here is composed. */
data class TeamConfirm(
    val title: String,
    val message: String,
    val confirmText: String,
    val cancelText: String,
    val destructive: Boolean
) {
    companion object {
        fun parse(o: JSONObject?): TeamConfirm? {
            if (o == null) return null
            val title = (o.opt("title") as? String)?.takeIf { it.isNotEmpty() } ?: return null
            return TeamConfirm(
                title = title,
                message = o.optString("message", ""),
                confirmText = o.optString("confirmText", ""),
                cancelText = o.optString("cancelText", ""),
                destructive = o.opt("destructive") == true
            )
        }
    }
}

/** A3's words for ONE calendar, found BY ID. */
data class CalendarPrompt(val confirm: TeamConfirm, val progressTitle: String)

/** The add sheet's words. [progressTitle] is keyed by `calendarId`, like [TeamPagePrompts.removeCalendar]. */
data class AddPrompts(val chooseTitle: String, val progressTitle: Map<String, String>)

/** A4's words. Its confirm NAMES A COUNT, which is why it is absent when the games are unknown. */
data class RemoveAllPrompts(val confirm: TeamConfirm, val progressTitle: String, val resultTitle: String)

/**
 * Every dialog the team page can open, worded by JS.
 *
 * 🔴 [removeCalendar] IS A MAP KEYED BY `calendarId`. Reading it positionally — by index into
 * [YouthTeamPage.calendars] — re-pairs a sentence with a different calendar the moment either surface sorts its
 * list differently, and a household then approves taking games off the WRONG calendar. Nothing in either repo's
 * gates can see that mistake; only [YouthTeamPageDataTest]'s by-id legs can.
 */
data class TeamPagePrompts(
    val removeCalendar: Map<String, CalendarPrompt>,
    val addCalendar: AddPrompts?,
    val removeAll: RemoveAllPrompts?,
    val deleteTeam: TeamConfirm?
) {
    /**
     * The confirm for one calendar, or null.
     *
     * 📌 THE ONLY SUPPORTED WAY TO REACH A PER-CALENDAR CONFIRM. A caller holding a [TeamCalendarRow] passes its
     * [TeamCalendarRow.calendarId]; there is deliberately no index-based accessor, because the absence of one is
     * what stops a positional read being written by accident.
     * ⚠️ A null answer means DO NOT ASK AND DO NOT ACT — never "ask with a sentence of our own".
     */
    fun removeFor(calendarId: String): CalendarPrompt? = removeCalendar[calendarId]

    /** The progress line for adding to one calendar, or null — same rule, same reason. */
    fun addProgressFor(calendarId: String): String? = addCalendar?.progressTitle?.get(calendarId)

    companion object {
        fun parse(o: JSONObject?): TeamPagePrompts {
            if (o == null) return TeamPagePrompts(emptyMap(), null, null, null)
            return TeamPagePrompts(
                removeCalendar = objectMap(o.optJSONObject("removeCalendar")) { entry ->
                    val confirm = TeamConfirm.parse(entry.optJSONObject("confirm")) ?: return@objectMap null
                    CalendarPrompt(confirm, entry.optString("progressTitle", ""))
                },
                addCalendar = o.optJSONObject("addCalendar")?.let { a ->
                    AddPrompts(
                        chooseTitle = a.optString("chooseTitle", ""),
                        progressTitle = stringMap(a.optJSONObject("progressTitle"))
                    )
                },
                removeAll = o.optJSONObject("removeAll")?.let { r ->
                    val confirm = TeamConfirm.parse(r.optJSONObject("confirm")) ?: return@let null
                    RemoveAllPrompts(confirm, r.optString("progressTitle", ""), r.optString("resultTitle", ""))
                },
                deleteTeam = TeamConfirm.parse(o.optJSONObject("deleteTeam")?.optJSONObject("confirm"))
            )
        }
    }
}

/** `{id: {…}}` → `Map<id, T>`, dropping entries that do not parse. KEYS ARE PRESERVED — never re-indexed. */
private fun <T> objectMap(o: JSONObject?, each: (JSONObject) -> T?): Map<String, T> {
    if (o == null) return emptyMap()
    val out = LinkedHashMap<String, T>()
    for (key in o.keys()) {
        val entry = o.optJSONObject(key) ?: continue
        each(entry)?.let { out[key] = it }
    }
    return out
}

/** `{id: "string"}` → `Map<id, String>`. */
private fun stringMap(o: JSONObject?): Map<String, String> {
    if (o == null) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (key in o.keys()) (o.opt(key) as? String)?.let { out[key] = it }
    return out
}

private fun <T> JSONArray?.map(each: (JSONObject) -> T): List<T> = mapNotNull(each)

private fun <T> JSONArray?.mapNotNull(each: (JSONObject) -> T?): List<T> {
    if (this == null) return emptyList()
    val out = ArrayList<T>(length())
    for (i in 0 until length()) optJSONObject(i)?.let { each(it)?.let(out::add) }
    return out
}
