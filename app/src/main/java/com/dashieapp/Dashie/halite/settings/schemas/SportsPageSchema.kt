package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.SettingsSection
import com.dashieapp.Dashie.halite.settings.pages.sports.SportsDataNotice

/**
 * Schema for the Sports settings page (Piece 0, v1).
 *
 * Reached from the Sports Control Center card, which is gated on
 * [com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences.hasAlphaAccess] — John,
 * 2026-09-06: "We also need to alpha gate the sports functionality … so it only shows for my test
 * accounts."
 *
 * ── WHY THIS PAGE IS READ-ONLY IN v1, deliberately ──────────────
 * The write target (`sports.targetCalendarId`) is an ACCOUNT-level household choice owned by JS in
 * `user_settings`; Kotlin only mirrors it (see `SportsPreferences`' ownership note and the
 * `NON_DEVICE` classification that rests on it). The native PICKER — which must fetch
 * `writableCalendars()` through the WebView and write back by asking JS, the way
 * `CalendarItemEditing.addCalendarTag` does — is the next unit. Shipping a Navigation row now,
 * pointing at a picker that does not exist, would be the exact defect this thread's routing gate
 * was written to catch: a control that renders and does nothing.
 *
 * So v1 STATES the current target and says plainly where it is changed. An empty target is
 * reported as "Not set" and never as a default: `SportsPreferences.targetCalendarId` treats empty
 * as "no target chosen", and the writer must do nothing rather than guess a calendar — putting a
 * household's games on a calendar it did not pick is worse than the feature not working.
 */
object SportsPageSchema {

    fun create(
        kids: SettingsSection? = null,
        detected: List<com.dashieapp.Dashie.halite.settings.pages.sports.DetectedTeam> = emptyList()
    ) = SettingsPageSchema(
        id = "sports",
        title = "Sports",
        sections = listOfNotNull(
            // 🔴 THE WIDGET TOGGLE IS FIRST, BY JOHN'S WORDS — 2026-11-21, verbatim: "Can we add a
            // toggle for that to the top of the sports widget controls?" It sits above the detected
            // section even though that one is conditional, so the answer to "is the widget on?" is
            // the first thing on the page rather than a row the household scrolls past teams to find.
            widgetSection(),
            // FIRST, and only when there is something to offer — John, 2026-09-16, approving "a
            // 'Found on your Google account' section at the top of the Sports page". A household
            // with nothing to discover (John's own, which follows all four of its subscribed
            // calendars) sees no section at all rather than an empty header.
            detectedSection(detected),
            teamsSection(),
            // Kids' teams — the native youth-team screens (A s198, `SportsYouthSchema`), built by the page wiring from
            // the roster mirror. Its own section for now; a single ordered list with the Kids' games slot is a later unit.
            kids,
            // 🔴 `unfavoriteSection()` REMOVED 2026-11-17 — the "When you remove a team" row. It existed
            // on John's 11-16 ruling that the remembered answer *"should be changeable in settings"*; he
            // then moved the model to always-ask and had the setting deleted, which supersedes it. The
            // question is now asked every time instead of being configured once.
            // 🔴 THE SAME FRAGMENT THE THEME PAGE RENDERS — see EventThemeSection. Do not
            // declare these rows here: two hand-authored copies of one piece of state drift
            // silently, and the user-visible failure is "I toggled it in Theme and Sports did
            // not change". John ruled both surfaces; the fragment is how both stay one setting.
            EventThemeSection.sportsSection()
            // 🔴 `targetCalendarSection()` REMOVED 2026-09-16 (§4 writer retirement, John's word).
            // The row chose which calendar Dashie WROTE games to — and nothing writes games any
            // more: a followed team is subscribed to Google's own `#sports@` calendar, which the
            // household already sees. Leaving the row would offer a household a choice with no
            // effect, which is the "control that renders and does nothing" defect this page's own
            // header warns about. `sports.targetCalendarId` is NOT deleted: the key stays in
            // SETTINGS_KEY_MAP and `SportsPreferences` keeps mirroring it, because OLD APKs still
            // render this row and their writes must keep round-tripping. `createTargetPickerScreen`
            // and its `ext:sports_target_picker` route also stay, unreachable from here, so an old
            // deep link still lands somewhere sane.
            // `aboutSection()` — the "Sports is an early preview…" Info row — was REMOVED
            // 2026-09-11 with the rest of the page's subtext (John, from a device screenshot).
            // It had also gone stale: it said team picking "is still being built" months after the
            // picker shipped, so it was describing a page that no longer existed.
        )
    )

