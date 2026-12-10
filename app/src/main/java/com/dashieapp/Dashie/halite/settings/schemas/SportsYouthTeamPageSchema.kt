package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.pages.sports.TeamCalendarRow
import com.dashieapp.Dashie.halite.settings.pages.sports.TeamGameRow
import com.dashieapp.Dashie.halite.settings.pages.sports.YouthTeamPage
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.settings.schema.wiring.YouthTeamEditState

/**
 * Board **A1**'s new team-page sections and board **A2**'s Games screen, built from [YouthTeamPage] — the
 * payload `dashieSports.getYouthTeamPage` returns (contract row **274**; JS half `29ea5cc18`).
 *
 * Phase 3 unit 2. **PURE**: payload in, schema rows out. It reads no preference, calls no bridge and holds no
 * state, which is why it lands before the dispatch — nothing can call it yet, so it cannot break a build.
 *
 * 🔴 **KOTLIN WORDS NOTHING THAT NAMES A HOUSEHOLD'S DATA.** Every count, status line, confirm label, game
 * title, date and destructive label on these screens is a string JS sent. The only strings authored here are
 * the fixed chrome in [Chrome], and that list is deliberately short and deliberately enumerated — see its
 * comment. If a screen needs one more sentence ABOUT A TEAM, the fix is in `team-page-prompts.js` or
 * `team-page-view.js`, never here.
 *
 * 🔴 **THE PER-CALENDAR REMOVE READS ITS WORDS BY `calendarId`** via [YouthTeamPage.prompts] `removeFor`, never
 * by index into [YouthTeamPage.calendars]. A positional read pairs a household's tap with another calendar's
 * confirm, and no gate in either repo can see it (row 274). There is no index accessor to reach for.
 *
 * ⚠️ **[allows] IS THE DEAD-CONTROL GATE AND IT DEFAULTS TO EMPTY.** Board A1 forbids drawing a control that
 * cannot act ("on a wall it looks like the widget died"), so a control appears only once its handler is wired
 * and names itself here. The phone has the same gate for the same reason (`youth-team-page.js:86`'s
 * `mutations`). ⇒ until unit 4 lands the dispatch, these sections draw as READ-ONLY, which is correct rather
 * than broken.
 */
object SportsYouthTeamPageSchema {

    // ─── Navigation targets and actions (handled by unit 4's dispatch) ──────────────────────────────────

    /** A1's Games row → A2. Distinct from `SportsYouthSchema`'s `youth_team_games` Info row, which it replaces. */
    const val NAV_GAMES = "ext:youth_team_all_games"

    /** `ext:youth_team_remove_calendar:<calendarId>` — opens A3's confirm for THAT calendar. */
    const val NAV_REMOVE_CALENDAR_PREFIX = "ext:youth_team_remove_calendar:"
    const val NAV_ADD_CALENDAR = "ext:youth_team_add_calendar"

    /** `ext:youth_team_pick_calendar:<calendarId>` — a spare calendar chosen on the add screen. */
    const val NAV_PICK_ADD_CALENDAR_PREFIX = "ext:youth_team_pick_calendar:"

    const val ACTION_CHECK_NOW = "youth_team_check_now"
    const val ACTION_REMOVE_ALL = "youth_team_remove_all"
    const val ACTION_DELETE_TEAM = "youth_team_delete"

    // ─── [allows] keys. The SAME spellings the phone uses, so one vocabulary describes both surfaces ────

    const val CONTROL_REMOVE_CALENDAR = "remove-calendar"
    const val CONTROL_ADD_CALENDAR = "add-calendar"
    const val CONTROL_TOGGLE_UPDATES = "toggle-updates"
    const val CONTROL_CHECK_NOW = "check-now"
    const val CONTROL_GAME_LENGTH = "game-length"
    const val CONTROL_ARRIVE_EARLY = "arrive-early"
    const val CONTROL_REMOVE_ALL = "remove-all"
    const val CONTROL_DELETE_TEAM = "delete-team"

