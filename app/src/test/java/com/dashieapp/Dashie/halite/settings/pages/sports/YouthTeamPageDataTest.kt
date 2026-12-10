package com.dashieapp.Dashie.halite.settings.pages.sports

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The youth TEAM PAGE payload's parse (phase 3; the JS half is `dashieapp_staging` `29ea5cc18`, contract row 274).
 *
 * 🔴 THIS SUITE EXISTS FOR ONE LEG ABOVE ALL: the per-calendar dialog words are keyed BY `calendarId`, and a
 * POSITIONAL read of them would put the wrong calendar's name in a destructive confirm. No gate in either repo can
 * see that mistake — `lint:bridge-members` is name-only and runs Kotlin→JS — so this is the only instrument that
 * can. Row 274 names the obligation; these legs discharge it.
 *
 * ⚠️ The by-id legs were shown to FAIL against a positional parse by injection, not assumed to. A parse test
 * written after a correct implementation tends to assert the shape it already sees, which is exactly how a
 * positional side slips through a test meant to catch it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouthTeamPageDataTest {

    /**
     * 🔴 THE PROMPTS ARE DELIBERATELY IN THE OPPOSITE ORDER FROM `calendars`.
     *
     * `calendars` is [Mom, Dad work]; `prompts.removeCalendar` is keyed {Dad work, Mom}. A correct by-id read is
     * indifferent to that. A positional read — `prompts[i]` against `calendars[i]` — pairs Mom's row with Dad
     * work's sentence, and a household is asked to approve removing games from a calendar they did not tap.
     * This asymmetry is the whole instrument; a fixture whose two lists agree in order cannot detect the bug.
     */
    private fun pageJson(
        gamesKnown: Boolean = true,
        removeAllOffered: Boolean = true,
        includePrompts: Boolean = true
    ): JSONObject = JSONObject(
        """
        {
          "name": "Osceola",
          "sub": "Warriors · Soccer · Mary plays",
          "gamesKnown": $gamesKnown,
          "stats": [{"n": "16", "label": "games"}, {"n": "9", "label": "still to play"}],
          "gamesRow": {"value": "16 · 9 to play", "sub": "Next: Sep 12 · @ Dunedin · Fri 6:00 PM"},
          "allGamesLabel": "See all 16 games",
          "sections": [
            {"key": "upcoming", "header": "Coming up · 9", "played": false,
             "rows": [{"dateText": "Sep 12", "title": "@ Dunedin", "sub": "Fri 6:00 PM · Dunedin HS",
                        "side": "away"}]},
            {"key": "played", "header": "Played · 7", "played": true, "rows": []}
          ],
          "calendars": [
            {"calendarId": "g:mom", "name": "Mom", "color": "#B39DFF", "missing": false, "countText": "16 games"},
            {"calendarId": "g:dad", "name": "Dad work", "color": "#FF6A00", "missing": false, "countText": "16 games"}
          ],
          "spareCalendars": [{"calendarId": "g:gran", "name": "Gran", "color": null}],
          "canAddCalendar": true,
          "addCalendarLabel": "＋ Add to another calendar",
          "calendarsNote": "These are the calendars the team's games are on.",
          "caps": {"removeFromCalendar": true},
          "schedule": {"keepUpToDateLabel": "Keep up to date", "keepUpToDate": true,
                       "statusText": "From MaxPreps · checked daily", "checkNowLabel": "Check now",
                       "gameLengthLabel": "Game length", "arriveEarlyLabel": "Arrive early",
                       "gameLength": "2 hours", "arriveEarly": "45 min"},
          "removeAll": {"offered": $removeAllOffered, "label": "Remove games from all calendars",
                        "note": "The team stays. Updates stop, so nothing comes back."},
          "deleteTeam": {"label": "Delete team and its games", "note": "Games typed in by hand stay."},
          "colors": {"main": "#005A9C", "second": null},
          ${if (includePrompts) PROMPTS else "\"prompts\": null"}
        }
        """.trimIndent()
    )

    @Test
    fun `the per-calendar confirm is found BY ID, not by position`() {
        val page = YouthTeamPage.parse(pageJson())!!
        // The rows are in the payload's order...
        assertEquals(listOf("g:mom", "g:dad"), page.calendars.map { it.calendarId })

        // ...and each row's OWN sentence names its OWN calendar, whatever order the prompts arrived in.
        val mom = page.prompts.removeFor("g:mom")!!
        val dad = page.prompts.removeFor("g:dad")!!
        assertTrue(mom.confirm.title, mom.confirm.title.contains("Mom"))
        assertFalse("Mom's confirm names Dad work — the lists got crossed", mom.confirm.title.contains("Dad work"))
        assertTrue(dad.confirm.title, dad.confirm.title.contains("Dad work"))
        assertEquals("Removing from Mom", mom.progressTitle)
        assertEquals("Removing from Dad work", dad.progressTitle)
        assertEquals("Remove from Dad work", dad.confirm.confirmText)
    }

    @Test
    fun `walking the rows pairs every row with its own words — the loop a screen actually writes`() {
        // This is the real drawing loop: for each row, fetch by its id. A positional implementation passes the
        // leg above only by luck of ordering; it cannot pass this one, because the pairing is asserted per row.
        val page = YouthTeamPage.parse(pageJson())!!
        for (row in page.calendars) {
            val words = page.prompts.removeFor(row.calendarId)
            assertNotNull("no confirm for a row the page draws: ${row.calendarId}", words)
            assertTrue(
                "row ${row.name} got the sentence '${words!!.confirm.title}'",
                words.confirm.title.contains(row.name)
            )
            assertTrue(words.confirm.title.contains(row.countText))
        }
    }

    @Test
    fun `the add progress line is keyed by id too, and only the spares have one`() {
        val page = YouthTeamPage.parse(pageJson())!!
        assertEquals("Add these games to", page.prompts.addCalendar!!.chooseTitle)
        assertEquals("Adding to Gran", page.prompts.addProgressFor("g:gran"))
        // The calendars the games are already on are not choices, so they get no line.
        assertNull(page.prompts.addProgressFor("g:mom"))
    }

    @Test
    fun `an unknown calendar id yields no words — do not ask, and do not act`() {
        val page = YouthTeamPage.parse(pageJson())!!
        assertNull(page.prompts.removeFor("g:never-heard-of-it"))
        assertNull(page.prompts.removeFor(""))
    }

    @Test
    fun `a page with no prompts asks nothing rather than inventing a sentence`() {
        val page = YouthTeamPage.parse(pageJson(includePrompts = false))!!
        assertEquals(emptyMap<String, CalendarPrompt>(), page.prompts.removeCalendar)
        assertNull(page.prompts.addCalendar)
        assertNull(page.prompts.removeAll)
        assertNull(page.prompts.deleteTeam)
        // The rows still parse — the page is drawable, just not actionable.
        assertEquals(2, page.calendars.size)
    }

    @Test
    fun `remove-all FAILS CLOSED — absent or false offered is not offered`() {
        assertFalse(YouthTeamPage.parse(pageJson(removeAllOffered = false))!!.removeAll.offered)
        // The key missing entirely: my first parse read this as OFFERED, which would have drawn the control that
        // wipes every game of a child's team from every calendar.
        val noKey = pageJson().also { it.put("removeAll", JSONObject("""{"label": "x", "note": "y"}""")) }
        assertFalse("a missing `offered` must never mean yes", YouthTeamPage.parse(noKey)!!.removeAll.offered)
        val nothing = pageJson().also { it.remove("removeAll") }
        assertFalse(YouthTeamPage.parse(nothing)!!.removeAll.offered)
    }

    @Test
    fun `delete-team stays offered even when the games are unknown — it never needed the count`() {
        // 🔴 THE FIXTURE SENDS BOTH FIELDS AS JS WOULD, and my first version did not — it set
        // `gamesKnown: false` while leaving `removeAll.offered: true`, a state JS cannot produce
        // (`team-page-view.js` computes `offered = gamesKnown === true && removeAllOffered(...)`). The leg then
        // asserted `removeAll.offered == false` and FAILED — correctly, because this parse reports what JS sent
        // instead of re-deriving the gate from `gamesKnown`.
        //
        // 🔑 That failure was worth more than the leg: fixing it by making the parse read `gamesKnown` would have
        // put a GATING RULE in Kotlin, which is the one thing this whole boundary forbids. Two surfaces would then
        // each decide when a destructive control is offered, and they would eventually disagree. The parse is
        // right; the fixture was lying.
        val page = YouthTeamPage.parse(pageJson(gamesKnown = false, removeAllOffered = false))!!
        assertTrue(page.deleteTeam.offered)
        assertEquals("Delete team and its games", page.deleteTeam.label)
        // ...while remove-all, whose confirm names a count, is not offered on the same page.
        assertFalse(page.removeAll.offered)
    }

    @Test
    fun `the parse REPORTS what JS sent and never re-derives a gate from gamesKnown`() {
        // The impossible-in-practice combination, asserted on purpose: if JS ever did send it, Kotlin must pass it
        // through rather than quietly "correct" it. A Kotlin side that second-guesses the payload is a second
        // decision-maker, and the two would drift. JS owns the rule; this file owns the drawing.
        val page = YouthTeamPage.parse(pageJson(gamesKnown = false, removeAllOffered = true))!!
        assertFalse(page.gamesKnown)
        assertTrue("the parse must not infer `offered` from `gamesKnown`", page.removeAll.offered)
    }

    @Test
    fun `gamesKnown false is NOT zero games — no count is substituted anywhere`() {
        // JS has already emptied the games-derived fields; the parse must not fill any of them back in.
        val json = pageJson(gamesKnown = false).also {
            it.put("stats", org.json.JSONArray())
            it.remove("gamesRow")
            it.put("allGamesLabel", "")
            it.put("sections", org.json.JSONArray())
        }
        val page = YouthTeamPage.parse(json)!!
        assertFalse(page.gamesKnown)
        assertEquals(emptyList<TeamStat>(), page.stats)
        assertNull("a null gamesRow must stay null, never become \"0 to play\"", page.gamesRow)
        assertEquals("", page.allGamesLabel)
        assertEquals(emptyList<TeamGameSection>(), page.sections)
        assertEquals("Osceola", page.name)
    }

    @Test
    fun `the section header is taken verbatim`() {
        val page = YouthTeamPage.parse(pageJson())!!
        assertEquals(listOf("Coming up · 9", "Played · 7"), page.sections.map { it.header })
        assertTrue(page.sections[1].played)
        assertFalse(page.sections[0].played)
    }

    /**
     * 🔴 `gamesRow` IS AN OBJECT, and this parsed it as a single String. `as? String` on a JSONObject yields
     * null, so A1's Games row would have drawn its label and nothing else — no count and no next game, which
     * is the row's entire content. Sixth of the six shape bugs, and the fixture had it as a string too.
     */
    @Test
    fun `the games row carries BOTH of JS's strings`() {
        val row = YouthTeamPage.parse(pageJson())!!.gamesRow!!
        assertEquals("16 · 9 to play", row.value)
        assertEquals("Next: Sep 12 · @ Dunedin · Fri 6:00 PM", row.sub)

        // The control: parsed as a String again, this reads as null and the row vanishes.
        val asString = pageJson().also { it.put("gamesRow", "16 · 9 to play") }
        assertNull("a bare string is not this shape and must not half-parse", YouthTeamPage.parse(asString)!!.gamesRow)
    }

    /** The chrome both surfaces share travels in the payload, so neither side types it (lint:discovery, 11-17). */
    @Test
    fun `the shared chrome labels are carried, not authored`() {
        val page = YouthTeamPage.parse(pageJson())!!
        assertEquals("＋ Add to another calendar", page.addCalendarLabel)
        assertEquals("These are the calendars the team's games are on.", page.calendarsNote)
        assertEquals("Game length", page.schedule!!.gameLengthLabel)
        assertEquals("Arrive early", page.schedule!!.arriveEarlyLabel)
    }

    /**
     * 🔴 A game row is `previewRow`'s shape — `{mon, day, title, sub, side}` (found-screen.js:41) — and this
     * type read `detail` with no `mon`/`day` at all. The date is the one thing a schedule screen exists to
     * show, and it would have been absent on every row, with an empty second line beside it.
     *
     * ⚠️ Same cause as the `keepUpToDate` bug: the fixture invented `detail`, so it agreed with the parse and
     * the suite was green about a field JS has never sent. Hand-written fixtures restate the author's belief.
     *
     * The `side` assertion pins the DOMAIN, not just the plumbing: it is a key (`"away"`), never a label.
     */
    @Test
    fun `a game row carries previewRow's real fields, date included`() {
        val row = YouthTeamPage.parse(pageJson())!!.sections[0].rows.single()
        assertEquals("Sep 12", row.dateText)
        assertEquals("@ Dunedin", row.title)
        assertEquals("Fri 6:00 PM · Dunedin HS", row.sub)
        assertEquals("a key, not a label", "away", row.side)

        // The control: a row carrying ONLY the old invented key must leave `sub` empty, never fall back to it.
        val legacy = pageJson().also {
            it.getJSONArray("sections").getJSONObject(0).put(
                "rows", org.json.JSONArray("""[{"title": "@ Dunedin", "detail": "Fri 6:00 PM"}]""")
            )
        }
        val legacyRow = YouthTeamPage.parse(legacy)!!.sections[0].rows.single()
        assertEquals("reading `detail` again would fill this", "", legacyRow.sub)
        assertEquals("a row with no date carries no date, and no placeholder", "", legacyRow.dateText)
        assertNull("an unsplittable title has no side, and no default", legacyRow.side)
    }

    @Test
    fun `a calendar row with no id is dropped rather than drawn unactionable`() {
        val json = pageJson().also {
            it.put(
                "calendars",
                org.json.JSONArray("""[{"name": "No id", "countText": "3 games"}, {"calendarId": "g:ok", "name": "Ok", "countText": "1 game"}]""")
            )
        }
        val page = YouthTeamPage.parse(json)!!
        assertEquals(listOf("g:ok"), page.calendars.map { it.calendarId })
    }

    @Test
    fun `a muted row is still a row, and still carries its count`() {
        val json = pageJson().also {
            it.put(
                "calendars",
                org.json.JSONArray("""[{"calendarId": "g:gone", "name": "A calendar you no longer have", "missing": true, "countText": "4 games"}]""")
            )
        }
        val row = YouthTeamPage.parse(json)!!.calendars.single()
        assertTrue(row.missing)
        assertEquals("4 games", row.countText)
    }

    @Test
    fun `junk is null rather than a half-parsed page`() {
        assertNull(YouthTeamPage.parse(null))
        assertNull(YouthTeamPage.parse(JSONObject("{}")))
        assertNull("no name means we cannot title the screen", YouthTeamPage.parse(JSONObject("""{"sub": "x"}""")))
    }

    @Test
    fun `game length and arrive early stay absent when nobody chose them`() {
        val json = pageJson().also {
            it.put("schedule", JSONObject("""{"keepUpToDateLabel": "Keep up to date", "keepUpToDate": false}"""))
        }
        val s = YouthTeamPage.parse(json)!!.schedule!!
        assertNull(s.gameLength)
        assertNull(s.arriveEarly)
        assertFalse(s.keepUpToDate)
        // And a team with no schedule link has no section at all — absent, never disabled.
        assertNull(YouthTeamPage.parse(pageJson().also { it.remove("schedule") })!!.schedule)
    }

    /**
     * 🔴 THE REGRESSION LEG FOR THE KEY THE PARSE INVENTED, AND THE REASON THIS FILE NEEDED ONE.
     *
     * The parse read `checkUpdates`; `scheduleBlock` (team-page-view.js:217) has only ever sent `keepUpToDate`.
     * ⚠️ **The suite did not catch it because MY OWN FIXTURE carried the same invented key.** The parse and the
     * fixture were written from one wrong memory of the payload, so they agreed with each other and both were
     * wrong about JS — a hand-written fixture is a RESTATEMENT of the author's belief, never evidence of the
     * wire format. (The identical mistake, with the identical cause, is recorded in team-page-view.js's own
     * `cardSub` comment about `sportLabel`: *"every test passed because MY OWN FIXTURE invented the field"*.)
     *
     * A wrong key reads as a FALSE boolean, so nothing throws and nothing logs: the toggle is simply always Off.
     * This leg pins the real key AND asserts the dead one is not honoured, so restoring the bug reds.
     */
    @Test
    fun `the updates flag comes from keepUpToDate — the legacy checkUpdates key is NOT honoured`() {
        val real = YouthTeamPage.parse(pageJson())!!.schedule!!
        assertTrue("the fixture sends keepUpToDate: true", real.keepUpToDate)
        assertEquals("Keep up to date", real.keepUpToDateLabel)
        assertEquals("Check now", real.checkNowLabel)

        // The positive control: a payload carrying ONLY the old key must read as false, not true.
        val legacyOnly = pageJson().also {
            it.put("schedule", JSONObject("""{"keepUpToDateLabel": "Keep up to date", "checkUpdates": true}"""))
        }
        assertFalse(
            "reading checkUpdates again would make this true",
            YouthTeamPage.parse(legacyOnly)!!.schedule!!.keepUpToDate
        )
    }

    /**
     * Bug 3 of the same family: the parse returned null when `statusText` was empty, so the tablet dropped the
     * WHOLE Schedule section for exactly the teams whose status JS could not word — while the phone still drew
     * it. `scheduleBlock` emits `String(source.statusText ?? '')`, so an empty status is a real payload.
     */
    @Test
    fun `an empty status still draws the section, and only missing WORDS withhold it`() {
        val blankStatus = pageJson().also {
            it.put("schedule", JSONObject("""{"keepUpToDateLabel": "Keep up to date", "statusText": ""}"""))
        }
        val s = YouthTeamPage.parse(blankStatus)!!.schedule
        assertNotNull("an unworded status is not a missing section", s)
        assertEquals("", s!!.statusText)

        // Fail-closed the other way: with no label there are no words for the row, so there is no row to draw.
        val noWords = pageJson().also { it.put("schedule", JSONObject("""{"statusText": "From MaxPreps"}""")) }
        assertNull(YouthTeamPage.parse(noWords)!!.schedule)
    }

    /**
     * 🔴 `caps` was absent from the Kotlin types entirely, and the phone gates its per-calendar **Remove**
     * button on it (`youth-team-page.js:106`). The tablet would have drawn Remove on every row of a team whose
     * source cannot remove from a calendar — and the bridge does not re-check the capability, so the tap would
     * have reached the service and failed there rather than refusing cleanly.
     *
     * The parse REPORTS; it does not gate. Null means the key was absent, which the schema reads as *draw*, to
     * the phone's exact `!== false` semantics.
     */
    @Test
    fun `caps are reported as sent, with absent distinguishable from false`() {
        assertEquals(true, YouthTeamPage.parse(pageJson())!!.caps.removeFromCalendar)

        val refused = pageJson().also { it.put("caps", JSONObject("""{"removeFromCalendar": false}""")) }
        assertEquals(false, YouthTeamPage.parse(refused)!!.caps.removeFromCalendar)

        val absent = pageJson().also { it.remove("caps") }
        assertNull("absent is its own answer, never folded into false", YouthTeamPage.parse(absent)!!.caps.removeFromCalendar)
    }

    private companion object {
        /**
         * 🔴 KEYED {g:dad, g:mom} while `calendars` is [g:mom, g:dad] — see [pageJson]. The reversal is the
         * instrument. Do not "tidy" these into matching order: that is the one edit that makes this suite unable
         * to detect the defect it exists for.
         */
        const val PROMPTS = """
          "prompts": {
            "removeCalendar": {
              "g:dad": {
                "confirm": {"title": "Take Osceola's 16 games off Dad work?",
                            "message": "Its games come off this calendar only. New games from the schedule will stop going here.",
                            "confirmText": "Remove from Dad work", "cancelText": "Cancel", "destructive": true},
                "progressTitle": "Removing from Dad work"
              },
              "g:mom": {
                "confirm": {"title": "Take Osceola's 16 games off Mom?",
                            "message": "Its games come off this calendar only. New games from the schedule will stop going here.",
                            "confirmText": "Remove from Mom", "cancelText": "Cancel", "destructive": true},
                "progressTitle": "Removing from Mom"
              }
            },
            "addCalendar": {"chooseTitle": "Add these games to", "progressTitle": {"g:gran": "Adding to Gran"}},
            "removeAll": {
              "confirm": {"title": "Remove Osceola's 16 imported games?",
                          "message": "They come off every calendar they are on, and updates stop so they won't come back. Games typed in by hand stay. The team stays.",
                          "confirmText": "Remove games from all calendars", "cancelText": "Cancel", "destructive": true},
              "progressTitle": "Removing Osceola's games", "resultTitle": "Osceola's games"
            },
            "deleteTeam": {
              "confirm": {"title": "Delete team and its games?", "message": "Games typed in by hand stay.",
                          "confirmText": "Delete", "cancelText": "Cancel", "destructive": true}
            }
          }
        """
    }

    /**
     * A played game's final (John 11-19: the Osceola scores that were written, stored and never drawn).
     *
     * 🔴 THE CONTROL IS THE POINT. `resultText` is ABSENT from most payloads and from every payload written
     * before 11-19, and absent is the same as "no result" and the same as "JS refused a contradictory score".
     * So a parse that defaulted it to `""` rather than null, or that invented a placeholder, would put a dash
     * or a blank value on the right edge of every UPCOMING game on the screen — the common case, not the rare
     * one. The fixture row above carries no `resultText`; this asserts that reads as null.
     */
    @Test
    fun `a played row carries its pre-joined final, and a row without one carries null`() {
        val scored = pageJson().also {
            it.getJSONArray("sections").getJSONObject(0).put(
                "rows",
                org.json.JSONArray(
                    """[{"dateText": "Oct 2", "title": "@ Plant", "sub": "Fri 6:00 PM", "side": "away",
                          "resultText": "L 3-7"}]"""
                )
            )
        }
        val row = YouthTeamPage.parse(scored)!!.sections[0].rows.single()
        assertEquals("drawn verbatim — Kotlin never composes it", "L 3-7", row.resultText)
        assertEquals("PRESENT: the rest of the row is untouched", "@ Plant", row.title)

        // The control: the suite's own fixture row has no `resultText` at all.
        assertNull("absent must read as null, never an empty string or a placeholder",
            YouthTeamPage.parse(pageJson())!!.sections[0].rows.single().resultText)
    }

    /**
     * ⚠️ An EMPTY `resultText` is null too, which is not pedantry: `takeIf { it.isNotEmpty() }` is the only
     * thing standing between a JS change that sends `""` for an unplayed game and a value slot drawn empty on
     * every upcoming row. The same guard is already on `side` for the same reason.
     */
    @Test
    fun `an empty resultText is null, not an empty value drawn on the row`() {
        val blank = pageJson().also {
            it.getJSONArray("sections").getJSONObject(0).put(
                "rows", org.json.JSONArray("""[{"title": "@ Plant", "sub": "Fri 6:00 PM", "resultText": ""}]""")
            )
        }
        assertNull(YouthTeamPage.parse(blank)!!.sections[0].rows.single().resultText)
    }

}