    // ── The sports widget ───────────────────────────────────────────

    /**
     * The sports WIDGET axis — a SECOND switch from the sports functionality (John, 2026-11-21,
     * verbatim: *"I'm wondering there's a way to manage sports themes and functionality + calendar
     * adds without turning on the sports widget ... The sports functionality is good for GA I think,
     * but the widget needs work before it's ready."*).
     *
     * ⚠️ NO SUBLABEL, like every other row on this page — John ruled the subtext off it three
     * separate times (09-11 from a device screenshot, and twice before). The label says what it does.
     *
     * 🔴 NO `defaultValue` IS SET HERE AND SETTING ONE WOULD BE MISLEADING RATHER THAN HARMLESS.
     * `SchemaSettingsFragment.kt:284` renders a Toggle as `isChecked = valueProvider.getBoolean(...)`
     * and never reads `defaultValue` at all. The real default is COHORT-DEPENDENT — an un-chosen
     * household falls back to the beta cohort — which a static boolean cannot express, so the
     * fallback is resolved in the value-provider getter (`ConnectionSettingsWiring`
     * `SportsSettingsWiring.registerSportsPreferences`) where it CAN be. A `defaultValue` written beside that would be a
     * second, dead statement of the default, and the next reader would not be able to tell which
     * one the screen obeys.
     *
     * 🔴 NO `onChanged` EITHER, for the same reason as the Event Theme row: the side effect this row
     * needs is the JS write that PERSISTS it, and that runs in the toggle INTERCEPTOR
     * (`SettingsCallbackWiring`) because only the interceptor can `cancel()` and snap the
     * optimistically-flipped Switch back when the dashboard is unreachable. An `onChanged` fires
     * after the commit and cannot undo it.
     */
    private fun widgetSection() = SettingsSection(
        header = "Dashboard",
        items = listOf(
            SchemaItem.Toggle(
                id = ROW_SPORTS_WIDGET,
                label = "Show Sports widget",
                settingKey = "sports.widgetEnabled"
            )
        )
    )

    // ── Found on your Google account ────────────────────────────────

    /**
     * Teams the household already has a Google calendar for, offered as a one-tap follow.
     *
     * ⚠️ NO FOOTER, deliberately (John, 2026-09-11: *"We don't need any of the subtext on this
     * settings page"*). The header says where these came from; the row says which team.
     *
     * 🔴 THAT RULING WAS SUPERSEDED FOR THE SUBLABEL ON 2026-11-18 — AND IT IS QUOTED ABOVE ON PURPOSE,
     * NOT DELETED. John was re-asked with his own 09-11 words in front of him, told that they cover
     * these rows exactly, and chose *"it supersedes — give those rows the subtext"* over putting the
     * information somewhere that is not subtext and over dropping it. ⇒ **the 09-11 ruling stands for
     * this page except these rows.**
     * ⚠️ **DO NOT "RESTORE" THE CLEAN PAGE AS A TIDY-UP.** This paragraph is the only thing standing
     * between the next reader and deleting a sublabel John asked for twice — the first time without
     * anyone realising it reversed a standing ruling, which is why he was asked again.
     *
     * 🔴 WHY THE ROWS NEED IT AT ALL: a detected team is one whose Google calendar the household ALREADY
     * has, so it is EXEMPT from the add ask (`planNewFollows`'s `isAlreadyOnCalendar`, and
     * `alreadyOnGoogle` in `toggleSportsTeam`). Without the sublabel, following one of these silently
     * skips a question the other rows ask, and the feature reads as inconsistent rather than considerate.
     *
     * The calendar's own name still rides along in [DetectedTeam] for the web/mobile mirror and is still
     * not rendered here — that half of the 09-11 ruling is untouched.
     *
     * 🔴 The rows carry the PICKER'S toggle target, not a new one. A second follow path would be a
     * second writer for one roster, which is how a selection starts disagreeing with itself — the
     * same reason the "Your teams" rows on the league screen reuse it.
     */
    private fun detectedSection(
        detected: List<com.dashieapp.Dashie.halite.settings.pages.sports.DetectedTeam>
    ): SettingsSection? {
        if (detected.isEmpty()) return null
        return SettingsSection(
            header = "Found on your Google account",
            items = detected.map { t ->
                SchemaItem.Navigation(
                    id = "sports_detected_${t.league}_${t.teamKey}",
                    label = t.name,
                    navigateTo = "ext:toggle_sports_team:${t.league}:${t.teamKey}",
                    // Unticked by construction — everything here is a team the household does NOT
                    // follow. A checkmark affordance rather than a chevron, because the row is the
                    // action and there is nowhere to drill into.
                    checked = false,
                    // 🔴 MUST NOT BEGIN WITH A DOUBLE QUOTE: `SettingsAdapter` renders a sublabel that
                    // starts with `"` in `dashie_orange` (:231-235), which would make a plain statement
                    // of fact look like an alert. It does not today; this is here so it still does not
                    // if the wording ever changes.
                    sublabel = SportsProTeamSchema.Words.ALREADY_ON_CALENDAR
                )
            }
        )
    }

