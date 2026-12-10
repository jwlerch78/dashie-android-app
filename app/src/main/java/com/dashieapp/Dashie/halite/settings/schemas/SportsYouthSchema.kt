package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.preferences.SportsRoster
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.settings.schema.wiring.YouthTeamEditState
import org.json.JSONArray

/** One youth team on the Sports root. */
data class YouthTeamRow(
    val id: String,
    val name: String,
    val color: String?,
    val sport: String?,
    val calendarCount: Int,
    /** Series descriptors on the entry: a team identified by its GAMES rather than by a calendar it owns. */
    val seriesCount: Int = 0
)

/** One row of `dashieSports.listYouthTeamCalendars()` (contract row 107). */
data class YouthCalendar(
    val prefixedId: String,
    val name: String,
    val color: String,
    val looksLikeClub: Boolean,
    val teamId: String?,
    val teamName: String?
)

/** One row of `dashieSports.listYouthSports()` (contract row 107). */
data class YouthSport(val key: String, val label: String)

/**
 * One row of `dashieSports.listYouthTeamKids()` (contract row 107) — a child the household could put on a team.
 *
 * 📌 HOUSEHOLD-WIDE, not per team, and that is the property the feature rests on: a picker that offered only the
 * currently-derived children could never be used to CORRECT a wrong derivation, which is why it exists.
 */
data class YouthKid(val id: String, val name: String)

/**
 * A team's import source for the "Check for updates" row (D-429 C5 ②; contract row 107). `statusText` is JS's sentence
 * (js/shared/import/source-status-words.js — the phone's exact words): Kotlin renders it and NEVER words or derives a
 * state itself, so there is no threshold or string to drift here. Do not cache it natively "for speed" (I, 11-12).
 */
data class YouthSource(val checkUpdates: Boolean, val statusText: String)

/**
 * The native youth-team screens (Thread A s198; O -79 approved `staging 80bce1413`): the Kids' teams section on the
 * Sports root, the team screen, and its Calendars and Sport sub-screens — the phone's web form
 * (`youth-team-form.js`) rebuilt from the existing [SchemaItem] types, with no new widget.
 *
 * Runtime lists (calendars, sports) are separate schema functions with an `isLoading` flag, re-created on refresh —
 * the `SportsPageSchema.createTargetPickerScreen` shape, because a `Picker` bakes its options in before the JS
 * round-trip answers.
 *
 * ⚠️ [toggleCalendar]'s refusal is a PRE-CHECK shown before the tap lands (the phone's `youth-team-flow.js` does the
 * same); `youth-teams.js` still refuses the clash on save, so the rule's owner stays JS.
 */
object SportsYouthSchema {

    const val NAV_NEW = "ext:youth_team_new"
    const val NAV_TEAM_PREFIX = "ext:youth_team:"
    const val NAV_CALENDARS = "ext:youth_calendars"
    const val NAV_SPORT = "ext:youth_sport"
    const val NAV_TOGGLE_CALENDAR_PREFIX = "ext:youth_toggle_calendar:"
    const val NAV_PICK_SPORT_PREFIX = "ext:youth_pick_sport:"
    /** `ext:youth_color:<field>` opens the color screen; `ext:youth_pick_color:<field>:<hex>` picks (hex blank = None). */
    const val NAV_COLOR_PREFIX = "ext:youth_color:"
    const val NAV_PICK_COLOR_PREFIX = "ext:youth_pick_color:"
    const val NAV_COLOR_OTHER_PREFIX = "ext:youth_color_other:"
    /** `ext:youth_players` opens the picker; `ext:youth_toggle_player:<memberId>` ticks one; `…_auto` returns to derived. */
    const val NAV_PLAYERS = "ext:youth_players"
    const val NAV_TOGGLE_PLAYER_PREFIX = "ext:youth_toggle_player:"
    const val NAV_PLAYERS_AUTO = "ext:youth_players_auto"
    const val FIELD_MAIN = "main"
    const val FIELD_SECOND = "second"
    const val ACTION_SAVE = "youth_team_save"
    const val ACTION_SOURCE_UPDATES = "youth_team_source_updates"
    const val ACTION_REMOVE = "youth_team_remove"

