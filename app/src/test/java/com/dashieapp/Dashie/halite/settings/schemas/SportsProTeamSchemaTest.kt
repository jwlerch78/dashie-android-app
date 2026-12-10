package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **One followed pro team's screen** (favorite levels B2, John 2026-11-17).
 *
 * What is worth asserting here is not that rows exist. It is that the screen never draws a control
 * nobody wired, never states a calendar fact it was not given, and never puts a raw `teamKey` in front
 * of a household — plus the two polarity traps, which are where this feature can go wrong silently.
 *
 * ⚠️ NO ROBOLECTRIC. The schema is a pure function of its arguments; nothing here needs a Context, and
 * a runner that boots one would make these legs slower and no stronger.
 */
class SportsProTeamSchemaTest {

    private fun both() = setOf(SportsProTeamSchema.CONTROL_CALENDAR, SportsProTeamSchema.CONTROL_REMOVE)

    private fun navTargets(s: com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema) =
        s.sections.flatMap { it.items }.filterIsInstance<SchemaItem.Navigation>().map { it.navigateTo }

    private fun actions(s: com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema) =
        s.sections.flatMap { it.items }.filterIsInstance<SchemaItem.Action>().map { it.action }

    private fun labels(s: com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema) =
        s.sections.flatMap { it.items }.map { it.label }

    @Test
    fun `the board rendered - both controls, the team's name, and the route carries the roster id`() {
        val s = SportsProTeamSchema.create("Oilers", "nfl:oilers", calendarOff = false, allows = both())
        assertEquals("Oilers", s.title)
        assertTrue("the toggle label", labels(s).contains("Add games to my calendar"))
        assertTrue("the remove label", labels(s).contains("Remove from favorites"))
        assertEquals(listOf("ext:toggle_team_calendar:nfl:oilers"), navTargets(s))
        assertEquals(listOf(SportsProTeamSchema.ACTION_REMOVE_TEAM), actions(s))
    }

    @Test
    fun `the toggle states what IS - ticked when the games ARE on the calendar`() {
        // 🔴 THE POLARITY TRAP, and the one place the two meet: the STORED field is the negative
        // (`calendarHidden`), the ROW is the positive ("Add games to my calendar"). A build that passed
        // `calendarOff` straight through to `checked` would show every synced team as un-synced and
        // every hidden one as synced — and since tapping it flips the stored value, a household fixing
        // what they saw would switch off the team that was working.
        val on = SportsProTeamSchema.create("Oilers", "nfl:oilers", calendarOff = false, allows = both())
        val off = SportsProTeamSchema.create("Oilers", "nfl:oilers", calendarOff = true, allows = both())
        val checkedOn = on.sections.flatMap { it.items }.filterIsInstance<SchemaItem.Navigation>().first().checked
        val checkedOff = off.sections.flatMap { it.items }.filterIsInstance<SchemaItem.Navigation>().first().checked
        assertEquals("calendarOff=false must render TICKED", true, checkedOn)
        assertEquals("calendarOff=true must render UNTICKED", false, checkedOff)
    }

    @Test
    fun `the sublabel says nothing when the calendar is off - there is no OFF string`() {
        // ⚖️ John 11-17: say nothing when a team is not calendar-synced. An earlier draft had
        // "Not on calendar" and it was cut; this leg stops it coming back as an obvious-looking symmetry.
        assertEquals("On calendar", SportsProTeamSchema.sublabelFor(calendarOff = false))
        assertNull(SportsProTeamSchema.sublabelFor(calendarOff = true))
    }

    @Test
    fun `the sublabel must not begin with a double quote - the adapter would render it ORANGE`() {
        // A constraint from ANOTHER file that would fail silently here: SettingsAdapter's Navigation
        // ViewHolder colors a sublabel starting with `"` in dashie_orange, which is how a quoted voice
        // phrase is highlighted. A state word in alert orange reads as a problem.
        assertEquals(false, SportsProTeamSchema.Words.ON_CALENDAR.startsWith("\""))
    }