    // ── Which teams ─────────────────────────────────────────────────

    // The pro and college count only: kids' teams are their own section below, so counting them here read as "6 teams"
    // over a list of 4 (John, 2026-09-16).
    private fun teamsSection() = SettingsSection(
        header = "Pro/College Teams",
        items = listOf(
            SchemaItem.Navigation(
                id = "sports_teams",
                label = "Your teams",
                navigateTo = "ext:sports_leagues",
                // Registered in SportsSettingsWiring.registerSportsPreferences.
                displayValueKey = "sports.selectedTeamsDisplay"
            ),
            // 🔴 ONE ROW, NOT A PARAGRAPH — and that is the whole reason this is a row rather than the Info
            // block `aboutSection()` used to be. John, 2026-09-21: *"I just want a hyperlink on the settings
            // page to re-show that modal. It a lot of text slapped on the settings page"*. The notice itself
            // is a modal, shown once on the first pro follow; this re-opens it, because a disclosure nobody
            // can re-read is one that expires.
            // ⚠️ THIS IS THE THIRD TIME TEXT HAS BEEN REMOVED FROM THIS PAGE on his instruction — the
            // `aboutSection()` Info row (09-11, from a device screenshot) and the picker's "Already on your
            // Google Calendar" fine print before it. Anything added here stays one line.
            SchemaItem.Navigation(
                id = "sports_data_notice",
                label = SportsDataNotice.LINK_LABEL,
                navigateTo = "ext:sports_data_notice"
            )
        )
    )

    /**
     * How a FOLLOWED team's row is drawn on the two lists that hoist them.
     *
     * 🔴 THIS TYPE EXISTS BECAUSE `checked` AND `navigateTo` MUST AGREE, AND NOTHING ELSE ENFORCES IT.
     * `SettingsAdapter` hides the chevron whenever `checked` is non-null (`:248-255`) — deliberately, so
     * a row that IS the choice does not also look like a way in. Both followed-row sites set
     * `checked = true` today and route to a toggle, which is correct and consistent.
     *
     * ⚠️ The moment a followed row navigates to [SportsProTeamSchema] instead, that pairing INVERTS: the
     * row must drop its tick and show a chevron, or it draws "tap to untoggle" over an action that
     * means "open". A lying affordance is the same class of defect as a dead control. Passing the two
     * together makes it impossible to change one and forget the other.
     *
     * @param checked  `true`/`false` for a tick, or **null for a chevron** — a way in rather than a choice.
     * @param sublabel the row's subtext, or null for none. ⚖️ John, 2026-11-17: *"Just go with on calendar
     *   but make it subtext"* — and say NOTHING when a team is not synced, so null is a real answer.
     */
    data class FollowedRowStyle(
        val checked: Boolean? = true,
        val sublabel: (String, String) -> String? = { _, _ -> null }
    ) {
        companion object {
            /** Today's behaviour: the row IS the follow toggle. The default everywhere, so no caller changes by accident. */
            val TOGGLE = FollowedRowStyle()
        }
    }