    /**
     * Under "Remove team" and in its confirm dialog (John, 2026-09-14: "Keeps the calendars; they stop being a team" was
     * not great). ONE string for both surfaces; the phone twin (`youth-team-flow.js`) carries the same bytes.
     */
    const val REMOVE_NOTE = "Your calendar(s) are not deleted. You can remove them in the calendar settings."

    // O -79 ruling ①: the crest is set from the phone; native only reports it.
    const val LOGO_SET = "Logo set"
    const val LOGO_ADD = "Add a logo from the Dashie app on your phone"

    val HEX = Regex("^#[0-9a-fA-F]{6}$")

    /** The youth entries in a roster, in roster order. The Kids' games slot and pro teams are not rows. */
    fun youthRows(entries: JSONArray): List<YouthTeamRow> = (0 until entries.length()).mapNotNull { i ->
        val o = entries.optJSONObject(i) ?: return@mapNotNull null
        if ((o.opt("kind") as? String) != SportsRoster.KIND_YOUTH) return@mapNotNull null
        val id = (o.opt("id") as? String).orEmpty()
        if (id.isEmpty()) return@mapNotNull null
        fun text(key: String) = (o.opt(key) as? String).orEmpty()
        YouthTeamRow(
            id = id,
            // `displayNameFor` in team-roster.js: the household's name, else the club feed's.
            name = text("name").ifEmpty { text("matchName") },
            color = text("color").takeIf { HEX.matches(it) },
            sport = text("sport").ifEmpty { null },
            calendarCount = YouthTeamEditState.calendarIdsOf(o).size,
            seriesCount = o.optJSONArray("series")?.length() ?: 0
        )
    }

    /** A series team's stand-in for the calendar count. ONE string, mirrored in `sports-schema.js` (contract row 152). */
    const val FROM_CALENDAR_EVENT = "Games from your calendar"

