package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.pages.sports.YouthTeamPage
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Board A1's sections and board A2's Games screen ([SportsYouthTeamPageSchema]).
 *
 * 🔴 **THE FIXTURE IS A PARSED PAYLOAD, NEVER A HAND-BUILT [YouthTeamPage].** Constructing the data classes
 * directly would let a leg assert a state JS cannot produce — the mistake that reddened a correct parse in s15
 * (trap 520c) and whose cheap "fix" would have moved a gating rule into Kotlin. Going through
 * [YouthTeamPage.parse] also means these legs and `YouthTeamPageDataTest`'s cannot drift apart about the wire
 * format, which is what let five wrong field names survive a green suite.
 *
 * 🔴 **THE TWO CALENDARS CARRY DELIBERATELY DIFFERENT CONFIRM WORDS** ("Remove from Mom" / "Remove from Dad
 * work") so that a positional read of the per-calendar prompts shows up as a row wearing the OTHER calendar's
 * sentence. Identical wording would make the bug invisible — and a household would be asked to approve taking
 * games off a calendar they did not tap. Proven by mutation, not assumed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SportsYouthTeamPageSchemaTest {

    /**
     * ⚠️ `removeAll.offered` IS DERIVED AS `gamesKnown && removeAllOffered`, NOT TAKEN AS A FREE PARAMETER,
     * because JS derives it the same way (`team-page-view.js`: *"Not offered when the games are unknown
     * either: the confirm names a COUNT … and there is no honest number to put in it"*). A fixture that could
     * send `offered: true` with `gamesKnown: false` would be asserting a state JS cannot produce — the mistake
     * that reddened a correct parse in s15, whose cheap "fix" would have moved the gating rule into Kotlin
     * (trap 520c). It is wired shut here so no later leg can express it by passing one flag.
     */
    private fun page(
        gamesKnown: Boolean = true,
        removeAllOffered: Boolean = true,
        caps: String = """{"removeFromCalendar": true}"""
    ): YouthTeamPage = YouthTeamPage.parse(
        JSONObject(
            """
            {
              "name": "Osceola",
              "sub": "Warriors · Soccer · Mary plays",
              "gamesKnown": $gamesKnown,
              "gamesRow": {"value": "16 · 9 to play", "sub": "Next: Sep 12 · @ Dunedin · Fri 6:00 PM"},
              "allGamesLabel": "See all 16 games",
              "sections": [
                {"key": "upcoming", "header": "Coming up · 9", "played": false,
                 "rows": [{"dateText": "Sep 12", "title": "@ Dunedin", "sub": "Fri 6:00 PM · Dunedin HS",
                           "side": "away"},
                          {"dateText": "Sep 19", "title": "vs Largo", "sub": "Fri 7:00 PM", "side": "home"}]},
                {"key": "october", "header": "October", "played": false, "rows": []}
              ],
              "calendars": [
                {"calendarId": "g:mom", "name": "Mom", "color": "#B39DFF", "missing": false, "countText": "16 games"},
                {"calendarId": "g:dad", "name": "Dad work", "color": "#FF6A00", "missing": false, "countText": "16 games"}
              ],
              "spareCalendars": [{"calendarId": "g:gran", "name": "Gran", "color": null}],
              "canAddCalendar": true,
              "addCalendarLabel": "＋ Add to another calendar",
              "calendarsNote": "These are the calendars the team's games are on.",
              "caps": $caps,
              "schedule": {"keepUpToDateLabel": "Keep up to date", "keepUpToDate": true,
                           "statusText": "From MaxPreps · checked daily", "checkNowLabel": "Check now",
                           "gameLengthLabel": "Game length", "arriveEarlyLabel": "Arrive early",
                           "gameLength": "2 hours", "arriveEarly": "45 min"},
              "removeAll": {"offered": ${gamesKnown && removeAllOffered}, "label": "Remove games from all calendars",
                            "note": "The team stays. Updates stop, so nothing comes back."},
              "deleteTeam": {"label": "Delete team and its games", "note": "Games typed in by hand stay."},
              "colors": {"main": "#005A9C", "second": null},
              "prompts": {
                "removeCalendar": {
                  "g:dad": {"confirm": {"title": "Take Osceola's 16 games off Dad work?", "message": "m",
                                        "confirmText": "Remove from Dad work", "cancelText": "Cancel",
                                        "destructive": true},
                            "progressTitle": "Removing from Dad work"},
                  "g:mom": {"confirm": {"title": "Take Osceola's 16 games off Mom?", "message": "m",
                                        "confirmText": "Remove from Mom", "cancelText": "Cancel",
                                        "destructive": true},
                            "progressTitle": "Removing from Mom"}
                },
                "addCalendar": {"chooseTitle": "Add these games to",
                                "progressTitle": {"g:gran": "Adding to Gran"}},
                "removeAll": {"confirm": {"title": "Remove Osceola's 16 imported games?", "message": "m",
                                          "confirmText": "Remove them", "cancelText": "Cancel",
                                          "destructive": true},
                              "progressTitle": "Removing Osceola's games", "resultTitle": "Osceola's games"},
                "deleteTeam": {"confirm": {"title": "Delete team and its games?", "message": "n",
                                           "confirmText": "Delete", "cancelText": "Cancel",
                                           "destructive": true}}
              }
            }
            """.trimIndent()
        )
    )!!

    /** Everything wired — what the screen looks like once unit 4 has landed. */
    private val all = setOf(
        SportsYouthTeamPageSchema.CONTROL_REMOVE_CALENDAR,
        SportsYouthTeamPageSchema.CONTROL_ADD_CALENDAR,
        SportsYouthTeamPageSchema.CONTROL_TOGGLE_UPDATES,
        SportsYouthTeamPageSchema.CONTROL_REMOVE_ALL,
        SportsYouthTeamPageSchema.CONTROL_DELETE_TEAM
    )

    private fun calRow(id: String, allows: Set<String> = all): SchemaItem =
        SportsYouthTeamPageSchema.teamPageSections(page(), allows)
            .first { it.header == SportsYouthTeamPageSchema.Chrome.CALENDARS_HEADER }
            .items.first { it.id == "youth_team_cal_$id" }

    /**
     * 🔴 THE LEG THIS FILE EXISTS FOR. Each calendar row must wear ITS OWN calendar's sentence. A positional
     * read pairs Mom's row with Dad work's confirm, and nothing in either repo's gates can see it.
     */
    @Test
    fun `each calendar row carries its OWN words, found by id`() {
        val mom = calRow("g:mom") as SchemaItem.Navigation
        val dad = calRow("g:dad") as SchemaItem.Navigation
        assertEquals("Mom", mom.label)
        assertEquals("Remove from Mom", mom.sublabel)
        assertEquals("Dad work", dad.label)
        assertEquals("Remove from Dad work", dad.sublabel)
        // And each navigates to its own id, so the tap cannot land on the other calendar either.
        assertEquals(SportsYouthTeamPageSchema.NAV_REMOVE_CALENDAR_PREFIX + "g:mom", mom.navigateTo)
        assertEquals(SportsYouthTeamPageSchema.NAV_REMOVE_CALENDAR_PREFIX + "g:dad", dad.navigateTo)
    }

    /**
     * 🔴 `removeFor` returning null means DO NOT ASK AND DO NOT ACT. The row stays — hiding it would
     * under-report where a household's games are — but it is not tappable, because there is no sentence to ask
     * with and Kotlin will not write one.
     */
    @Test
    fun `a calendar with no words is shown but not tappable`() {
        // The same payload with ONE calendar's prompt entry removed: that row must degrade, not disappear,
        // and must not take the section or the other row down with it.
        val trimmed = JSONObject(FIXTURE)
        trimmed.getJSONObject("prompts").getJSONObject("removeCalendar").remove("g:mom")

        val section = SportsYouthTeamPageSchema.teamPageSections(YouthTeamPage.parse(trimmed)!!, all)
            .first { it.header == SportsYouthTeamPageSchema.Chrome.CALENDARS_HEADER }

        val mom = section.items.first { it.id == "youth_team_cal_g:mom" }
        assertTrue("no sentence to ask with means no destructive tap", mom is SchemaItem.Info)
        assertEquals("the calendar and its count are still reported", "Mom", mom.label)
        assertEquals("16 games", (mom as SchemaItem.Info).staticValue)
        assertTrue(
            "the other calendar still works — one row degrades, not the section",
            section.items.first { it.id == "youth_team_cal_g:dad" } is SchemaItem.Navigation
        )
    }

    /**
     * The capability gate, to the phone's exact `!== false`: false hides the control, and an ABSENT key draws
     * it. The bridge does not re-check this, so a drawn-anyway Remove would have reached the service and
     * failed there rather than refusing.
     */
    @Test
    fun `caps false makes the rows read-only, and an absent cap still draws`() {
        val refused = SportsYouthTeamPageSchema.teamPageSections(
            page(caps = """{"removeFromCalendar": false}"""), all
        ).first { it.header == SportsYouthTeamPageSchema.Chrome.CALENDARS_HEADER }
        assertTrue(refused.items.first { it.id == "youth_team_cal_g:mom" } is SchemaItem.Info)
        assertTrue(refused.items.first { it.id == "youth_team_cal_g:dad" } is SchemaItem.Info)

        val absent = SportsYouthTeamPageSchema.teamPageSections(page(caps = "{}"), all)
            .first { it.header == SportsYouthTeamPageSchema.Chrome.CALENDARS_HEADER }
        assertTrue("absent is not false — the phone draws it too",
            absent.items.first { it.id == "youth_team_cal_g:mom" } is SchemaItem.Navigation)
    }

    /**
     * 🔴 THE DEAD-CONTROL GATE, AND IT IS THE DEFAULT. Until unit 4 wires the dispatch, nothing destructive
     * and nothing that acts may be drawn — board A1 forbids a control that cannot act.
     */
    @Test
    fun `with nothing wired the page is read-only — no destructive rows at all`() {
        val sections = SportsYouthTeamPageSchema.teamPageSections(page(), emptySet())
        val items = sections.flatMap { it.items }
        assertTrue("no Action rows", items.none { it is SchemaItem.Action })
        assertTrue("no switch", items.none { it is SchemaItem.Toggle })
        assertTrue("no add row", items.none { it.id == "youth_team_add_calendar" })
        assertTrue("no tappable calendar", items.none { it.id.startsWith("youth_team_cal_") && it is SchemaItem.Navigation })
        // The Schedule state is still REPORTED, as the phone's `mutations: false` branch does.
        val source = items.first { it.id == "youth_team_source" }
        assertTrue(source is SchemaItem.Info)
        assertEquals("Keep up to date", source.label)
        assertEquals(SportsYouthTeamPageSchema.Chrome.ON, (source as SchemaItem.Info).staticValue)
        // The Games row is navigation to a READ-ONLY screen, so it is not gated and stays.
        assertTrue(items.any { it.id == "youth_team_games_all" })
    }

    /**
     * 🔴 `gamesKnown: false` IS NOT ZERO GAMES — it is *we could not ask*.
     *
     * ⚠️ THE FIXTURE FOR THIS LEG IS [UNKNOWN_GAMES], not `page(gamesKnown = false)`, and the difference is
     * the point. JS empties EVERY games-derived field on such a page (`team-page-view.js`: `gamesRow`,
     * `stats`, `next`, `allGamesLabel`, `calendars`, `spareCalendars` all go null/empty and `canAddCalendar`
     * goes false). A fixture that left them populated would be asserting a state JS cannot produce, and the
     * leg would then be measuring Kotlin's belt-and-braces `gamesKnown` guard instead of the honest claim —
     * that a renderer handed nothing draws nothing. That is the s15 trap-520c mistake, one layer up.
     */
    @Test
    fun `games unknown draws no games and no calendars, but delete still stands`() {
        val sections = SportsYouthTeamPageSchema.teamPageSections(
            YouthTeamPage.parse(JSONObject(UNKNOWN_GAMES))!!, all
        )
        assertTrue("no Games row", sections.flatMap { it.items }.none { it.id == "youth_team_games_all" })
        assertTrue(sections.none { it.header == SportsYouthTeamPageSchema.Chrome.CALENDARS_HEADER })
        val labels = sections.flatMap { it.items }.map { it.label }
        assertFalse("no invented zero anywhere", labels.any { it.contains("0 ") })
        assertTrue("delete never needed the count", labels.contains("Delete team and its games"))
        // Remove-all is NOT offered on such a page — its confirm names a count there is no honest number for.
        assertFalse(labels.contains("Remove games from all calendars"))
    }

    /** The destructive rows are JS's label and JS's note, verbatim. Kotlin supplies only the flag. */
    @Test
    fun `the destructive sections are worded entirely by JS`() {
        val sections = SportsYouthTeamPageSchema.teamPageSections(page(), all)
        val removeAll = sections.first { s -> s.items.any { it.id == "youth_team_remove_all" } }
        val action = removeAll.items.single() as SchemaItem.Action
        assertEquals("Remove games from all calendars", action.label)
        assertTrue(action.destructive)
        assertEquals("The team stays. Updates stop, so nothing comes back.", removeAll.footer)

        val delete = sections.first { s -> s.items.any { it.id == "youth_team_delete" } }
        assertEquals("Delete team and its games", (delete.items.single() as SchemaItem.Action).label)
        assertEquals("Games typed in by hand stay.", delete.footer)
    }

    /** JS decides whether remove-all is offered; a wired handler does not override that. */
    @Test
    fun `remove-all is absent when JS did not offer it, even with the handler wired`() {
        val sections = SportsYouthTeamPageSchema.teamPageSections(page(removeAllOffered = false), all)
        assertTrue(sections.none { s -> s.items.any { it.id == "youth_team_remove_all" } })
        assertTrue("delete is a different gate", sections.any { s -> s.items.any { it.id == "youth_team_delete" } })
    }

    /** The Games row is JS's own "See all …" label with JS's summary beside it. */
    /**
     * The Games row's DATA is both of JS's strings; only its noun is Kotlin's.
     *
     * ⚠️ The leg also pins what it must NOT say: `allGamesLabel` ("See all 16 games") is the phone's button
     * and, on Android, nothing (team-page-view.js:62). Unit 2's first draft used it as this label, putting
     * the phone's button text where A1's count belongs and hiding the row's whole content.
     */
    @Test
    fun `the games row shows JS's count and next game, never the phone's button text`() {
        val row = SportsYouthTeamPageSchema.teamPageSections(page(), all)
            .flatMap { it.items }.first { it.id == "youth_team_games_all" } as SchemaItem.Navigation
        assertEquals(SportsYouthTeamPageSchema.Chrome.GAMES_LABEL, row.label)
        assertEquals("16 · 9 to play", row.displayValue)
        assertEquals("Next: Sep 12 · @ Dunedin · Fri 6:00 PM", row.sublabel)
        assertEquals(SportsYouthTeamPageSchema.NAV_GAMES, row.navigateTo)
        assertFalse("allGamesLabel is phone-only", row.label.contains("See all"))
    }

    /**
     * 🔴 THE CHROME BOTH SURFACES SHARE COMES FROM THE PAYLOAD. These four were Kotlin literals until
     * `lint:discovery` flagged this file on 11-17; eliminating the mirror was the standing-rule-1 answer, so
     * a regression to a Kotlin literal must red here.
     */
    @Test
    fun `the shared chrome is drawn from the payload, not authored in Kotlin`() {
        val cals = SportsYouthTeamPageSchema.teamPageSections(page(), all)
            .first { it.header == SportsYouthTeamPageSchema.Chrome.CALENDARS_HEADER }
        assertEquals("These are the calendars the team's games are on.", cals.footer)
        assertEquals("＋ Add to another calendar", cals.items.first { it.id == "youth_team_add_calendar" }.label)

        val extras = SportsYouthTeamPageSchema.teamPageSections(
            page(),
            all + setOf(SportsYouthTeamPageSchema.CONTROL_GAME_LENGTH, SportsYouthTeamPageSchema.CONTROL_ARRIVE_EARLY)
        ).first { it.header == SportsYouthTeamPageSchema.Chrome.SCHEDULE_HEADER }
        assertEquals("Game length", extras.items.first { it.id == "youth_team_game_length" }.label)
        assertEquals("Arrive early", extras.items.first { it.id == "youth_team_arrive_early" }.label)

        // The control: with those labels absent from the payload, Kotlin supplies NOTHING in their place.
        val bare = JSONObject(FIXTURE).also { it.remove("addCalendarLabel"); it.remove("calendarsNote") }
        val bareCals = SportsYouthTeamPageSchema.teamPageSections(YouthTeamPage.parse(bare)!!, all)
            .first { it.header == SportsYouthTeamPageSchema.Chrome.CALENDARS_HEADER }
        assertNull("no footer invented", bareCals.footer)
        assertEquals("", bareCals.items.first { it.id == "youth_team_add_calendar" }.label)
    }

    /**
     * A2: headers verbatim (row 272), and every field of every game shown without composing one. An empty
     * section is dropped — a header naming a count with nothing beneath it reads as a load failure.
     */
    @Test
    fun `the games screen draws JS's headers and all three fields of each game`() {
        val screen = SportsYouthTeamPageSchema.createGamesScreen(page())
        assertEquals(listOf("Coming up · 9"), screen.sections.map { it.header })
        val items = screen.sections.single().items.map { it as SchemaItem.Info }
        // Two rows per game: the game + its date, then its time and place.
        assertEquals(4, items.size)
        assertEquals("@ Dunedin", items[0].label)
        assertEquals("Sep 12", items[0].staticValue)
        assertEquals("Fri 6:00 PM · Dunedin HS", items[1].label)
        assertNull("a plain text line, not a label/value row", items[1].staticValue)
        assertEquals("vs Largo", items[2].label)
        assertEquals("Sep 19", items[2].staticValue)
        assertEquals("Fri 7:00 PM", items[3].label)
        // Nothing composed: no row's text is two payload fields glued together.
        assertTrue(items.none { it.label.contains("Sep 12") && it.label.contains("Dunedin") })
    }

    /** A sub-screen: Done goes back to the team, it does not close Settings (John, 2026-10-23). */
    @Test
    fun `the games screen is a sub-screen`() {
        assertEquals(
            com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema.DONE_BACK,
            SportsYouthTeamPageSchema.createGamesScreen(page()).doneButtonAction
        )
    }

    /**
     * An unreadable page draws NOTHING rather than a half-page of rows a household could act on — the
     * [YouthTeamPage.parse] null rule carried through to the renderer.
     */
    @Test
    fun `a page that could not be read draws no sections and an empty screen`() {
        assertEquals(emptyList<Any>(), SportsYouthTeamPageSchema.teamPageSections(null, all))
        assertEquals(emptyList<Any>(), SportsYouthTeamPageSchema.createGamesScreen(null).sections)
    }

    /** The row ids are unique — a duplicate would make a RecyclerView reuse one row's state for another. */
    @Test
    fun `every row id on the page and the games screen is unique`() {
        val ids = SportsYouthTeamPageSchema.teamPageSections(page(), all).flatMap { it.items }.map { it.id } +
            SportsYouthTeamPageSchema.createGamesScreen(page()).sections.flatMap { it.items }.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
    }

    private companion object {
        /**
         * A `gamesKnown: false` page EXACTLY as JS emits one: every games-derived field emptied. Written out
         * rather than derived from [page] so that it cannot drift back into the impossible state where a
         * count survives on a page that has no counts.
         */
        val UNKNOWN_GAMES: String = """
            {
              "name": "Osceola", "sub": "Warriors · Soccer", "gamesKnown": false,
              "gamesRow": null, "allGamesLabel": "", "sections": [],
              "calendars": [], "spareCalendars": [], "canAddCalendar": false,
              "addCalendarLabel": "＋ Add to another calendar",
              "calendarsNote": "These are the calendars the team's games are on.",
              "caps": {"removeFromCalendar": true},
              "removeAll": {"offered": false, "label": "Remove games from all calendars", "note": "n"},
              "deleteTeam": {"label": "Delete team and its games", "note": "Games typed in by hand stay."},
              "colors": {"main": null, "second": null}, "prompts": null
            }
        """.trimIndent()

        /**
         * A payload of the same shape as [page]'s, kept as a STRING so a leg can remove one key from it and
         * watch a single row degrade. Trimmed to the calendars and their prompts, which is all it is used for.
         */
        val FIXTURE: String = """
            {
              "name": "Osceola", "sub": "s", "gamesKnown": true,
              "gamesRow": {"value": "16 · 9 to play", "sub": "Next: Sep 12 · @ Dunedin · Fri 6:00 PM"}, "allGamesLabel": "See all 16 games",
              "sections": [], "spareCalendars": [], "canAddCalendar": true,
              "addCalendarLabel": "＋ Add to another calendar",
              "calendarsNote": "These are the calendars the team's games are on.",
              "caps": {"removeFromCalendar": true},
              "calendars": [
                {"calendarId": "g:mom", "name": "Mom", "color": "#B39DFF", "missing": false, "countText": "16 games"},
                {"calendarId": "g:dad", "name": "Dad work", "color": "#FF6A00", "missing": false, "countText": "16 games"}
              ],
              "removeAll": {"offered": true, "label": "Remove games from all calendars", "note": "n"},
              "deleteTeam": {"label": "Delete team and its games", "note": "d"},
              "colors": {"main": null, "second": null},
              "prompts": {
                "removeCalendar": {
                  "g:dad": {"confirm": {"title": "t", "message": "m", "confirmText": "Remove from Dad work",
                                        "cancelText": "Cancel", "destructive": true},
                            "progressTitle": "p"},
                  "g:mom": {"confirm": {"title": "t", "message": "m", "confirmText": "Remove from Mom",
                                        "cancelText": "Cancel", "destructive": true},
                            "progressTitle": "p"}
                }
              }
            }
        """.trimIndent()
    }

    /**
     * One game's row JSON, so a scored row can be built without the full [page] fixture.
     * `sub` and `resultText` are the two variables these legs turn on; everything else is constant.
     */
    private fun scoredPage(sub: String, resultText: String?): YouthTeamPage {
        val row = JSONObject()
            .put("dateText", "Oct 2").put("title", "@ Plant").put("sub", sub).put("side", "away")
        if (resultText != null) row.put("resultText", resultText)
        val json = JSONObject(
            """
            {
              "name": "Osceola", "sub": "Warriors", "gamesKnown": true,
              "gamesRow": {"value": "1 · 0 to play", "sub": ""}, "allGamesLabel": "See all 1 game",
              "sections": [{"key": "played", "header": "Played · 1", "played": true, "rows": []}],
              "calendars": [], "spareCalendars": [], "canAddCalendar": false, "addCalendarLabel": "",
              "calendarsNote": "", "caps": {}, "prompts": {}
            }
            """
        )
        json.getJSONArray("sections").getJSONObject(0).put("rows", org.json.JSONArray().put(row))
        return YouthTeamPage.parse(json)!!
    }

    /**
     * A PLAYED GAME'S FINAL RIDES THE SUB ROW'S VALUE SLOT (John 11-19).
     *
     * 🔴 The leg above (`all three fields`) asserts `items[1].staticValue` is NULL, which is what this row
     * looked like before a final existed — so that leg is this one's control and the two must disagree only on
     * the presence of `resultText`. Four fields in two rows: title+date, then time/place+final.
     */
    @Test
    fun `a played game's final is drawn in the sub row's value slot, not composed into its text`() {
        val items = SportsYouthTeamPageSchema.createGamesScreen(scoredPage("Fri 6:00 PM · Plant HS", "L 3-7"))
            .sections.single().items.map { it as SchemaItem.Info }
        assertEquals("still two rows — the final takes a slot, not a row", 2, items.size)
        assertEquals("@ Plant", items[0].label)
        assertEquals("Oct 2", items[0].staticValue)
        assertEquals("Fri 6:00 PM · Plant HS", items[1].label)
        assertEquals("drawn verbatim from JS", "L 3-7", items[1].staticValue)
        // Nothing composed: the final is never glued into the line's text.
        assertTrue(items.none { it.label.contains("L 3-7") })
    }

    /** The CONTROL: the same row without a final leaves the value slot empty, as it always did. */
    @Test
    fun `the same row with no final draws a plain sub line`() {
        val items = SportsYouthTeamPageSchema.createGamesScreen(scoredPage("Fri 6:00 PM · Plant HS", null))
            .sections.single().items.map { it as SchemaItem.Info }
        assertEquals(2, items.size)
        assertNull("a plain text line, exactly as before resultText existed", items[1].staticValue)
    }

    /**
     * THE FALLBACK ARM, WHICH NEEDS A LEG THAT ACTUALLY FIRES.
     *
     * ⚠️ `sub` is `when · location`, so an empty one is the undated-and-placeless game — rare, which is
     * precisely why this arm would otherwise ship unexercised. Without it the final would have to ride an Info
     * row with a blank label, which draws as an empty line with a number floating at its right edge.
     */
    @Test
    fun `with no sub line the final becomes its own row rather than riding an empty one`() {
        val items = SportsYouthTeamPageSchema.createGamesScreen(scoredPage("", "W 4-1"))
            .sections.single().items.map { it as SchemaItem.Info }
        assertEquals(2, items.size)
        assertEquals("@ Plant", items[0].label)
        assertEquals("the final is the row's own TEXT here, not a value beside a blank", "W 4-1", items[1].label)
        assertNull(items[1].staticValue)
        assertTrue("no row is drawn with an empty label", items.none { it.label.isEmpty() })
    }

    /** And with neither, the second row is omitted entirely — the behaviour that predates this change. */
    @Test
    fun `no sub and no final draws one row for the game`() {
        val items = SportsYouthTeamPageSchema.createGamesScreen(scoredPage("", null)).sections.single().items
        assertEquals("one row, not a blank second one", 1, items.size)
    }

}