    // ── What an unfavorite does to the calendar ─────────────────────
    //
    // 🔴 THE WHOLE SECTION WAS DELETED 2026-11-17, not unlinked — `NAV_UNFAVORITE`,
    // `NAV_SET_UNFAVORITE`, `unfavoriteSection()`, `UNFAVORITE_OPTIONS`, `unfavoriteLabel()` and
    // `createUnfavoriteActionScreen()`. John moved the favorite model to ALWAYS ASK on both the add and
    // the remove, so there is no remembered answer left to state or change, and a "When you remove a
    // team" row offering three answers would be a control over a setting nothing reads — the exact
    // "renders and does nothing" defect this page's own header warns about.
    //
    // Deleted rather than commented out, following `targetCalendarSection()` below: an unused private
    // function is a compile warning and a commented-out one invites reinstatement. Git history holds the
    // rows and the three labels ("Ask me each time" / "Hide the games" / "Keep the games") if the model
    // ever reverses.
    //
    // ⚠️ UNLIKE `createTargetPickerScreen`, NO UNREACHABLE ROUTE IS KEPT FOR OLD DEEP LINKS, and the
    // asymmetry is deliberate rather than an oversight. `ext:` routes are emitted by this schema and
    // consumed by this APK's own nav handler — both ship in the same artifact, so deleting the row makes
    // the route unemittable in the same breath. There is no JS/native skew to survive here, which is
    // precisely the skew `sports.targetCalendarId`'s kept route exists for.
    //
    // 📌 The PROMPT is untouched and asked MORE often now: `UnfavoriteCalendarPrompt` +
    // `SportsUnfavoritePrompting.wireUnfavoritePrompt`. What went is only the memory of the answer.

    // ── Where the games go ──────────────────────────────────────────
    //
    // `targetCalendarSection()` lived here until 2026-09-16 and was DELETED with the writer (§4),
    // not merely unlinked: an unused private function is a compile warning, and a commented-out one
    // invites reinstatement. See the note in `create()` for what stays and why. Git history holds
    // the rows if the writer is ever un-retired.

    // ── The team picker (Piece 2a) ──────────────────────────────────

    /** League chooser. Two entries today (NFL, College Football); a list rather than two hard rows
     *  so adding a league is a catalogue change, not a schema change. */
    fun createLeaguePickerScreen(
        leagues: List<Pair<String, String>> = emptyList(),
        chosen: List<com.dashieapp.Dashie.halite.settings.pages.sports.CatalogueTeam> = emptyList(),
        isLoading: Boolean = false,
        // See `followTarget`. A preview caller passes its own verb; the rows are otherwise identical.
        target: (String, String) -> String = ::followTarget,
        leagueTarget: (String) -> String = { "ext:sports_teams:$it" },
        // See [FollowedRowStyle]. Defaults to today's behaviour so a preview caller is unaffected.
        followedStyle: FollowedRowStyle = FollowedRowStyle.TOGGLE
    ) = SettingsPageSchema(
        id = "sports_leagues",
        title = "Your Teams",
        sections = if (isLoading) {
            listOf(SettingsSection(items = listOf(
                SchemaItem.Info(id = "sports_leagues_loading", label = "Loading…")
            )))
        } else if (leagues.isEmpty()) {
            listOf(SettingsSection(items = listOf(
                SchemaItem.Info(id = "sports_leagues_empty", label = "No leagues available.")
            )))
        } else {
            buildList {
                // 🔴 WHAT YOU FOLLOW, ABOVE THE WAY TO ADD MORE (John, 2026-09-11: "we should show
                // selected teams at the top above the league selector").
                //
                // The screen is titled "Your Teams" and, before this, showed none of them — it was
                // a list of leagues to drill into, so the only way to see what the household
                // followed was to walk every league and read the checkmarks. The count on the
                // parent row said "4 teams" and this page could not name one of them.
                //
                // ⚠️ Rows carry the SAME toggle target as the picker's, so unfollowing works here
                // and there is no second write path to keep in step. `chosen` arrives resolved
                // against the catalogue, so a team whose league has not loaded yet simply is not
                // listed rather than rendering as a bare key.
                if (chosen.isNotEmpty()) {
                    add(SettingsSection(
                        header = "Your teams",
                        items = chosen.map { t ->
                            SchemaItem.Navigation(
                                id = "sports_following_${t.league}_${t.teamKey}",
                                label = t.name,
                                navigateTo = target(t.league, t.teamKey),
                                sublabel = followedStyle.sublabel(t.league, t.teamKey),
                                // 🔴 PAIRED WITH `target` BY [FollowedRowStyle], never set here: a tick
                                // suppresses the chevron, so a row that navigates must pass null.
                                checked = followedStyle.checked
                            )
                        }
                    ))
                }
                add(SettingsSection(
                    header = if (chosen.isNotEmpty()) "Add teams" else null,
                    items = leagues.map { (id, name) ->
                        SchemaItem.Navigation(
                            id = "sports_league_$id",
                            label = name,
                            navigateTo = leagueTarget(id)
                        )
                    }
                ))
            }
        }
    )

