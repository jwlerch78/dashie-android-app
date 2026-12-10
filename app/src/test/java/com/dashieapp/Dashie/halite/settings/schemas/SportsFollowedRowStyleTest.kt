package com.dashieapp.Dashie.halite.settings.schemas

import com.dashieapp.Dashie.halite.settings.pages.sports.CatalogueTeam
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **How a FOLLOWED team's row is drawn on the two lists that hoist them** (favorite levels B9/B10).
 *
 * ⚖️ John, 2026-11-17: a followed team's row is a way INTO its own screen, carrying `On calendar` as
 * subtext and no switch.
 *
 * 🔴 THE PROPERTY THAT MATTERS IS `checked` AND `navigateTo` AGREEING. `SettingsAdapter` hides the
 * chevron whenever `checked` is non-null, so a row that NAVIGATES while keeping its tick draws "tap to
 * untoggle" over an action that means "open" — a lying affordance, and invisible to any test that only
 * checks where a row goes. These legs check both halves together, which is why `FollowedRowStyle` carries
 * them as one value.
 *
 * ⚠️ AND THE DEFAULT MUST NOT MOVE. `ThemePreviewSettings` renders both of these screens for a completely
 * different purpose (picking a team to preview a theme), and its rows must still toggle. Every leg that
 * omits the style is asserting that caller is unaffected.
 */
class SportsFollowedRowStyleTest {

    private val chiefs = CatalogueTeam("chiefs", "Chiefs", "AFC West", "nfl", false)
    private val bucs = CatalogueTeam("bucs", "Buccaneers", "NFC South", "nfl", false)

    private fun navs(s: com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema) =
        s.sections.flatMap { it.items }.filterIsInstance<SchemaItem.Navigation>()

    private fun row(s: com.dashieapp.Dashie.halite.settings.schema.SettingsPageSchema, label: String) =
        navs(s).first { it.label == label }

    // ── The cross-league "Your Teams" list ───────────────────────────────────────────────────────

    @Test
    fun `league picker - DEFAULT is unchanged, so the preview caller still toggles`() {
        val s = SportsPageSchema.createLeaguePickerScreen(
            leagues = listOf("nfl" to "NFL"), chosen = listOf(chiefs)
        )
        val r = row(s, "Chiefs")
        assertEquals("a tick, as before", true, r.checked)
        assertNull("and no subtext, as before", r.sublabel)
        assertEquals("ext:toggle_sports_team:nfl:chiefs", r.navigateTo)
    }

    @Test
    fun `league picker - a followed row NAVIGATES, drops its tick, and carries On calendar`() {
        val s = SportsPageSchema.createLeaguePickerScreen(
            leagues = listOf("nfl" to "NFL"),
            chosen = listOf(chiefs),
            target = { l, k -> "ext:sports_pro_team:$l:$k" },
            followedStyle = SportsPageSchema.FollowedRowStyle(
                checked = null,
                sublabel = { _, _ -> SportsProTeamSchema.sublabelFor(calendarOff = false) }
            )
        )
        val r = row(s, "Chiefs")
        assertEquals("ext:sports_pro_team:nfl:chiefs", r.navigateTo)
        // 🔴 BOTH HALVES. Either alone is a defect: a tick with a navigate is a lying affordance, and a
        // chevron with a toggle target silently unfollows a team the household meant to open.
        assertNull("a navigating row MUST drop its tick or the chevron is hidden", r.checked)
        assertEquals("On calendar", r.sublabel)
    }

    @Test
    fun `league picker - a team whose calendar is OFF carries NO subtext`() {
        // ⚖️ John 11-17: say nothing when a team is not calendar-synced. The absence IS the state.
        val s = SportsPageSchema.createLeaguePickerScreen(
            leagues = listOf("nfl" to "NFL"),
            chosen = listOf(chiefs),
            followedStyle = SportsPageSchema.FollowedRowStyle(
                checked = null,
                sublabel = { _, _ -> SportsProTeamSchema.sublabelFor(calendarOff = true) }
            )
        )
        assertNull(row(s, "Chiefs").sublabel)
    }