    @Test
    fun `NO DEAD CONTROLS - a control nobody wired is not drawn`() {
        val onlyCal = SportsProTeamSchema.create(teamName = "Oilers", rosterId = "nfl:oilers", calendarOff = false,
            allows = setOf(SportsProTeamSchema.CONTROL_CALENDAR))
        assertEquals("remove must be absent", emptyList<String>(), actions(onlyCal))
        assertTrue("and the calendar row is still there", navTargets(onlyCal).isNotEmpty())

        val onlyRemove = SportsProTeamSchema.create(teamName = "Oilers", rosterId = "nfl:oilers", calendarOff = false,
            allows = setOf(SportsProTeamSchema.CONTROL_REMOVE))
        assertEquals("the calendar row must be absent", emptyList<String>(), navTargets(onlyRemove))
        assertEquals(listOf(SportsProTeamSchema.ACTION_REMOVE_TEAM), actions(onlyRemove))
    }

    @Test
    fun `nothing wired at all draws a stated empty, not a blank screen`() {
        // A blank screen reads as a failed load, which would send someone to the bridge. This case is
        // reachable in exactly one way — a build whose handlers have not landed — so it says so.
        //
        // ⚠️ AMENDED 2026-11-19, AND THE AMENDMENT IS THE POINT: this leg still passes, but no longer for
        // the reason it was written. Since the Logo row landed, the `Info` it finds here is the LOGO row —
        // the "Nothing to change for this team yet." row is NOT drawn once an id is known, because
        // something true is now sayable. The assertion below was loose enough to survive the change
        // silently, which is exactly the kind of green that outlives its own meaning. The none-row's real
        // coverage is `no roster id draws no logo row, and the none-row still covers that case`, which
        // asserts both halves of the new trade.
        val s = SportsProTeamSchema.create(teamName = "Oilers", rosterId = "nfl:oilers", calendarOff = false, allows = emptySet())
        assertEquals(emptyList<String>(), navTargets(s))
        assertEquals(emptyList<String>(), actions(s))
        assertTrue("it must say something", s.sections.flatMap { it.items }.any { it is SchemaItem.Info })
    }

    @Test
    fun `no roster id means no calendar control - a route with nothing to act on is a dead control`() {
        // The toggle writes through `ext:toggle_team_calendar:<id>`; an empty suffix would dispatch a
        // route naming no team, which the handler can only drop. Not drawing it is the honest outcome.
        val s = SportsProTeamSchema.create("Oilers", rosterId = "", calendarOff = false, allows = both())
        assertEquals(emptyList<String>(), navTargets(s))
        // ⚠️ But REMOVE is still offered: the caller knows which screen it opened, and an Action is
        // dispatched by name rather than carrying its subject in a string.
        assertEquals(listOf(SportsProTeamSchema.ACTION_REMOVE_TEAM), actions(s))
    }

    @Test
    fun `an unresolved team name reads as a sentence, never as a raw key or a blank`() {
        // A pro team's display name exists only in the catalogue, so a caller that cannot resolve it
        // passes empty. Inventing one from the teamKey would put "tampa-bay-buccaneers" on screen.
        val s = SportsProTeamSchema.create(teamName = "", rosterId = "nfl:tampa-bay-buccaneers", calendarOff = false, allows = both())
        assertEquals("Team", s.title)
        assertEquals(false, s.title.contains("tampa"))
        assertTrue(s.title.isNotEmpty())
    }

    @Test
    fun `the remove row is DESTRUCTIVE and never acts on the tap`() {
        // ⚖️ John: the remove always asks. An Action styled destructive is what tells the household this
        // is a consequence; a Navigation row would read as a way in.
        val s = SportsProTeamSchema.create(teamName = "Oilers", rosterId = "nfl:oilers", calendarOff = false, allows = both())
        val act = s.sections.flatMap { it.items }.filterIsInstance<SchemaItem.Action>().first()
        assertEquals(true, act.destructive)
    }

    @Test
    fun `the words say remove from favorites, and never unfollow`() {
        // ⚖️ John, 2026-11-17: *"have both say remove from favorites"*. The risk is a later surface
        // reintroducing "Unfollow" as the more natural opposite of "follow".
        assertEquals("Remove from favorites", SportsProTeamSchema.Words.REMOVE)
        for (w in listOf(
            SportsProTeamSchema.Words.ADD_TO_CALENDAR, SportsProTeamSchema.Words.REMOVE,
            SportsProTeamSchema.Words.ON_CALENDAR, SportsProTeamSchema.Words.CALENDAR_FOOTER,
            SportsProTeamSchema.Words.REMOVE_FOOTER
        )) {
            assertEquals("\"$w\" must not say unfollow", false, w.lowercase().contains("unfollow"))
        }
    }