    /**
     * Team chooser for one league.
     *
     * Grouped leagues get one section per conference — FBS is 136 schools and a flat list is
     * unusable on a TV remote. Ungrouped leagues (the NFL's 32) get a single section.
     *
     * 🔴 The `alreadySubscribed` sublabel is not decoration — but what it SAYS reversed on
     * 2026-09-16 with the writer's retirement (§4), and the history matters because the row reads
     * like a contradiction otherwise. Original ruling, 2026-09-06: a household that already
     * subscribed Google's own `#sports@` calendar and then followed the team here got a SECOND copy
     * of every game, so the mark warned and the row stayed unselected. That double-write no longer
     * exists — nothing writes games at all now — so the same mark tells the household that the
     * calendar it already has is what the follow will use. The row is still not pre-ticked:
     * following changes the dashboard's colours, and presence of a calendar is not a request for
     * that (John's "do we label it as a favorite automatically?", answered: offer, never assume).
     */
    fun createTeamPickerScreen(
        leagueName: String = "",
        teams: List<com.dashieapp.Dashie.halite.settings.pages.sports.CatalogueTeam> = emptyList(),
        groups: List<String> = emptyList(),
        selected: Set<Pair<String, String>> = emptySet(),
        isLoading: Boolean = false,
        // See `followTarget`. `selected` still drives the HOISTING either way — a preview caller
        // wants the same "what you follow, above the rest" ordering; only the verb and the tick differ.
        target: (String, String) -> String = ::followTarget,
        isChecked: ((String, String) -> Boolean)? = null,
        // Applies to the HOISTED "Your teams" section only — the catalogue sections below it are
        // unaffected, because a catalogue row still IS the follow toggle. See [FollowedRowStyle].
        followedStyle: FollowedRowStyle = FollowedRowStyle.TOGGLE
    ) = SettingsPageSchema(
        id = "sports_team_picker",
        title = leagueName.ifEmpty { "Teams" },
        sections = if (isLoading) {
            listOf(SettingsSection(items = listOf(
                SchemaItem.Info(id = "sports_teams_loading", label = "Loading teams…")
            )))
        } else if (teams.isEmpty()) {
            // Distinct from "loading": an empty catalogue means the payload broke, and saying
            // "no teams" while still fetching would be a confident lie.
            listOf(SettingsSection(items = listOf(
                SchemaItem.Info(id = "sports_teams_empty", label = "No teams available.")
            )))
        } else {
            // 🔴 SELECTED TEAMS ARE HOISTED INTO THEIR OWN SECTION, NOT SORTED IN PLACE (John,
            // 2026-09-11: "the selected teams should be sorted to the top too").
            //
            // Sorting within each section was the smaller change and it does not work here: FBS is
            // 136 schools across 11 conference sections, so "first inside your conference" can sit
            // most of a screen down and is invisible — the household still cannot see what it
            // follows without hunting. Hoisting is what the instruction actually asks for.
            //
            // ⚠️ A hoisted team is REMOVED from its conference section rather than shown twice.
            // One team rendering as two rows that toggle each other is the kind of duplicate the
            // `alreadySubscribed` mark exists to prevent elsewhere on this very screen. Untoggle it
            // and it drops straight back into its conference, which is the behaviour that makes the
            // top section legible as "what you follow" rather than as a second catalogue.
            // The caller's tick rule, or "is this team followed" when it did not supply one.
            val tick: (String, String) -> Boolean = isChecked ?: { l, k -> selected.contains(l to k) }
            val chosen = teams.filter { selected.contains(it.league to it.teamKey) }
            val rest = teams.filterNot { selected.contains(it.league to it.teamKey) }
            buildList {
                if (chosen.isNotEmpty()) add(teamSection("Your teams", chosen, selected, target, tick, followedStyle))
                if (groups.isEmpty()) {
                    if (rest.isNotEmpty()) add(teamSection(null, rest, selected, target, tick))
                } else {
                    // Empty conferences are SKIPPED. Before hoisting they could not occur; now a
                    // conference whose only team you follow would render as a bare header over
                    // nothing.
                    groups.forEach { g ->
                        val inGroup = rest.filter { it.group == g }
                        if (inGroup.isNotEmpty()) add(teamSection(g, inGroup, selected, target, tick))
                    }
                }
            }
        }
    )