    /**
     * The only user-visible strings authored in Kotlin on these screens — and after the 11-17 triage, every
     * one is a string **this board owns**, not a copy of the phone's.
     *
     * ⚠️ **IT USED TO HOLD FOUR MORE, AND THOSE WERE A REAL HAND-MIRROR**: "Game length", "Arrive early",
     * "＋ Add to another calendar" and the calendars footer sentence were typed here AND in
     * `youth-team-page.js`. `lint:discovery` flagged this file for exactly that, and the right answer under
     * standing rule 1 was to ELIMINATE rather than register: they travel in the payload now
     * (`schedule.gameLengthLabel`, `schedule.arriveEarlyLabel`, `addCalendarLabel`, `calendarsNote` —
     * `dashieapp_staging` `26e7b2cba`+), and the phone reads them from the view too, so there is ONE copy.
     *
     * 🔴 **WHAT REMAINS IS NOT A MIRROR AND MUST NOT BE "FIXED" INTO ONE.** The section headings differ by
     * board on purpose — the phone leads with a preview list where A1 draws a single row — and §2 of the
     * structure doc records that as an approved difference, not drift. An equality gate across these would
     * assert something John never approved.
     *
     * 📌 **THE TEST FOR ANY NEW STRING, which is what stops this growing back:** does it name anything that
     * varies per team, per calendar or per count? Then it belongs in the payload. Is it the same SENTENCE on
     * both surfaces? Then it belongs in the payload. Only a word this board alone owns belongs here.
     */
    object Chrome {
        /**
         * A1's Games row label. The phone has no equivalent — it leads with a preview list and a "See all"
         * button where A1 draws one row — so this mirrors nothing. It is the noun the shipped series-team row
         * already uses (`SportsYouthSchema`'s `youth_team_games` Info row), which this replaces.
         */
        const val GAMES_LABEL = "Games"
        /**
         * The calendars section's heading, this board's own. Identical to the phone's today because it reads
         * correctly on both, NOT because anything holds them equal.
         */
        const val CALENDARS_HEADER = "On these calendars"
        /** Same: this board's heading for the Schedule section. */
        const val SCHEDULE_HEADER = "Schedule"
        /**
         * The read-only rendering of the updates switch, on a surface with no handler wired yet. A UI
         * primitive rather than copy about a team — the phone's `mutations: false` branch says the same two
         * words (`youth-team-page.js:121`) because there is little else two words could be.
         */
        const val ON = "On"
        const val OFF = "Off"
        /** A2's title. The phone has no separate screen, so this one cannot be a mirror. */
        const val GAMES_TITLE = "Games"
        /**
         * The add screen's title when the payload carried none — a page we could not read. A screen with
         * no title at all is worse than this board naming its own screen.
         */
        const val ADD_CALENDAR_TITLE = "Add these games to"
        /** Reached only by a stale screen: the row that opens it is drawn only when a spare exists. */
        const val NO_SPARE_CALENDARS = "Those games are already on every calendar you have"
    }

    /**
     * A1's sections, in board order, appended after the team's own rows by `SportsYouthSchema.createTeamScreen`
     * (unit 4's edit). Returns an EMPTY list for a page that could not be parsed — the caller then draws the
     * screen it drew before, rather than a half-page of rows a household could act on.
     *
     * 🔴 **`gamesKnown == false` DRAWS NO GAMES AND NO CALENDARS, AND THAT IS THE POINT.** It means *we could
     * not ask*, not *zero games*. JS has already emptied every games-derived field, so this builder simply
     * draws what it is given and prints nothing — never "0 games", which would tell a household their child's
     * team has no fixtures. The Schedule and delete sections still draw: neither ever needed the count.
     */
    fun teamPageSections(page: YouthTeamPage?, allows: Set<String> = emptySet()): List<SettingsSection> {
        if (page == null) return emptyList()
        return buildList {
            gamesSection(page)?.let(::add)
            calendarsSection(page, allows)?.let(::add)
            scheduleSection(page, allows)?.let(::add)
            // Destructive sections last, and each only when JS offered it AND a handler exists.
            if (page.removeAll.offered && allows.contains(CONTROL_REMOVE_ALL)) {
                add(destructiveSection("youth_team_remove_all", page.removeAll.label, page.removeAll.note, ACTION_REMOVE_ALL))
            }
            if (allows.contains(CONTROL_DELETE_TEAM)) {
                add(destructiveSection("youth_team_delete", page.deleteTeam.label, page.deleteTeam.note, ACTION_DELETE_TEAM))
            }
        }
    }