    @Test
    fun `league picker - the sublabel is asked PER TEAM, not once for the list`() {
        // The bug a per-row field invites: one team's state rendered on every row. A household with the
        // Chiefs synced and the Bucs not would see both labelled the same, and could not tell which
        // team's games were actually on their calendar.
        val s = SportsPageSchema.createLeaguePickerScreen(
            leagues = listOf("nfl" to "NFL"),
            chosen = listOf(chiefs, bucs),
            followedStyle = SportsPageSchema.FollowedRowStyle(
                checked = null,
                sublabel = { _, k -> SportsProTeamSchema.sublabelFor(calendarOff = k == "bucs") }
            )
        )
        assertEquals("On calendar", row(s, "Chiefs").sublabel)
        assertNull(row(s, "Buccaneers").sublabel)
    }

    // ── The per-league picker, where the style applies to the HOISTED section only ────────────────

    @Test
    fun `team picker - the style applies to the HOISTED rows and NOT to the catalogue rows`() {
        // 🔴 THE LEG THAT PROTECTS FOLLOWING ITSELF. `target` is handed to every section on this screen.
        // If the style leaked into the catalogue sections, an unfollowed team's row would stop being a
        // toggle — and since that row is the ONLY way to follow a team, following would break entirely
        // and the team screen would be unreachable by construction.
        val s = SportsPageSchema.createTeamPickerScreen(
            leagueName = "NFL",
            teams = listOf(chiefs, bucs),
            selected = setOf("nfl" to "chiefs"),
            target = { l, k -> if (k == "chiefs") "ext:sports_pro_team:$l:$k" else "ext:toggle_sports_team:$l:$k" },
            followedStyle = SportsPageSchema.FollowedRowStyle(
                checked = null,
                sublabel = { _, _ -> SportsProTeamSchema.sublabelFor(calendarOff = false) }
            )
        )
        val followed = row(s, "Chiefs")
        assertNull("the hoisted row navigates, so no tick", followed.checked)
        assertEquals("On calendar", followed.sublabel)
        assertEquals("ext:sports_pro_team:nfl:chiefs", followed.navigateTo)

        val catalogue = row(s, "Buccaneers")
        assertEquals("a catalogue row IS still the choice — it must keep its tick", false, catalogue.checked)
        assertNull("and must carry no subtext", catalogue.sublabel)
        assertEquals("ext:toggle_sports_team:nfl:bucs", catalogue.navigateTo)
    }

    @Test
    fun `team picker - DEFAULT is unchanged for both sections`() {
        val s = SportsPageSchema.createTeamPickerScreen(
            leagueName = "NFL", teams = listOf(chiefs, bucs), selected = setOf("nfl" to "chiefs")
        )
        assertEquals("the hoisted row keeps its tick", true, row(s, "Chiefs").checked)
        assertEquals(false, row(s, "Buccaneers").checked)
        assertNull(row(s, "Chiefs").sublabel)
        assertEquals("ext:toggle_sports_team:nfl:chiefs", row(s, "Chiefs").navigateTo)
    }

    @Test
    fun `the hoisted team is still REMOVED from its conference section, not shown twice`() {
        // Pre-existing behaviour the style must not disturb: one team rendering as two rows that
        // disagree about what a tap does would be worse than either row alone.
        val s = SportsPageSchema.createTeamPickerScreen(
            leagueName = "NFL",
            teams = listOf(chiefs, bucs),
            groups = listOf("AFC West", "NFC South"),
            selected = setOf("nfl" to "chiefs"),
            followedStyle = SportsPageSchema.FollowedRowStyle(checked = null)
        )
        assertEquals("the Chiefs appear exactly once", 1, navs(s).count { it.label == "Chiefs" })
        assertTrue("and the hoisted section is present", s.sections.any { it.header == "Your teams" })
    }