    @Test
    fun `the calendar footer promises a GOOGLE calendar that can be switched off`() {
        // The remove ask spends a whole sentence reassuring households that Dashie does not touch their
        // Google account without being told. A screen that adds games without saying where they go makes
        // that reassurance read as a surprise later.
        val f = SportsProTeamSchema.Words.CALENDAR_FOOTER
        assertTrue(f, f.contains("Google"))
        assertTrue(f, f.contains("switch off"))
    }

    // ── the uploaded crest, REPORTED (John 2026-11-19: logo uploads for followed pro/college teams) ──────
    private fun infoValues(s: com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema) =
        s.sections.flatMap { it.items }.filterIsInstance<SchemaItem.Info>().map { it.staticValue }

    /**
     * 🔴 THE TWO SENTENCES ARE [SportsYouthSchema]'s, NOT COPIES. If someone retypes them here or there,
     * this leg still passes — which is exactly why it asserts IDENTITY with that object rather than the
     * literal text: a leg pinning the string would make two spellings pass as long as both were updated,
     * and the point is that there is only ONE spelling to update.
     */
    @Test
    fun `the logo row reports the crest in the youth screen's own words`() {
        assertEquals(
            listOf(SportsYouthSchema.LOGO_SET),
            infoValues(SportsProTeamSchema.create(teamName = "Bucs", rosterId = "pro:nfl:bucs", hasLogo = true, allows = both()))
        )
        assertEquals(
            listOf(SportsYouthSchema.LOGO_ADD),
            infoValues(SportsProTeamSchema.create(teamName = "Bucs", rosterId = "pro:nfl:bucs", hasLogo = false, allows = both()))
        )
    }

    /** The default is "no logo" — a screen built without the argument must not claim one is set. */
    @Test
    fun `hasLogo defaults to false, so an uninformed caller never claims a crest`() {
        assertEquals(
            listOf(SportsYouthSchema.LOGO_ADD),
            infoValues(SportsProTeamSchema.create(teamName = "Bucs", rosterId = "pro:nfl:bucs", allows = both()))
        )
    }

    /**
     * ⚠️ GATED ON THE ROSTER ID, NOT ON `allows` — the row has no handler, so it cannot be unwired, only
     * uninformed. With no id we do not know whose crest to report.
     *
     * 🔴 AND THIS IS THE LEG THAT PINS THE CONSEQUENCE I CHOSE: with an id but NOTHING wired, the screen
     * now draws the logo row INSTEAD of "Nothing to change for this team yet." Both halves are asserted
     * so the trade is visible to whoever changes it next, rather than discovered.
     */
    @Test
    fun `no roster id draws no logo row, and the none-row still covers that case`() {
        val idless = SportsProTeamSchema.create(teamName = "Bucs", rosterId = "", hasLogo = true)
        assertTrue("no crest is reported for a team we cannot name", infoValues(idless).none { it != null })
        assertTrue("and the fallback still speaks", labels(idless).contains("Nothing to change for this team yet."))

        // With an id but no wired control: the logo row speaks and the fallback stands down.
        val unwired = SportsProTeamSchema.create(teamName = "Bucs", rosterId = "pro:nfl:bucs", hasLogo = true)
        assertEquals(listOf(SportsYouthSchema.LOGO_SET), infoValues(unwired))
        assertTrue("the fallback is not drawn beside a row that does speak",
            labels(unwired).none { it == "Nothing to change for this team yet." })
    }

    /** The logo row is read-only: it is never a Navigation or an Action, so it cannot be tapped into nothing. */
    @Test
    fun `the logo row offers no tap target`() {
        val s = SportsProTeamSchema.create(teamName = "Bucs", rosterId = "pro:nfl:bucs", hasLogo = true, allows = both())
        val logoIds = s.sections.flatMap { it.items }.filter { it.id == "sports_pro_team_logo" }
        assertEquals(1, logoIds.size)
        assertTrue("read-only state, not a way in", logoIds.single() is SchemaItem.Info)
        // PRESENT: the two real controls are still there, so this is not passing on an empty screen.
        assertTrue(navTargets(s).any { it.startsWith(SportsProTeamSchema.NAV_TOGGLE_CALENDAR) })
        assertTrue(actions(s).contains(SportsProTeamSchema.ACTION_REMOVE_TEAM))
    }

}