    /**
     * A1's Games row: the count on the right, the next game beneath, both JS's strings. Absent when the games
     * are unknown — `gamesRow` is null there, and a row with nothing in it is worse than no row.
     *
     * ⚠️ IT DOES NOT USE `allGamesLabel`, and the first draft of this function did — wrong twice over.
     * `team-page-view.js:62` says that string is *"the phone's button and, on Android, nothing: A1 opens the
     * screen from the row"*, and using it as the label put the phone's button text where A1's COUNT belongs,
     * hiding the row's whole content. The label is the fixed noun; the data fills the other two slots.
     */
    private fun gamesSection(page: YouthTeamPage): SettingsSection? {
        if (!page.gamesKnown) return null
        val row = page.gamesRow ?: return null
        return SettingsSection(
            items = listOf(
                SchemaItem.Navigation(
                    id = "youth_team_games_all",
                    label = Chrome.GAMES_LABEL,
                    navigateTo = NAV_GAMES,
                    sublabel = row.sub.takeIf { it.isNotEmpty() },
                    displayValue = row.value
                )
            )
        )
    }

    /**
     * A1's replacement for "Calendars: None" — one row per calendar the games are ACTUALLY on.
     *
     * 🔴 **A ROW IS TAPPABLE ONLY WHEN ALL THREE HOLD**: a handler is wired, the server said the source CAN
     * remove from a calendar ([page.caps]), and JS sent words for THAT `calendarId`. Otherwise it is an [Info]
     * row — the calendar and its count are still shown, because hiding it would under-report where a
     * household's games are, but nothing can be tapped.
     *
     * ⚠️ The `caps` test is `!= false`, matching the phone's `!== false` exactly, so the two surfaces cannot
     * disagree about a team at the boundary; `null` (the key absent) draws the control. The parse reports,
     * this line decides, and it is the only place that decides.
     * ⚠️ The row's sublabel is JS's own `confirmText` ("Remove from Mom"), which is what makes a destructive
     * tap legible without Kotlin writing a word of it.
     */
    private fun calendarsSection(page: YouthTeamPage, allows: Set<String>): SettingsSection? {
        if (!page.gamesKnown) return null
        val canRemove = allows.contains(CONTROL_REMOVE_CALENDAR) && page.caps.removeFromCalendar != false
        val rows = page.calendars.map { c -> calendarRow(page, c, canRemove) }
        val add = if (allows.contains(CONTROL_ADD_CALENDAR) && page.canAddCalendar) {
            SchemaItem.Navigation(id = "youth_team_add_calendar", label = page.addCalendarLabel, navigateTo = NAV_ADD_CALENDAR)
        } else null
        val items = rows + listOfNotNull(add)
        if (items.isEmpty()) return null
        return SettingsSection(
            header = Chrome.CALENDARS_HEADER,
            footer = page.calendarsNote.takeIf { it.isNotEmpty() },
            items = items
        )
    }

    private fun calendarRow(page: YouthTeamPage, c: TeamCalendarRow, canRemove: Boolean): SchemaItem {
        val id = "youth_team_cal_${c.calendarId}"
        // BY ID. There is no positional path to these words, by design.
        val words = page.prompts.removeFor(c.calendarId)
        if (!canRemove || words == null) {
            return SchemaItem.Info(id = id, label = c.name, staticValue = c.countText)
        }
        return SchemaItem.Navigation(
            id = id,
            label = c.name,
            navigateTo = NAV_REMOVE_CALENDAR_PREFIX + c.calendarId,
            sublabel = words.confirm.confirmText.takeIf { it.isNotEmpty() },
            displayValue = c.countText,
            colorDot = c.color
        )
    }

