package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.preferences.SportsRoster
import com.dashieapp.Dashie.halite.settings.pages.sports.YouthTeamPage
import org.json.JSONObject
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema
import com.dashieapp.Dashie.halite.settings.schema.wiring.YouthTeamEditState
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The native youth-team screens (A s198), built from existing SchemaItem types only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SportsYouthSchemaTest {

    private val roster = JSONArray("""[
        {"id":"nfl:kc","kind":"pro","league":"nfl","teamKey":"kc"},
        {"id":"youthSlot","kind":"youthSlot"},
        {"id":"y1","kind":"youth","name":"Celtic","color":"#00ff00","sport":"soccer","calendarIds":["c1"]},
        {"id":"y2","kind":"youth","matchName":"TBU 2012"},
        {"id":"y3","kind":"youth","name":"Flag Football","sport":"soccer",
         "series":[{"calendarId":"google-family@group.calendar.google.com","recurringEventId":"r-flag"}]}
    ]""")
    private val sports = listOf(YouthSport("soccer", "Soccer"))

    private fun items(schema: SettingsPageSchema) = schema.sections.flatMap { it.items }
    private fun nav(items: List<SchemaItem>) = items.filterIsInstance<SchemaItem.Navigation>()

    @Test fun `🔴 youth entries only - the slot and pro teams are not rows`() {
        val rows = SportsYouthSchema.youthRows(roster)
        assertEquals(listOf("y1", "y2", "y3"), rows.map { it.id })
        assertEquals("a team without a name shows the club feed's", "TBU 2012", rows[1].name)
        assertEquals(listOf(1, 0, 0), rows.map { it.calendarCount })
        assertEquals("only the series team carries a series", listOf(0, 0, 1), rows.map { it.seriesCount })
    }

    @Test fun `🔴 the Kids' teams section - a row per team, then Add`() {
        val section = SportsYouthSchema.kidsTeamsSection(SportsRoster.Result.Ok(roster), sports)
        val rows = nav(section.items)
        assertEquals(4, rows.size)
        assertEquals(SportsYouthSchema.NAV_TEAM_PREFIX + "y1", rows[0].navigateTo)
        assertEquals("#00ff00", rows[0].colorDot)
        assertEquals("Soccer · 1 calendar", rows[0].sublabel)
        assertEquals("No calendar yet", rows[1].sublabel)
        assertEquals(SportsYouthSchema.NAV_NEW, rows[3].navigateTo)
    }

    @Test fun `🔴 the summary line names the players when they are known - Soccer, 1 calendar, Jack, Char`() {
        val section = SportsYouthSchema.kidsTeamsSection(SportsRoster.Result.Ok(roster), sports,
            mapOf("y1" to listOf("Jack", "Char"), "y2" to emptyList()))
        val rows = nav(section.items)
        assertEquals("Soccer · 1 calendar · Jack, Char", rows[0].sublabel)
        assertEquals("CONTROL: a team with nobody assigned keeps its line as it was", "No calendar yet", rows[1].sublabel)
    }

    @Test fun `🔴 a series team reads "Games from your calendar", NOT "No calendar yet"`() {
        // Such a team is identified by a repeating event on a calendar the household already had — John's flag football
        // on the shared family calendar — so zero calendars is correct, not half-configured. "No calendar yet" told the
        // household their team was unfinished, which comes back later as a bug report about data rather than copy.
        val rows = nav(SportsYouthSchema.kidsTeamsSection(SportsRoster.Result.Ok(roster), sports).items)
        assertEquals("Soccer · " + SportsYouthSchema.FROM_CALENDAR_EVENT, rows[2].sublabel)
        // CONTROL: a team with neither calendars NOR a series still says so — the fix must not swallow the real case.
        assertEquals("No calendar yet", rows[1].sublabel)
    }

    @Test fun `🔴 a series team gets a read-only Games row where a club team gets Calendars`() {
        // ⚖️ John: "keep the team like club teams with calendars" — the same screen and the same edits, with ONE row
        // differing because the identity does. There is nothing to pick, so it is an Info row, not a picker that opens
        // empty; and `series` is identity that `updateYouthTeam` refuses, so the footer says how to actually change it.
        val series = SportsYouthSchema.createTeamScreen(false, "Soccer", "None", false, false, isSeriesTeam = true)
        val ids = items(series).map { it.id }
        assertTrue("the Games row must be present", ids.contains("youth_team_games"))
        assertFalse("and the Calendars picker must not be", ids.contains("youth_team_calendars"))
        val games = items(series).filterIsInstance<SchemaItem.Info>().first { it.id == "youth_team_games" }
        assertEquals(SportsYouthSchema.FROM_CALENDAR_EVENT, games.staticValue)
        assertTrue("it must say how to change which games",
            series.sections.any { it.footer?.contains("remove the team and add it again") == true })

        // CONTROL: an ordinary team is untouched — still the navigable Calendars row, still no Games row.
        val club = SportsYouthSchema.createTeamScreen(false, "Soccer", "1 selected", false, false)
        val clubIds = items(club).map { it.id }
        assertTrue(clubIds.contains("youth_team_calendars"))
        assertFalse(clubIds.contains("youth_team_games"))
    }

    @Test fun `the team screen has no player row - players come from calendar assignment`() {
        val ids = items(SportsYouthSchema.createTeamScreen(false, "Soccer", "1 selected", false, false)).map { it.id }
        assertFalse(ids.contains("youth_team_player"))
        assertTrue("CONTROL: the Sport row is still there", ids.contains("youth_team_sport"))
    }

    @Test fun `🔴 an unreadable roster offers no Add - nothing may write over what this build cannot read`() {
        val section = SportsYouthSchema.kidsTeamsSection(SportsRoster.Result.Refused("future shape"), sports)
        assertTrue(section.items.single() is SchemaItem.Info)
        assertFalse(nav(section.items).any { it.navigateTo == SportsYouthSchema.NAV_NEW })
    }

    @Test fun `🔴 a new team has Create and no Remove, an existing one has Save and a destructive Remove`() {
        val fresh = items(SportsYouthSchema.createTeamScreen(true, "", "None", false, false))
        val actions = fresh.filterIsInstance<SchemaItem.Action>()
        assertEquals(listOf("Create team"), actions.map { it.label })
        val existing = items(SportsYouthSchema.createTeamScreen(false, "Soccer", "1 selected", true, false))
            .filterIsInstance<SchemaItem.Action>()
        assertEquals(listOf(SportsYouthSchema.ACTION_SAVE, SportsYouthSchema.ACTION_REMOVE), existing.map { it.action })
        assertEquals("Save", existing[0].label)
        assertTrue(existing[1].destructive)
    }

    /** John, 2026-09-14: "Keeps the calendars; they stop being a team" was not great — say what actually happens. */
    @Test fun `🔴 the Remove section tells the household their calendars survive and where to remove them`() {
        val schema = SportsYouthSchema.createTeamScreen(false, "Soccer", "1 selected", true, false)
        val removeSection = schema.sections.single { s -> s.items.any { it is SchemaItem.Action && it.action == SportsYouthSchema.ACTION_REMOVE } }
        assertEquals("Your calendar(s) are not deleted. You can remove them in the calendar settings.", removeSection.footer)
    }

    @Test fun `🔴 Save reads Saving while the answer is out, and the Logo row only reports`() {
        val saving = items(SportsYouthSchema.createTeamScreen(false, "", "None", false, true))
        assertEquals("Saving…", saving.filterIsInstance<SchemaItem.Action>().first().label)
        val logo = saving.filterIsInstance<SchemaItem.Info>().single { it.label == "Logo" }
        assertEquals(SportsYouthSchema.LOGO_ADD, logo.staticValue)
        val withLogo = items(SportsYouthSchema.createTeamScreen(false, "", "None", true, false))
        assertEquals(SportsYouthSchema.LOGO_SET, withLogo.filterIsInstance<SchemaItem.Info>().single { it.label == "Logo" }.staticValue)
    }

    private val calendars = listOf(
        YouthCalendar("c1", "Celtic U13", "#111111", true, "y1", "Celtic"),
        YouthCalendar("c2", "TBU 2012B", "#222222", true, "y9", "TBU 2012B"),
        YouthCalendar("c3", "Family", "#333333", false, null, null),
    )

    @Test fun `🔴 a calendar on another team is unchecked and says whose it is`() {
        val rows = nav(items(SportsYouthSchema.createCalendarsScreen(calendars, listOf("c1", "c2"), "y1", false)))
        val byId = rows.associateBy { it.navigateTo.removePrefix(SportsYouthSchema.NAV_TOGGLE_CALENDAR_PREFIX) }
        assertEquals(true, byId.getValue("c1").checked)
        assertEquals(false, byId.getValue("c2").checked)
        assertEquals("On TBU 2012B", byId.getValue("c2").sublabel)
        assertNull(byId.getValue("c3").sublabel)
        val headers = SportsYouthSchema.createCalendarsScreen(calendars, emptyList(), "y1", false).sections.map { it.header }
        assertEquals(listOf("Looks like club schedules", "Other calendars"), headers)
    }

    // ── Colors: the D-pad color screen (John 2026-09-14; O -79 approved staging 8f5a47d7d) ──

    private fun colorRows(schema: SettingsPageSchema) = nav(items(schema))

    @Test fun `🔴 the Colors rows open the color screen and read the palette name, the raw hex, or None`() {
        val gold = items(SportsYouthSchema.createTeamScreen(false, "", "None", false, false, color = "#FFB612", alternateColor = ""))
        val main = gold.filterIsInstance<SchemaItem.Navigation>().single { it.id == "youth_team_color" }
        val second = gold.filterIsInstance<SchemaItem.Navigation>().single { it.id == "youth_team_alternate" }
        assertEquals(SportsYouthSchema.NAV_COLOR_PREFIX + SportsYouthSchema.FIELD_MAIN, main.navigateTo)
        assertEquals(SportsYouthSchema.NAV_COLOR_PREFIX + SportsYouthSchema.FIELD_SECOND, second.navigateTo)
        assertEquals("Gold", main.displayValue)
        assertEquals("#FFB612", main.colorDot)
        assertEquals("None", second.displayValue)
        assertNull(second.colorDot)
        val custom = items(SportsYouthSchema.createTeamScreen(false, "", "None", false, false, color = "#123456"))
            .filterIsInstance<SchemaItem.Navigation>().single { it.id == "youth_team_color" }
        assertEquals("#123456", custom.displayValue)
        assertEquals("#123456", custom.colorDot)
    }

    @Test fun `🔴 the color screen lists the palette with exactly the current one checked, its dot its hex`() {
        val rows = colorRows(SportsYouthColorSchema.createColorScreen(SportsYouthSchema.FIELD_MAIN, "#ffb612"))
        val palette = rows.filter { it.id.startsWith("youth_color_") && it.id != "youth_color_none" && it.id != "youth_color_other" }
        assertEquals(YouthTeamColors.PALETTE.size, palette.size)
        assertTrue("at least 12 named team colors, was ${palette.size}", palette.size >= 12)
        palette.forEach { row ->
            assertEquals(row.id, row.colorDot, row.navigateTo.removePrefix(SportsYouthSchema.NAV_PICK_COLOR_PREFIX + SportsYouthSchema.FIELD_MAIN + ":"))
        }
        assertEquals(listOf("Gold"), rows.filter { it.checked == true }.map { it.label })
        val other = rows.single { it.id == "youth_color_other" }
        assertEquals(false, other.checked)
        assertNull(other.displayValue)
    }

    @Test fun `🔴 a current hex outside the palette checks Other color and shows the hex - never unchecked everywhere`() {
        val rows = colorRows(SportsYouthColorSchema.createColorScreen(SportsYouthSchema.FIELD_MAIN, "#123456"))
        val checked = rows.filter { it.checked == true }
        assertEquals(listOf("youth_color_other"), checked.map { it.id })
        assertEquals("#123456", checked.single().displayValue)
        assertEquals(SportsYouthSchema.NAV_COLOR_OTHER_PREFIX + SportsYouthSchema.FIELD_MAIN, checked.single().navigateTo)
    }

    @Test fun `🔴 Second color offers None first, checked when blank, and Main does not offer it`() {
        val second = colorRows(SportsYouthColorSchema.createColorScreen(SportsYouthSchema.FIELD_SECOND, ""))
        assertEquals("youth_color_none", second.first().id)
        assertEquals(true, second.first().checked)
        assertEquals(SportsYouthSchema.NAV_PICK_COLOR_PREFIX + SportsYouthSchema.FIELD_SECOND + ":", second.first().navigateTo)
        val secondSet = colorRows(SportsYouthColorSchema.createColorScreen(SportsYouthSchema.FIELD_SECOND, "#FFB612"))
        assertEquals(false, secondSet.first().checked)
        assertNull(colorRows(SportsYouthColorSchema.createColorScreen(SportsYouthSchema.FIELD_MAIN, "")).find { it.id == "youth_color_none" })
    }

    @Test fun `🔴 a pick route resolves to its own field's key and hex - Main never writes Second`() {
        assertEquals(YouthTeamEditState.KEY_COLOR, SportsYouthColorSchema.keyFor(SportsYouthSchema.FIELD_MAIN))
        assertEquals(YouthTeamEditState.KEY_ALTERNATE_COLOR, SportsYouthColorSchema.keyFor(SportsYouthSchema.FIELD_SECOND))
        assertEquals(SportsYouthColorSchema.PickColor("second", "#FFB612"), SportsYouthColorSchema.parsePickColor("ext:youth_pick_color:second:#FFB612"))
        assertEquals(SportsYouthColorSchema.PickColor("second", ""), SportsYouthColorSchema.parsePickColor("ext:youth_pick_color:second:"))
        assertNull(SportsYouthColorSchema.parsePickColor("ext:youth_pick_color:elsewhere:#FFB612"))
        assertNull(SportsYouthColorSchema.parsePickColor("ext:youth_pick_sport:soccer"))
    }

    @Test fun `🔴 the palette is real named team colors - valid distinct hexes, distinct names`() {
        val p = YouthTeamColors.PALETTE
        assertTrue("at least 12, was ${p.size}", p.size >= 12)
        assertEquals(p.size, p.map { it.hex.uppercase() }.distinct().size)
        assertEquals(p.size, p.map { it.name }.distinct().size)
        p.forEach { assertTrue(it.hex, Regex("^#[0-9A-Fa-f]{6}$").matches(it.hex)); assertTrue(it.name.isNotBlank()) }
        assertEquals("Gold", YouthTeamColors.nameOf("#ffb612"))
        assertNull(YouthTeamColors.nameOf("#123456"))
    }

    @Test fun `🔴 loading and no calendars are different screens`() {
        val loading = items(SportsYouthSchema.createCalendarsScreen(emptyList(), emptyList(), null, true)).single()
        val empty = items(SportsYouthSchema.createCalendarsScreen(emptyList(), emptyList(), null, false)).single()
        assertTrue(loading is SchemaItem.Info && empty is SchemaItem.Info)
        assertFalse(loading.id == empty.id)
    }

    @Test fun `🔴 picking a calendar on another team is refused by name, and a free one toggles`() {
        val refused = SportsYouthSchema.toggleCalendar(calendars, listOf("c1"), "y1", "c2")
        assertEquals("That calendar is already on TBU 2012B", refused.refusal)
        assertEquals(listOf("c1"), refused.selected)
        val on = SportsYouthSchema.toggleCalendar(calendars, listOf("c1"), "y1", "c3")
        assertNull(on.refusal)
        assertEquals(listOf("c1", "c3"), on.selected)
        assertEquals(listOf("c3"), SportsYouthSchema.toggleCalendar(calendars, listOf("c1", "c3"), "y1", "c1").selected)
    }

    // ── "Who plays": the tri-state on the SCREEN ──────────────────────────────────────────────────────────

    private val kids = listOf(YouthKid("m-char", "Char"), YouthKid("m-jack", "Jack"))

    @Test
    fun `the row shows Automatic WITH its names, so a wrong derivation is visible`() {
        // 🔴 A bare "Automatic" tells the household nothing about whether the derivation got it right — which
        // is the exact thing they opened this row to check.
        assertEquals("Automatic · Jack", SportsYouthSchema.playersDisplay(null, kids, listOf("Jack")))
        assertEquals("Automatic · Char, Jack", SportsYouthSchema.playersDisplay(null, kids, listOf("Char", "Jack")))
        assertEquals("Automatic", SportsYouthSchema.playersDisplay(null, kids, emptyList()))
    }

    @Test
    fun `an explicit list shows the names - an explicit EMPTY list shows Nobody`() {
        assertEquals("Char", SportsYouthSchema.playersDisplay(listOf("m-char"), kids, listOf("Jack")))
        // 🔴 NOT "Automatic". An explicit empty list is a choice, and rendering it as Automatic would tell the
        // household the opposite of what is stored.
        assertEquals("Nobody", SportsYouthSchema.playersDisplay(emptyList(), kids, listOf("Jack")))
    }

    @Test
    fun `🔴 an UNRESOLVABLE list degrades to a count — never to Nobody (new APK, old JS)`() {
        // `kids` comes from `listYouthTeamKids`, which an older dashboard does not have. A NEW APK against OLD
        // JS therefore resolves every id to nothing — and saying "Nobody" there tells the household their team
        // has no players when it has two. A count is true without names.
        assertEquals("2 chosen", SportsYouthSchema.playersDisplay(listOf("m-char", "m-jack"), emptyList(), emptyList()))
        assertEquals("1 chosen", SportsYouthSchema.playersDisplay(listOf("m-char"), emptyList(), emptyList()))
        // 🔴 THE CONTROLS that make the leg mean something, and the second one caught the first version of this
        // fix over-firing. (a) an explicitly EMPTY list still says Nobody. (b) when the kid list IS available,
        // an id that is not in it means "nobody the household HAS" — a child who left the family — and that is
        // a different situation from being unable to resolve, so it must not degrade to a count.
        assertEquals("Nobody", SportsYouthSchema.playersDisplay(emptyList(), emptyList(), emptyList()))
        assertEquals("Nobody", SportsYouthSchema.playersDisplay(listOf("m-ghost"), kids, emptyList()))
        // And Automatic is unaffected — it never needed the kid list to render.
        assertEquals("Automatic · Jack", SportsYouthSchema.playersDisplay(null, emptyList(), listOf("Jack")))
    }

    @Test
    fun `an id the household no longer has is dropped from the row rather than shown raw`() {
        // A child removed from the family leaves a stale id. Rendering it would print a uuid at a parent.
        assertEquals("Char", SportsYouthSchema.playersDisplay(listOf("m-char", "m-ghost"), kids, emptyList()))
        assertEquals("Nobody", SportsYouthSchema.playersDisplay(listOf("m-ghost"), kids, emptyList()))
    }

    @Test
    fun `togglePlayer - ticking from Automatic starts a list, clearing the last returns to Automatic`() {
        assertEquals(listOf("m-char"), SportsYouthSchema.togglePlayer(null, "m-char"))
        assertEquals(listOf("m-char", "m-jack"), SportsYouthSchema.togglePlayer(listOf("m-char"), "m-jack"))
        assertEquals(listOf("m-jack"), SportsYouthSchema.togglePlayer(listOf("m-char", "m-jack"), "m-char"))
        // ⚖️ A judgement, written down as one: unticking everybody returns to Automatic rather than "nobody",
        // because that is the recoverable reading of a clearing gesture. "Nobody" stays reachable as a stored
        // state; it is simply not where clearing lands.
        assertEquals(null, SportsYouthSchema.togglePlayer(listOf("m-char"), "m-char"))
    }

    @Test
    fun `the picker checks Automatic when nothing is explicit, and the ticked children when something is`() {
        val auto = SportsYouthSchema.createPlayersScreen(kids, null, listOf("Jack"), isLoading = false)
        val autoRow = auto.sections.flatMap { it.items }.first { it.id == "youth_players_auto" }
        assertEquals(true, (autoRow as SchemaItem.Navigation).checked)
        assertEquals(false, auto.sections.flatMap { it.items }
            .filterIsInstance<SchemaItem.Navigation>().first { it.id == "youth_player_m-char" }.checked)

        val explicit = SportsYouthSchema.createPlayersScreen(kids, listOf("m-char"), listOf("Jack"), isLoading = false)
        val rows = explicit.sections.flatMap { it.items }.filterIsInstance<SchemaItem.Navigation>()
        assertEquals(false, rows.first { it.id == "youth_players_auto" }.checked)
        assertEquals(true, rows.first { it.id == "youth_player_m-char" }.checked)
        assertEquals(false, rows.first { it.id == "youth_player_m-jack" }.checked)
    }

    @Test
    fun `no children gets a SENTENCE, not an empty list that reads as a load failure`() {
        val empty = SportsYouthSchema.createPlayersScreen(emptyList(), null, emptyList(), isLoading = false)
        val ids = empty.sections.flatMap { it.items }.map { it.id }
        assertEquals(true, ids.contains("youth_players_none"))
        assertEquals(false, ids.any { it.startsWith("youth_player_m-") })

        val loading = SportsYouthSchema.createPlayersScreen(emptyList(), null, emptyList(), isLoading = true)
        assertEquals(true, loading.sections.flatMap { it.items }.map { it.id }.contains("youth_players_loading"))
    }

    @Test
    fun `the team screen carries a Who plays row`() {
        // The row must exist on the screen, not merely in the schema object's vocabulary — the "authored but
        // unreached" check, at the cheapest level it can be made.
        val screen = SportsYouthSchema.createTeamScreen(
            isNew = false, sportLabel = "Soccer", calendarsSummary = "1 selected", hasLogo = false,
            saving = false, playerMemberIds = null, kids = kids, derivedPlayers = listOf("Jack")
        )
        val row = screen.sections.flatMap { it.items }.first { it.id == "youth_team_players" }
        assertEquals("Who plays", row.label)
        assertEquals("Automatic · Jack", (row as SchemaItem.Navigation).displayValue)
        assertEquals(SportsYouthSchema.NAV_PLAYERS, row.navigateTo)
    }

    // ⚖️ John, 2026-10-05: a 'possible' club feed opens this editor with its calendar TICKED. The ruling holds only
    // if the household can SEE what it is about to claim — "1 selected" hides a school district's whole feed.
    private val tbu = YouthCalendar("google-ev4d@import.calendar.google.com", "TBU 2012B MLS Next HG", "#9fc6e7", true, null, null)
    private val family = YouthCalendar("google-fam@group.calendar.google.com", "Family", "#333333", false, null, null)

    @Test fun `🔴 one ticked calendar is NAMED, so the household sees what it is about to claim`() {
        assertEquals("TBU 2012B MLS Next HG", SportsYouthSchema.calendarsSummary(listOf(tbu.prefixedId), listOf(family, tbu)))
    }

    @Test fun `one ticked calendar whose name has not arrived yet reads the count, never a blank or an id`() {
        assertEquals("1 selected", SportsYouthSchema.calendarsSummary(listOf(tbu.prefixedId), emptyList()))
        assertEquals("1 selected", SportsYouthSchema.calendarsSummary(listOf(tbu.prefixedId), listOf(tbu.copy(name = "  "))))
    }

    @Test fun `none reads None, and several read their count`() {
        assertEquals("None", SportsYouthSchema.calendarsSummary(emptyList(), listOf(tbu)))
        assertEquals("2 selected", SportsYouthSchema.calendarsSummary(listOf(tbu.prefixedId, family.prefixedId), listOf(tbu, family)))
    }

    // ── D-429 C5 ②: "Check for updates" on the team screen (D6: on the import source; Kotlin-first surface) ─────────────

    @Test fun `🔴 C5 the Check-for-updates row exists ONLY for an existing team with a linked source — absent otherwise`() {
        val src = YouthSource(true, "Checks daily · last checked Thu 6:02 AM")
        fun row(isNew: Boolean, source: YouthSource?) = items(SportsYouthSchema.createTeamScreen(isNew, "Soccer", "1 selected",
            false, false, source = source)).firstOrNull { it.id == "youth_team_source" }
        val shown = row(false, src) as SchemaItem.Toggle
        assertEquals(YouthTeamEditState.KEY_SOURCE_UPDATES, shown.settingKey)
        assertEquals(SportsYouthSchema.ACTION_SOURCE_UPDATES, shown.onChanged)
        assertEquals("JS's sentence VERBATIM — Kotlin never words it", src.statusText, shown.sublabel)
        assertNull("no linked source ⇒ no row (absent, not disabled)", row(false, null))
        assertNull("a team being created has no source yet", row(true, src))
    }

    // ─── phase 3: the team PAGE's sections replacing three of the originals ──────────────────────────

    /**
     * A1's payload, parsed rather than constructed — the same rule the other phase-3 suites follow, and for
     * the same reason: a hand-built object cannot disagree with its author about the wire (trap 521).
     */
    private fun teamPage(): YouthTeamPage = YouthTeamPage.parse(
        JSONObject(
            """
            {
              "name": "Osceola", "sub": "s", "gamesKnown": true,
              "gamesRow": {"value": "16 · 9 to play", "sub": "Next: Sep 12 · @ Dunedin"},
              "allGamesLabel": "See all 16 games", "sections": [],
              "calendars": [{"calendarId": "g:mom", "name": "Mom", "color": "#B39DFF", "missing": false,
                             "countText": "16 games"}],
              "spareCalendars": [{"calendarId": "g:gran", "name": "Gran", "color": null}],
              "canAddCalendar": true,
              "addCalendarLabel": "＋ Add to another calendar",
              "calendarsNote": "These are the calendars the team's games are on.",
              "caps": {"removeFromCalendar": true},
              "schedule": {"keepUpToDateLabel": "Keep up to date", "keepUpToDate": true,
                           "statusText": "From MaxPreps", "checkNowLabel": "Check now"},
              "removeAll": {"offered": true, "label": "Remove games from all calendars", "note": "n"},
              "deleteTeam": {"label": "Delete team and its games", "note": "d"},
              "colors": {"main": null, "second": null},
              "prompts": {"removeCalendar": {"g:mom": {"confirm": {"title": "t", "message": "m",
                            "confirmText": "Remove from Mom", "cancelText": "Cancel", "destructive": true},
                            "progressTitle": "p"}},
                          "addCalendar": {"chooseTitle": "Add these games to",
                                          "progressTitle": {"g:gran": "Adding to Gran"}},
                          "removeAll": {"confirm": {"title": "t", "message": "m", "confirmText": "Remove them",
                                        "cancelText": "Cancel", "destructive": true},
                                        "progressTitle": "p", "resultTitle": "r"},
                          "deleteTeam": {"confirm": {"title": "t", "message": "d", "confirmText": "Delete",
                                         "cancelText": "Cancel", "destructive": true}}}
            }
            """.trimIndent()
        )
    )!!

    private val wired = setOf(
        SportsYouthTeamPageSchema.CONTROL_REMOVE_CALENDAR,
        SportsYouthTeamPageSchema.CONTROL_ADD_CALENDAR,
        SportsYouthTeamPageSchema.CONTROL_TOGGLE_UPDATES,
        SportsYouthTeamPageSchema.CONTROL_REMOVE_ALL,
        SportsYouthTeamPageSchema.CONTROL_DELETE_TEAM
    )

    /**
     * 🔴 NO PAGE ⇒ THE SCREEN THIS WAS BEFORE PHASE 3, byte for byte in behaviour. This is what makes the
     * change safe to ship before the payload is deployed everywhere, and on a dashboard that predates it.
     */
    @Test
    fun `without a page the team screen is unchanged`() {
        val ids = items(
            SportsYouthSchema.createTeamScreen(false, "Soccer", "1 selected", false, false, source = YouthSource(true, "From MaxPreps"))
        ).map { it.id }
        assertTrue("the original Calendars row", ids.contains("youth_team_calendars"))
        assertTrue("the original Remove team action", ids.contains("youth_team_remove"))
        assertTrue("the original Schedule link toggle", ids.contains("youth_team_source"))
        assertFalse("and none of A1's new rows", ids.any { it.startsWith("youth_team_cal_") })
        assertFalse(ids.contains("youth_team_games_all"))
        assertFalse(ids.contains("youth_team_delete"))
    }

    /**
     * 🔴 THE REPLACEMENT IS A SWAP, NOT AN ADDITION. The page supplies richer versions of three sections, and
     * drawing both sets would give a household TWO Check-for-updates switches and TWO ways to remove — worse
     * than either alone, and the kind of thing that only shows up on a device.
     */
    @Test
    fun `with a page the three replaced sections are gone, and nothing is duplicated`() {
        val all = items(
            SportsYouthSchema.createTeamScreen(
                false, "Soccer", "1 selected", false, false,
                source = YouthSource(true, "From MaxPreps"), page = teamPage(), teamPageControls = wired
            )
        )
        val ids = all.map { it.id }

        // Out: the originals the page replaces.
        assertFalse("the Calendars row is replaced by On these calendars", ids.contains("youth_team_calendars"))
        assertFalse("Remove team is replaced by the two destructive sections", ids.contains("youth_team_remove"))

        // In: A1's rows.
        assertTrue(ids.contains("youth_team_games_all"))
        assertTrue(ids.contains("youth_team_cal_g:mom"))
        assertTrue(ids.contains("youth_team_add_calendar"))
        assertTrue(ids.contains("youth_team_remove_all"))
        assertTrue(ids.contains("youth_team_delete"))

        // 🔴 EXACTLY ONE updates control, and it is the page's.
        assertEquals("two Check-for-updates rows would be the whole bug", 1, ids.count { it == "youth_team_source" })
        // Every id unique, so no RecyclerView reuses one row's state for another.
        assertEquals(ids.size, ids.distinct().size)
        // And the team's own editable rows all survive — this replaces sections, it does not take over.
        for (kept in listOf("youth_team_save", "youth_team_name", "youth_team_sport", "youth_team_players")) {
            assertTrue(kept, ids.contains(kept))
        }
    }

    /** With nothing wired, the page draws but nothing destructive does — board A1's dead-control rule. */
    @Test
    fun `a page with no wired controls adds no destructive rows`() {
        val ids = items(
            SportsYouthSchema.createTeamScreen(false, "Soccer", "1 selected", false, false, page = teamPage())
        ).map { it.id }
        assertFalse(ids.contains("youth_team_remove_all"))
        assertFalse(ids.contains("youth_team_delete"))
        assertFalse(ids.contains("youth_team_add_calendar"))
        assertTrue("the read-only Games row still opens A2", ids.contains("youth_team_games_all"))
    }

    /** The add chooser offers the SPARES, titled by JS, each row carrying its own id. */
    @Test
    fun `the add-calendar screen offers the spares in JS's words`() {
        val screen = SportsYouthTeamPageSchema.createAddCalendarScreen(teamPage())
        assertEquals("Add these games to", screen.title)
        val row = items(screen).single() as SchemaItem.Navigation
        assertEquals("Gran", row.label)
        assertEquals(SportsYouthTeamPageSchema.NAV_PICK_ADD_CALENDAR_PREFIX + "g:gran", row.navigateTo)
        assertEquals(SettingsPageSchema.DONE_BACK, screen.doneButtonAction)

        // A page we could not read still gets a titled screen that says there is nothing to pick, rather
        // than an unlabelled blank one.
        val none = SportsYouthTeamPageSchema.createAddCalendarScreen(null)
        assertEquals(SportsYouthTeamPageSchema.Chrome.ADD_CALENDAR_TITLE, none.title)
        assertTrue(items(none).single() is SchemaItem.Info)
    }

}