    private fun teamSection(
        header: String?,
        teams: List<com.dashieapp.Dashie.halite.settings.pages.sports.CatalogueTeam>,
        selected: Set<Pair<String, String>>,
        target: (String, String) -> String = ::followTarget,
        isChecked: (String, String) -> Boolean = { l, k -> selected.contains(l to k) },
        // null ⇒ a catalogue section: the row IS the choice, drawn exactly as before. Non-null ⇒ the
        // hoisted "Your teams" section, whose rows may instead be a way in. See [FollowedRowStyle].
        followedStyle: FollowedRowStyle? = null
    ) = SettingsSection(
        header = header,
        items = teams.map { t ->
            SchemaItem.Navigation(
                id = "sports_team_${t.teamKey}",
                label = t.name,
                navigateTo = target(t.league, t.teamKey),
                // No fine print (John, 2026-09-16, on the Samsung: "We don't need the fine print there. it's not relevant
                // anymore."). The row once warned "adding it here would duplicate every game", then invited "follow to use
                // it for themes"; with the writer retired, following a subscribed team adds nothing to any calendar, so
                // there is nothing left to say. `CatalogueTeam.alreadySubscribed` is still parsed; nothing on this row reads it.
                sublabel = followedStyle?.sublabel?.invoke(t.league, t.teamKey),
                // A checkmark, not a chevron: a CATALOGUE row IS the choice, not a way in.
                // ⚠️ On the hoisted section the style decides, because a followed row may navigate to the
                // team's own screen instead — and a tick suppresses the chevron (`SettingsAdapter:248-255`),
                // so a navigating row that kept its tick would read as "tap to untoggle".
                checked = if (followedStyle != null) followedStyle.checked else isChecked(t.league, t.teamKey)
            )
        }
    )

    /**
     * The follow/unfollow target every team row carries by default — ONE write path for the roster.
     *
     * 🔴 A FUNCTION SO A SECOND CALLER CAN SUBSTITUTE ITS OWN, WITHOUT A BRANCH IN THE BUILDER.
     * Thread Y, 2026-09-17, is adding a Display → Theme section that PREVIEWS any team's game-day
     * theme with no game on the schedule; its rows want the same grouped, hoisted list and a
     * different verb (`ext:preview_team_theme:…`), and its checkmark means "is this the team being
     * previewed", not "is this team followed". Both are injected — and only those two — because an
     * `if (preview)` inside the schema builder is where one screen quietly becomes two, which is the
     * drift the shared `EventThemeSection` fragment exists to prevent one file over.
     *
     * ⚠️ The DEFAULTS are what keep every existing caller unchanged. A row that passes neither
     * behaves exactly as it did before this parameter existed.
     */
    fun followTarget(league: String, teamKey: String) = "ext:toggle_sports_team:$league:$teamKey"

    // ── Which teams may theme the dashboard ─────────────────────────

    /** The route to [createGameDayTeamsScreen]. Named here; rendered by `EventThemeSection`. */
    /** The widget toggle's row id — the one Toggle on this page that is not part of a shared fragment. */
    const val ROW_SPORTS_WIDGET = "sports_widget_enabled"

    const val NAV_GAMEDAY_TEAMS = "ext:sports_gameday_teams"

    /** The per-team toggle this screen's rows carry; the id is a roster entry's, not a team key. */
    const val NAV_TOGGLE_GAMEDAY = "ext:toggle_gameday_team:"