    /**
     * A1's Schedule section — drawn only for a team a schedule link became, absent otherwise and never
     * disabled. Both labels are JS's ([TeamSchedule]); `statusText` is the phone's exact sentence.
     *
     * 🔴 **WITHOUT A HANDLER IT SHOWS THE STATE AND NOTHING THAT ACTS**, as an [Info] row reading On/Off —
     * the phone's `mutations: false` branch, for the same board rule. A drawn switch that silently refuses is
     * the failure this avoids.
     */
    private fun scheduleSection(page: YouthTeamPage, allows: Set<String>): SettingsSection? {
        val s = page.schedule ?: return null
        val status = s.statusText.takeIf { it.isNotEmpty() }
        val items = buildList<SchemaItem> {
            if (allows.contains(CONTROL_TOGGLE_UPDATES)) {
                add(
                    SchemaItem.Toggle(
                        id = "youth_team_source",
                        label = s.keepUpToDateLabel,
                        settingKey = YouthTeamEditState.KEY_SOURCE_UPDATES,
                        sublabel = status,
                        onChanged = SportsYouthSchema.ACTION_SOURCE_UPDATES
                    )
                )
            } else {
                add(
                    SchemaItem.Info(
                        id = "youth_team_source",
                        label = s.keepUpToDateLabel,
                        staticValue = if (s.keepUpToDate) Chrome.ON else Chrome.OFF
                    )
                )
            }
            // Each of the three is gated on its OWN handler and on JS having sent something to show. Per I's
            // s15 reading, none has a source op exposed to this surface yet, so all three stay undrawn until
            // one does — which is why they are separate keys rather than one "schedule extras" flag.
            if (allows.contains(CONTROL_CHECK_NOW)) {
                s.checkNowLabel?.let { add(SchemaItem.Action(id = "youth_team_check_now", label = it, action = ACTION_CHECK_NOW)) }
            }
            if (allows.contains(CONTROL_GAME_LENGTH)) {
                s.gameLength?.let { add(SchemaItem.Info(id = "youth_team_game_length", label = s.gameLengthLabel, staticValue = it)) }
            }
            if (allows.contains(CONTROL_ARRIVE_EARLY)) {
                s.arriveEarly?.let { add(SchemaItem.Info(id = "youth_team_arrive_early", label = s.arriveEarlyLabel, staticValue = it)) }
            }
        }
        return SettingsSection(header = Chrome.SCHEDULE_HEADER, items = items)
    }

    /** JS's label and JS's note, on a destructive Action. Kotlin supplies only the id and the `destructive` flag. */
    private fun destructiveSection(id: String, label: String, note: String, action: String) = SettingsSection(
        footer = note.takeIf { it.isNotEmpty() },
        items = listOf(SchemaItem.Action(id = id, label = label, action = action, destructive = true))
    )

    /**
     * The "Add to another calendar" chooser: the calendars the games are NOT already on.
     *
     * 🔴 THE TITLE IS JS's `chooseTitle`, and the rows are JS's `spareCalendars` — the list
     * [YouthTeamPage.calendars] cannot supply, because that one holds the calendars the games are already
     * on, so offering it would offer only calendars with nothing to add.
     *
     * ⚠️ IT IS NOT REACHABLE WITH NOTHING TO PICK: the row that opens it is drawn only when
     * `canAddCalendar` is true, which JS sets only when a spare exists. The empty branch guards a stale
     * screen (the page refreshed underneath) and says so rather than showing a blank list — the
     * `createCalendarsScreen` rule that a load failure and an empty result be distinguishable on sight.
     */
    fun createAddCalendarScreen(page: YouthTeamPage?) = SettingsPageSchema(
        id = "sports_youth_team_add_calendar",
        title = page?.prompts?.addCalendar?.chooseTitle?.takeIf { it.isNotEmpty() } ?: Chrome.ADD_CALENDAR_TITLE,
        doneButtonAction = SettingsPageSchema.DONE_BACK,
        sections = listOf(
            SettingsSection(
                items = page?.spareCalendars.orEmpty().map { c ->
                    SchemaItem.Navigation(
                        id = "youth_team_spare_${c.calendarId}",
                        label = c.name,
                        navigateTo = NAV_PICK_ADD_CALENDAR_PREFIX + c.calendarId,
                        colorDot = c.color
                    )
                }.ifEmpty {
                    listOf(SchemaItem.Info(id = "youth_team_spare_none", label = Chrome.NO_SPARE_CALENDARS))
                }
            )
        )
    )