    @Test
    fun `TOGGLE is the documented default value, not merely the parameter default`() {
        // Two ways to express "as before" would let them drift. `FollowedRowStyle.TOGGLE` is what the
        // parameters default to, so a caller writing it explicitly gets identical output.
        val implicit = SportsPageSchema.createLeaguePickerScreen(leagues = listOf("nfl" to "NFL"), chosen = listOf(chiefs))
        val explicit = SportsPageSchema.createLeaguePickerScreen(
            leagues = listOf("nfl" to "NFL"), chosen = listOf(chiefs),
            followedStyle = SportsPageSchema.FollowedRowStyle.TOGGLE
        )
        assertEquals(row(implicit, "Chiefs").checked, row(explicit, "Chiefs").checked)
        assertEquals(row(implicit, "Chiefs").sublabel, row(explicit, "Chiefs").sublabel)
    }

    // ── B3a: the DETECTED rows say why they are not asked (John, 2026-11-18) ───

    @Test
    fun `🔴 a detected row carries the already-on-calendar sublabel`() {
        // ⚖️ John, 2026-11-18, SUPERSEDING his own 2026-09-11 "We don't need any of the subtext on this
        // settings page" — re-asked with that quote in front of him, because the first question never
        // said it would reverse a standing ruling. These rows are EXEMPT from the add ask (their calendar
        // is already on the household's Google account), so without this they silently skip a question
        // the other rows ask.
        // 🔴 THIS LEG IS ALSO THE GUARD ON THE KDOC. If someone "restores the clean page" as a tidy-up,
        // this reds — which is the only mechanical thing standing between that edit and a feature John
        // asked for twice disappearing.
        val detected = listOf(
            com.dashieapp.Dashie.halite.settings.pages.sports.DetectedTeam(
                league = "nfl", teamKey = "bucs", name = "Buccaneers", calendarName = "Buccaneers"
            )
        )
        val schema = SportsPageSchema.create(detected = detected)
        val rows = schema.sections.flatMap { it.items }
            .filterIsInstance<SchemaItem.Navigation>()
            .filter { it.id.startsWith("sports_detected_") }
        assertEquals("the detected row must be drawn", 1, rows.size)
        assertEquals(
            "Already on your calendar",
            rows.first().sublabel
        )
        // Canonical, not a literal retyped here: the gate compares this constant across the two repos.
        assertEquals(SportsProTeamSchema.Words.ALREADY_ON_CALENDAR, rows.first().sublabel)
    }

    @Test
    fun `the sublabel must NOT start with a double quote - the adapter would render it orange`() {
        // SettingsAdapter renders a sublabel beginning with `"` in dashie_orange (:231-235), which would
        // make a plain statement of fact look like an alert. It does not today; this keeps it that way.
        assertTrue(SportsProTeamSchema.Words.ALREADY_ON_CALENDAR.isNotBlank())
        assertEquals(false, SportsProTeamSchema.Words.ALREADY_ON_CALENDAR.startsWith("\""))
    }

    @Test
    fun `with no detected teams there is no section and no sublabel anywhere`() {
        // The control: an empty list must not draw an empty "Found on your Google account" header, and
        // nothing else on the page may acquire this sublabel.
        val schema = SportsPageSchema.create()
        val detectedRows = schema.sections.flatMap { it.items }
            .filterIsInstance<SchemaItem.Navigation>()
            .filter { it.id.startsWith("sports_detected_") }
        assertEquals(0, detectedRows.size)
        assertTrue(
            "no other row may claim to be already on the calendar",
            schema.sections.flatMap { it.items }.filterIsInstance<SchemaItem.Navigation>()
                .none { it.sublabel == SportsProTeamSchema.Words.ALREADY_ON_CALENDAR }
        )
    }
}