    /**
     * "Soccer · 1 calendar · Jack, Char", or "No calendar yet"; the sport is omitted until its label is known, and the
     * players until they load (John, 2026-09-16: the kids assigned to the team's calendars, decided in JS).
     *
     * 🔴 A SERIES TEAM HAS NO CALENDAR OF ITS OWN AND THAT IS NOT A GAP. Such a team is identified by a repeating event
     * on a calendar the household already had — John's flag football on the shared family calendar — so it legitimately
     * has zero calendars. Reading "No calendar yet" told the household their team was half set up, which is the kind of
     * thing that comes back later as a bug report about data rather than about copy.
     */
    fun teamSublabel(row: YouthTeamRow, sports: List<YouthSport>, players: List<String> = emptyList()): String {
        val count = when {
            row.seriesCount > 0 -> FROM_CALENDAR_EVENT
            row.calendarCount == 0 -> "No calendar yet"
            row.calendarCount == 1 -> "1 calendar"
            else -> "${row.calendarCount} calendars"
        }
        val label = sports.find { it.key == row.sport }?.label.orEmpty()
        return listOf(label, count, players.joinToString(", ")).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /**
     * The Kids' teams section. 🔴 A roster this build cannot read offers NO Add row: a write built on top of a roster
     * that could not be parsed would replace it (the rule `toggleSportsTeam` already follows).
     */
    fun kidsTeamsSection(roster: SportsRoster.Result, sports: List<YouthSport>, players: Map<String, List<String>> = emptyMap()): SettingsSection = when (roster) {
        is SportsRoster.Result.Refused -> SettingsSection(
            header = "Kids' teams",
            items = listOf(SchemaItem.Info(id = "youth_teams_unreadable", label = "Can't read your team list on this app version"))
        )
        is SportsRoster.Result.Ok -> SettingsSection(
            header = "Kids' teams",
            items = youthRows(roster.entries).map { r ->
                SchemaItem.Navigation(
                    id = "youth_team_${r.id}",
                    label = r.name,
                    navigateTo = NAV_TEAM_PREFIX + r.id,
                    sublabel = teamSublabel(r, sports, players[r.id].orEmpty()),
                    colorDot = r.color
                )
            } + SchemaItem.Navigation(id = "youth_team_add", label = "＋ Add a team", navigateTo = NAV_NEW)
        )
    }

    /**
     * The Calendars row's value. ONE ticked calendar is NAMED ("TBU 2012B MLS Next HG"); several read their count.
     *
     * ⚖️ John, 2026-10-05: a game card's "Add as kids' team" for a club feed it is only GUESSING at ('possible')
     * opens this editor with that calendar ticked. That is safe only as review-before-save — the reason O's 09-28
     * rule existed is a school district's feed claimed whole as one kid's team — so the household has to SEE which
     * calendar is ticked before pressing Save. "1 selected" hid it. A name not yet loaded reads the count, never
     * an id; the editor asks for the list on open and refreshes when it lands (`showYouthTeamEditor`).
     */
    fun calendarsSummary(ids: List<String>, calendars: List<YouthCalendar>): String = when (ids.size) {
        0 -> "None"
        1 -> calendars.firstOrNull { it.prefixedId == ids[0] }?.name?.takeIf { it.isNotBlank() } ?: "1 selected"
        else -> "${ids.size} selected"
    }

    /** The team screen. Save sits FIRST: on the phone it was below the fold and John could not find it (09-13). */
    fun createTeamScreen(
        isNew: Boolean,
        sportLabel: String,
        calendarsSummary: String,
        hasLogo: Boolean,
        saving: Boolean,
        color: String = "",
        alternateColor: String = "",
        /** Last, with a default, so every existing positional call site keeps compiling unchanged. */
        isSeriesTeam: Boolean = false,
        /**
         * 🔴 NULL MEANS AUTOMATIC, and that is not the same as an empty list. Null ⇒ derive the players from
         * calendar assignment (John's 2026-09-16 rule); a list ⇒ these children, explicitly. Collapsing the two
         * would freeze today's derivation on the first Save, so a sibling later assigned to the club calendar
         * would silently never join the team — invisible and delayed, which is the failure shape this feature
         * has already produced three of.
         */
        playerMemberIds: List<String>? = null,
        /** The pickable children (`listYouthTeamKids`), for rendering the explicit names. */
        kids: List<YouthKid> = emptyList(),
        /** What Automatic currently resolves to, for the row's sublabel — JS's answer, never recomputed here. */
        derivedPlayers: List<String> = emptyList(),
        /** D-429 C5 ②: the team's import source (JS-worded), or null = no "Check for updates" row. */
        source: YouthSource? = null,
        /**
         * Board A1's payload, or null when it has not arrived (or this dashboard predates it).
         *
         * 🔴 **NULL MEANS DRAW EXACTLY THE SCREEN THIS WAS BEFORE PHASE 3.** Three sections below are
         * REPLACED when a page is present — the Calendars row (or the series team's Games row), the
         * Schedule link section, and Remove team — because the page supplies richer versions of all three
         * ("On these calendars", its own Schedule section, and the two destructive sections). Drawing both
         * would give a household two Check-for-updates switches and two ways to remove, which is worse than
         * either. Keeping the null branch byte-identical is what makes this safe to ship before the payload
         * is deployed everywhere.
         */
        page: com.dashieapp.Dashie.halite.settings.pages.sports.YouthTeamPage? = null,
        /** Which of A1's controls have handlers. See `TEAM_PAGE_WIRED`; empty = the page draws read-only. */
        teamPageControls: Set<String> = emptySet()
    ) = SettingsPageSchema(
        id = "sports_youth_team",
        title = if (isNew) "Add a Team" else "Team",
        // ⚖️ John, 2026-10-23: *"'Done' should do the same thing"* as the screen's own button. So Done SAVES
        // the draft; it does not close Settings and it does not discard. The screen closes itself when the
        // save ANSWER lands (`finishYouthWrite`), so a refused or unanswered save keeps the draft on screen
        // with its own message — which is the behaviour pressing "Create team" already had.
        doneButtonAction = ACTION_SAVE,
        sections = buildList {
            val saveLabel = when {
                saving -> "Saving…"
                isNew -> "Create team"
                else -> "Save"
            }
            add(SettingsSection(items = listOf(SchemaItem.Action(id = "youth_team_save", label = saveLabel, action = ACTION_SAVE))))
            add(SettingsSection(header = "Team", items = listOf(
                SchemaItem.TextInput(id = "youth_team_name", label = "Name", settingKey = YouthTeamEditState.KEY_NAME,
                    placeholder = "Celtic", dialogMode = true, dialogTitle = "Team name"),
                SchemaItem.TextInput(id = "youth_team_short", label = "Short name", settingKey = YouthTeamEditState.KEY_SHORT_NAME,
                    placeholder = "For \"Let's go Celtic!\"", dialogMode = true, dialogTitle = "Short name"),
                // ⚠️ A SECOND FIELD, not a rename of the one above. `shortName` is what a card prints as the
                // team's NAME (`displayNameFor`); this is what the round badge shows. John 10-23: "so that I
                // can set it to CEL instead of CU (celtic U13)".
                // 🔴 THE LIMIT IS STATED, NOT ENFORCED: SchemaItem.TextInput has no maxLength and nothing in
                // Settings has ever needed one, so adding it would mean changing the shared schema and its
                // renderer — its own unit. Over-length degrades safely: `monogramText` ignores anything past
                // 4 and falls back to the initials, which is the pre-2026-10-23 behaviour, never a wrong badge.
                SchemaItem.TextInput(id = "youth_team_abbr", label = "Abbreviation", settingKey = YouthTeamEditState.KEY_ABBR,
                    placeholder = "CEL", sublabel = "Up to 4 letters, shown on the team's badge",
                    dialogMode = true, dialogTitle = "Abbreviation"),
                SchemaItem.Navigation(id = "youth_team_sport", label = "Sport", navigateTo = NAV_SPORT,
                    displayValue = sportLabel.ifEmpty { "Not set" }),
                // ⚖️ John, 2026-09-25: *"the add a team area should also allow us to assign kids to the team"*.
                // Until this row existed only the event sheet could set players, so a team made here derived them
                // from calendar assignment and a WRONG derivation could not be corrected anywhere in the product.
                SchemaItem.Navigation(id = "youth_team_players", label = "Who plays", navigateTo = NAV_PLAYERS,
                    displayValue = playersDisplay(playerMemberIds, kids, derivedPlayers))
            )))
            // ⚖️ John, 2026-09-25, on a team added from an event: *"keep the team like club teams with calendars"* — the
            // same screen and the same edits, with ONE row differing because the identity differs. A series team's games
            // come from an event on a calendar it does not own, so there is nothing to pick and nothing to navigate to:
            // an Info row that states where the games come from, not a Navigation row that opens an empty picker.
            //
            // 🔴 IT IS NOT EDITABLE, DELIBERATELY. `series` is identity, like `matchName` — `updateYouthTeam` refuses it
            // outright — because re-pointing which games a team claims from a rename screen is not a rename. Changing it
            // means removing the team and adding it again from the right event, which is why the footer says so.
            // Replaced by the page's "On these calendars", which is what fixes "Calendars: None".
            if (page == null) add(if (isSeriesTeam) SettingsSection(
                footer = "These games came from an event on your calendar. To change which games, remove the team and add it again from the right event.",
                items = listOf(SchemaItem.Info(id = "youth_team_games", label = "Games", staticValue = FROM_CALENDAR_EVENT))
            ) else SettingsSection(items = listOf(
                SchemaItem.Navigation(id = "youth_team_calendars", label = "Calendars", navigateTo = NAV_CALENDARS,
                    displayValue = calendarsSummary)
            )))
            // A D-pad can pick from a palette but cannot type a code well (John, 2026-09-14): each row opens the color
            // screen; "Other color…" there is the typed code, on the SAME key.
            add(SettingsSection(header = "Colors", items = listOf(
                SchemaItem.Navigation(id = "youth_team_color", label = "Main color", navigateTo = NAV_COLOR_PREFIX + FIELD_MAIN,
                    displayValue = SportsYouthColorSchema.display(color, FIELD_MAIN), colorDot = color.takeIf { HEX.matches(it) }),
                SchemaItem.Navigation(id = "youth_team_alternate", label = "Second color", navigateTo = NAV_COLOR_PREFIX + FIELD_SECOND,
                    displayValue = SportsYouthColorSchema.display(alternateColor, FIELD_SECOND), colorDot = alternateColor.takeIf { HEX.matches(it) })
            )))
            // D-429 C5 ② (D6: the switch lives on the import source; this is its tablet surface, Kotlin-first). Drawn ONLY
            // for a team a pasted schedule link became (B5's link) — absent otherwise, never disabled. The sublabel is JS's
            // sentence verbatim (source-status-words.js, the phone's words); nothing here words or derives a state.
            // Replaced by the page's own Schedule section, which carries JS's labels as well as its status.
            if (page == null && !isNew && source != null) add(SettingsSection(header = "Schedule link", items = listOf(
                SchemaItem.Toggle(id = "youth_team_source", label = "Check for updates",
                    settingKey = YouthTeamEditState.KEY_SOURCE_UPDATES, sublabel = source.statusText,
                    onChanged = ACTION_SOURCE_UPDATES)
            )))
            add(SettingsSection(header = "Logo", items = listOf(
                SchemaItem.Info(id = "youth_team_logo", label = "Logo", staticValue = if (hasLogo) LOGO_SET else LOGO_ADD)
            )))
            // Replaced by the page's two destructive sections: remove-the-games-only, and delete the team.
            if (page == null && !isNew) add(SettingsSection(
                footer = REMOVE_NOTE,
                items = listOf(SchemaItem.Action(id = "youth_team_remove", label = "Remove team", action = ACTION_REMOVE, destructive = true))
            ))
            // A1's new sections, in board order, after the team's own rows.
            addAll(SportsYouthTeamPageSchema.teamPageSections(page, teamPageControls))
        }
    )

    /** Calendars to pick from: club schedules first. Loading and "none found" are different screens. */
    fun createCalendarsScreen(
        calendars: List<YouthCalendar>,
        selected: List<String>,
        teamId: String?,
        isLoading: Boolean
    ) = SettingsPageSchema(
        id = "sports_youth_calendars",
        title = "Calendars",
        // 🔴 A SUB-SCREEN OF THE TEAM EDITOR: Done returns to the team, it does NOT close Settings.
        // John, 2026-10-23, on this exact screen: *"I went into the 'Who plays' section and clicked done
        // for that page and it closed the whole thing out instead of letting me finish the set up of the
        // team."* Nothing here is saved by Done — the draft is written by the editor's own save.
        doneButtonAction = SettingsPageSchema.DONE_BACK,
        sections = when {
            isLoading -> listOf(SettingsSection(items = listOf(SchemaItem.Info(id = "youth_calendars_loading", label = "Loading calendars…"))))
            calendars.isEmpty() -> listOf(SettingsSection(items = listOf(SchemaItem.Info(id = "youth_calendars_empty", label = "No calendars found"))))
            else -> {
                val club = calendars.filter { it.looksLikeClub }
                val other = calendars.filterNot { it.looksLikeClub }
                val footer = "Pick more than one if the team's games come from two places."
                buildList {
                    if (club.isNotEmpty()) add(calendarSection("Looks like club schedules", club, selected, teamId, if (other.isEmpty()) footer else null))
                    if (other.isNotEmpty()) add(calendarSection("Other calendars", other, selected, teamId, footer))
                }
            }
        }
    )

    private fun calendarSection(
        header: String,
        calendars: List<YouthCalendar>,
        selected: List<String>,
        teamId: String?,
        footer: String?
    ) = SettingsSection(header = header, footer = footer, items = calendars.map { c ->
        val takenElsewhere = c.teamId != null && c.teamId != teamId
        SchemaItem.Navigation(
            id = "youth_calendar_${c.prefixedId}",
            label = c.name,
            navigateTo = NAV_TOGGLE_CALENDAR_PREFIX + c.prefixedId,
            sublabel = if (takenElsewhere) "On ${c.teamName ?: "another team"}" else null,
            colorDot = c.color.takeIf { HEX.matches(it) },
            checked = !takenElsewhere && selected.contains(c.prefixedId)
        )
    })

    /** The sport list JS supplies (`listYouthSports`); an empty list means the dashboard predates it. */
    fun createSportScreen(
        sports: List<YouthSport>,
        current: String,
        isLoading: Boolean
    ) = SettingsPageSchema(
        id = "sports_youth_sport",
        title = "Sport",
        // 🔴 A SUB-SCREEN OF THE TEAM EDITOR: Done returns to the team, it does NOT close Settings.
        // John, 2026-10-23, on this exact screen: *"I went into the 'Who plays' section and clicked done
        // for that page and it closed the whole thing out instead of letting me finish the set up of the
        // team."* Nothing here is saved by Done — the draft is written by the editor's own save.
        doneButtonAction = SettingsPageSchema.DONE_BACK,
        sections = when {
            isLoading -> listOf(SettingsSection(items = listOf(SchemaItem.Info(id = "youth_sports_loading", label = "Loading sports…"))))
            sports.isEmpty() -> listOf(SettingsSection(items = listOf(
                SchemaItem.Info(id = "youth_sports_unavailable", label = "The dashboard needs an update before a sport can be picked")
            )))
            else -> listOf(SettingsSection(items =
                listOf(SchemaItem.Navigation(id = "youth_sport_none", label = "Not set", navigateTo = NAV_PICK_SPORT_PREFIX, checked = current.isEmpty())) +
                    sports.map { s ->
                        SchemaItem.Navigation(id = "youth_sport_${s.key}", label = s.label.ifEmpty { s.key },
                            navigateTo = NAV_PICK_SPORT_PREFIX + s.key, checked = s.key == current)
                    }
            ))
        }
    )

    /** Automatic's label on the row and in the picker. ONE string, so the two surfaces cannot drift. */
    const val PLAYERS_AUTOMATIC = "Automatic"
    /** An explicitly EMPTY roster — a real choice, and never what an unresolvable list renders as. */
    const val PLAYERS_NOBODY = "Nobody"
    const val PLAYERS_AUTOMATIC_NOTE = "From who is assigned to the team's calendars"
    /** The header over the explicit children. A constant because the web picker shows the same word (row 160). */
    const val PLAYERS_OR_CHOOSE = "Or choose"

    /**
     * The "Who plays" row's value: `Automatic · Jack, Char`, or the explicitly picked names, or `Automatic`.
     *
     * ⚠️ AUTOMATIC STILL SHOWS ITS NAMES. A bare "Automatic" tells the household nothing about whether the
     * derivation got it right — which is the exact thing they came to this row to check.
     */
    fun playersDisplay(
        playerMemberIds: List<String>?,
        kids: List<YouthKid>,
        derivedPlayers: List<String>
    ): String {
        if (playerMemberIds == null) {
            return listOf(PLAYERS_AUTOMATIC, derivedPlayers.joinToString(", "))
                .filter { it.isNotEmpty() }.joinToString(" · ")
        }
        // An explicit EMPTY list is a real choice — "nobody plays on this team" — and must not read as Automatic.
        if (playerMemberIds.isEmpty()) return PLAYERS_NOBODY
        val names = playerMemberIds.mapNotNull { id -> kids.find { it.id == id }?.name }
        // 🔴 "NOBODY" IS ONLY TRUE FOR AN EXPLICITLY EMPTY LIST — never for a list we cannot RESOLVE, and the
        // difference is a compat case, not a hypothetical. `kids` comes from `listYouthTeamKids`, a member an
        // older dashboard does not have, so a NEW APK against OLD JS resolves every id to nothing. Returning
        // "Nobody" there tells the household their team has no players when it has two, which is a false
        // statement about their own data and exactly the kind that never gets reported as a bug.
        // A count is true without names, and it degrades rather than lying. (Traced 2026-09-28 while answering
        // "does this row render without the JS half?" — the answer was no, and this is why that matters.)
        // ⚠️ AND THE BRANCH IS ON `kids`, NOT ON `names`, which the first version got wrong and the existing
        // stale-id leg caught. Two different situations produce an empty `names`:
        //   • `kids` is EMPTY       ⇒ we cannot resolve anything (old JS) ⇒ a count is the true statement
        //   • `kids` is NON-empty   ⇒ these ids are not current children (a child left the family)
        //                            ⇒ "Nobody" is correct: nobody the household HAS is on this team
        if (names.isEmpty()) {
            return if (kids.isEmpty()) {
                if (playerMemberIds.size == 1) "1 chosen" else "${playerMemberIds.size} chosen"
            } else {
                PLAYERS_NOBODY
            }
        }
        return names.joinToString(", ")
    }

    /**
     * The picker. Automatic is a row, not an absence — see [createTeamScreen]'s `playerMemberIds`.
     *
     * 🔴 WHY A MODE ROW RATHER THAN AN EMPTY TICK LIST. With checkboxes alone, "nothing ticked" is ambiguous
     * between *derive from the calendars* and *nobody plays*, and those are different stored states (null vs
     * `[]`). The household cannot express the difference and we cannot read it back. One row removes the
     * ambiguity in both directions.
     */
    fun createPlayersScreen(
        kids: List<YouthKid>,
        selected: List<String>?,
        derivedPlayers: List<String>,
        isLoading: Boolean
    ) = SettingsPageSchema(
        id = "sports_youth_players",
        title = "Who plays",
        // 🔴 A SUB-SCREEN OF THE TEAM EDITOR: Done returns to the team, it does NOT close Settings.
        // John, 2026-10-23, on this exact screen: *"I went into the 'Who plays' section and clicked done
        // for that page and it closed the whole thing out instead of letting me finish the set up of the
        // team."* Nothing here is saved by Done — the draft is written by the editor's own save.
        doneButtonAction = SettingsPageSchema.DONE_BACK,
        sections = when {
            isLoading -> listOf(SettingsSection(items = listOf(
                SchemaItem.Info(id = "youth_players_loading", label = "Loading…")
            )))
            // 🔴 A HOUSEHOLD WITH NO CHILDREN GETS A SENTENCE, NOT AN EMPTY LIST. An empty screen reads as a
            // load failure, and the two need to be distinguishable on sight (the `createCalendarsScreen` rule).
            kids.isEmpty() -> listOf(SettingsSection(items = listOf(
                SchemaItem.Info(id = "youth_players_none", label = "No children in your family yet"),
                SchemaItem.Info(id = "youth_players_none_hint", label = "Add them in Settings › Family")
            )))
            else -> listOf(
                SettingsSection(
                    footer = PLAYERS_AUTOMATIC_NOTE,
                    items = listOf(SchemaItem.Navigation(
                        id = "youth_players_auto", label = PLAYERS_AUTOMATIC, navigateTo = NAV_PLAYERS_AUTO,
                        sublabel = derivedPlayers.joinToString(", ").ifEmpty { null },
                        checked = selected == null
                    ))
                ),
                SettingsSection(header = PLAYERS_OR_CHOOSE, items = kids.map { k ->
                    SchemaItem.Navigation(
                        id = "youth_player_${k.id}", label = k.name,
                        navigateTo = NAV_TOGGLE_PLAYER_PREFIX + k.id,
                        checked = selected?.contains(k.id) == true
                    )
                })
            )
        }
    )

    /**
     * Tick or untick one child. Ticking from Automatic starts an explicit list; unticking the last one returns
     * to Automatic rather than to "nobody".
     *
     * ⚖️ THAT LAST RULE IS A JUDGEMENT AND IS WRITTEN DOWN AS ONE. Unticking everybody could mean either
     * thing, and returning to Automatic is the recoverable reading: a household that truly wants nobody is
     * expressing something the game-day banner has no use for, while a household that has just cleared the
     * list almost certainly wants the default back. "Nobody" remains REACHABLE — it is what an explicit empty
     * list renders as — but it is not where a clearing gesture lands.
     */
    fun togglePlayer(selected: List<String>?, kidId: String): List<String>? {
        val current = selected ?: emptyList()
        val next = if (current.contains(kidId)) current - kidId else current + kidId
        return if (next.isEmpty()) null else next
    }

    data class Toggle(val selected: List<String>, val refusal: String?)

    /** Pick or unpick a calendar; one on ANOTHER team is refused by that team's name and the selection is unchanged. */
    fun toggleCalendar(
        calendars: List<YouthCalendar>,
        selected: List<String>,
        teamId: String?,
        calendarId: String
    ): Toggle {
        val cal = calendars.find { it.prefixedId == calendarId }
        if (cal?.teamId != null && cal.teamId != teamId) {
            return Toggle(selected, "That calendar is already on ${cal.teamName ?: "another team"}")
        }
        return Toggle(if (selected.contains(calendarId)) selected - calendarId else selected + calendarId, null)
    }
}