    /**
     * Board **A2** — every game, in JS's groups, with JS's headers.
     *
     * 🔴 **[TeamGameSection.header] IS DRAWN VERBATIM** ("Coming up · 9", "September") — contract row 272.
     * Composing it here would put the tablet and the phone one word apart on a count.
     *
     * ⚠️ **Done returns to the team screen; it does not close Settings** — the sub-screen rule John set on
     * 2026-10-23 ("clicked done for that page and it closed the whole thing out").
     */
    fun createGamesScreen(page: YouthTeamPage?) = SettingsPageSchema(
        id = "sports_youth_team_games",
        title = Chrome.GAMES_TITLE,
        doneButtonAction = SettingsPageSchema.DONE_BACK,
        sections = page?.sections.orEmpty()
            // A section JS sent with no rows is not drawn: a header naming a count with nothing beneath it
            // reads as a load failure. `groupTeamGames` only ever emits a group that has a game in it, so this
            // is a guard rather than a case — but a header alone is the one shape worth refusing outright.
            .filter { it.rows.isNotEmpty() }
            .map { sec ->
                SettingsSection(
                    header = sec.header.takeIf { it.isNotEmpty() },
                    items = sec.rows.flatMapIndexed { i, row -> gameRows(sec.key, i, row) }
                )
            }
    )

    /**
     * One game as up to TWO rows, which is how all four of its drawn fields are shown without composing any.
     *
     * 🔴 **WHY TWO.** A settings row renders as label + value ([SchemaItem.Info] → `SettingsItem.ValueDisplay`)
     * or as one line of text (`SettingsItem.Info`); there is no three-field read-only row, and adding one means
     * changing `SettingsItem`, the adapter and the layout — a shared-renderer unit, in files other threads
     * touch. Joining the fields instead would have made this the only place Kotlin composes user-visible text.
     * So: the game and its date on one row, its time and place on the next — and a played game's final in that
     * second row's VALUE slot, which is why four fields still fit in two rows. Nothing is dropped and nothing
     * is invented.
     * ⚠️ Amended 11-19: this said "all three of its fields" and "up to TWO rows" when `resultText` did not
     * exist. The count is now four, and the only case that reaches a third row is a game with no sub line at
     * all — see the branch below.
     *
     * ⚠️ **`side` IS DELIBERATELY UNUSED, and costs nothing.** `previewRow` already encodes it in the title —
     * "@ Dunedin" away, "vs Dunedin" home — so the phone's Home/Away pill is a second rendering of a fact the
     * label carries. Drawing a pill we have no widget for, or a word we would have to author, would add
     * nothing a household cannot already read.
     */
    private fun gameRows(sectionKey: String, index: Int, row: TeamGameRow): List<SchemaItem> = buildList {
        add(
            SchemaItem.Info(
                id = "youth_game_${sectionKey}_$index",
                label = row.title,
                staticValue = row.dateText.takeIf { it.isNotEmpty() }
            )
        )
        // Omitted entirely when JS sent nothing, rather than drawn as an empty line.
        //
        // 🔴 A PLAYED GAME'S FINAL RIDES THIS ROW'S VALUE SLOT (John 11-19) — "Mon 6:00 PM · Plant High" on the
        // left, "L 3-7" on the right, the same left-label/right-value shape the title row uses for its date. It
        // is JS's pre-joined `resultText`, drawn verbatim; the `{letter, score}` pair that travels beside it is
        // for the PHONE's coloured pill, and composing those two here would make this the only place Kotlin
        // authors user-visible text (row 272).
        // ⚠️ WHEN THERE IS NO SUB LINE the final becomes its own label-only row instead of riding an empty one:
        // an Info row with a blank label and only a value draws as an empty line with a number floating at its
        // right edge. `sub` is `when · location`, so this is the undated-and-placeless game, not the common case.
        val sub = row.sub.takeIf { it.isNotEmpty() }
        when {
            sub != null -> add(
                SchemaItem.Info(
                    id = "youth_game_${sectionKey}_${index}_sub",
                    label = sub,
                    staticValue = row.resultText
                )
            )
            row.resultText != null -> add(
                SchemaItem.Info(id = "youth_game_${sectionKey}_${index}_result", label = row.resultText)
            )
        }
    }
}