    /**
     * Which of the household's teams may drive the game-day theme ON THEIR OWN.
     *
     * ⚖️ John, 2026-09-17, on following a baseball team: *"We probably need to have a way for us to
     * set game day theming at the selected team level (or be able to de-select certain teams from
     * participating). You're right that MLB might be a bit much"* — a 162-game season would theme
     * the dashboard nearly every day from April to October.
     *
     * ⚖️ Same ruling, the half that is easy to lose: a de-selected team **stays manually
     * choosable**. This screen governs the AUTOMATIC theme only; the hamburger's Event Theme chooser
     * still offers every team playing this week, so a household can still put the Yankees up for a
     * playoff game deliberately. The filter lives on the auto legs in `game-day-controller.js` and
     * NOT in `game-day-window.js`, which is what keeps that true.
     *
     * 🔴 A SEPARATE SCREEN RATHER THAN A SWITCH ON EACH "Your teams" ROW, and the reason is
     * mechanical rather than aesthetic: those rows' tap already UNFOLLOWS the team
     * (`createLeaguePickerScreen`, and `teamSection` above). One gesture cannot mean both "stop
     * following" and "stop theming" — and the failure mode of overloading it is a household that
     * meant to quiet the theme and instead deleted the team's games.
     *
     * Rows are every followed team, kids' teams included: a child's club team themes on its game day
     * exactly as a pro team does, so it must be governable in the same place. `youthSlot` is not a
     * team and is absent by construction (it carries no name to render).
     *
     * @param teams roster order, `id` to the name to show
     * @param off   ids the household has de-selected; everything else is on, because absence is the
     *              on state in the store as well (`SportsRoster.themesGameDay`)
     */
    fun createGameDayTeamsScreen(
        teams: List<Pair<String, String>> = emptyList(),
        off: Set<String> = emptySet(),
        isLoading: Boolean = false
    ) = SettingsPageSchema(
        id = "sports_gameday_teams",
        title = "Game Day Teams",
        sections = listOf(
            SettingsSection(
                items = when {
                    // "Loading…" and "you follow nobody" look identical as an empty list and mean
                    // opposite things — the same distinction the target picker draws, for the same
                    // reason: the names arrive from a JS round-trip that has not returned yet.
                    isLoading -> listOf(
                        SchemaItem.Info(id = "sports_gameday_loading", label = "Loading teams…")
                    )
                    teams.isEmpty() -> listOf(
                        SchemaItem.Info(
                            id = "sports_gameday_empty",
                            label = "No teams yet — follow a team and it will appear here."
                        )
                    )
                    else -> teams.map { (id, name) ->
                        SchemaItem.Navigation(
                            id = "sports_gameday_$id",
                            label = name,
                            navigateTo = "$NAV_TOGGLE_GAMEDAY$id",
                            // Ticked = this team themes on its own. A checkmark, not a chevron:
                            // the row IS the choice.
                            checked = !off.contains(id)
                        )
                    }
                }
            )
        )
    )

    // ── The games-calendar picker ───────────────────────────────────

    /**
     * The target-calendar picker, built from a list JS supplies at runtime.
     *
     * ⚠️ A separate schema function rather than a `subScreens` [SchemaItem.Picker], and that is not
     * a style choice: `Picker.options` is baked in when [create] runs, which happens BEFORE the JS
     * round-trip returns — a Picker here would render permanently empty. This is the shape
     * `CalendarPageSchema.createSelectCalendarsScreen` uses for the same reason.
     *
     * The three states are deliberately distinguishable. "Loading…" and "no writable calendars"
     * look identical as an empty list but mean opposite things, and telling a household it has no
     * writable calendars when the fetch simply has not returned is a lie the UI would tell
     * confidently.
     */
    fun createTargetPickerScreen(
        calendars: List<com.dashieapp.Dashie.halite.settings.pages.sports.WritableCalendar> = emptyList(),
        currentId: String = "",
        isLoading: Boolean = false
    ) = SettingsPageSchema(
        id = "sports_target_picker",
        title = "Games Calendar",
        sections = if (isLoading) {
            listOf(SettingsSection(items = listOf(
                SchemaItem.Info(id = "sports_picker_loading", label = "Loading calendars…")
            )))
        } else if (calendars.isEmpty()) {
            listOf(SettingsSection(items = listOf(
                SchemaItem.Info(
                    id = "sports_picker_empty",
                    label = "No calendars you can write to. Add a calendar account, or give an " +
                        "existing one write access, and come back."
                )
            )))
        } else {
            listOf(SettingsSection(
                footer = "Games for your teams are added to this calendar.",
                items = calendars.map { cal ->
                    SchemaItem.Navigation(
                        id = "sports_pick_${cal.prefixedId}",
                        label = cal.name,
                        navigateTo = "ext:pick_sports_calendar:${cal.prefixedId}",
                        colorDot = cal.color.ifEmpty { null },
                        // Checkmark instead of a chevron — this row IS the choice, not a way in.
                        checked = cal.prefixedId == currentId
                    )
                }
            ))
        }
    )

}
