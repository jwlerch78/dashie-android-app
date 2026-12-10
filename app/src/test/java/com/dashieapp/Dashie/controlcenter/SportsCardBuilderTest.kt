package com.dashieapp.Dashie.controlcenter

import com.dashieapp.Dashie.halite.preferences.SportsPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * **The Sports Control Center card — does the dot mean what the household can act on?**
 *
 * ## The bug these tests exist for
 *
 * John, 2026-09-29, with four teams followed: *"why sports shows as inactive in control center
 * when teams are selected"* and *"why it says no games calendar set when there are sports team
 * calendars configured"*. One defect, not two.
 *
 * The card required BOTH teams AND `hasTarget` — a chosen games calendar. That was right when it
 * shipped on 2026-09-06 (`889bfcaf`). On 2026-09-16 (`fc9d3da3`, §4) the games-calendar row was
 * retired **with its writer**, because a followed team subscribes to Google's own `#sports@`
 * calendar and nothing writes games any more. `targetCalendarSection()` was deleted.
 *
 * 🔴 **The card kept reading the retired setting.** It did not crash and nothing looked broken —
 * it just reported a grey dot and "no games calendar set" for a setting that **no control anywhere
 * could set**, and told the household to configure the very thing whose removal was the point.
 *
 * ## Why this file exists at all
 *
 * This builder had NO test for the 13 days it carried that defect, and its own KDoc said it was
 * "testable without a Context" — which was never true, since [SportsPreferences] reads real
 * SharedPreferences. A false claim of easy testability is a good way to end up with no tests.
 *
 * ## Robolectric
 *
 * For real SharedPreferences and a real `org.json` (the JVM stub throws on every call). No
 * framework UI is touched. Precedent: `SportsRosterTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SportsCardBuilderTest {

    private fun prefs(): SportsPreferences =
        SportsPreferences(RuntimeEnvironment.getApplication())

    /** A v2 roster with [n] followed PRO teams. */
    private fun rosterOf(n: Int): String {
        val teams = (1..n).joinToString(",") {
            """{"id":"nfl:team-$it","kind":"pro","league":"nfl","teamKey":"team-$it"}"""
        }
        return """{"teams":[$teams],"version":2}"""
    }

    // ── 🔴 THE DEFECT ITSELF ────────────────────────────────────────────────

    /**
     * Teams followed, no games calendar — John's actual device state on 2026-09-29, read off his
     * Samsung: `selected_teams_json` populated and **no `target_calendar_id` key at all**.
     *
     * Before the fix this was `OFF` / "4 teams · no games calendar set".
     */
    @Test
    fun teamsWithNoTargetAreON() {
        val p = prefs()
        p.selectedTeamsJson = rosterOf(4)
        // Deliberately NOT setting targetCalendarId — that is the whole point.
        assertEquals("", p.targetCalendarId)

        val card = buildSportsCard(p)
        assertEquals(CardStatus.ON, card.status)
        assertEquals("4 teams", card.summary)
    }

    /**
     * The retired wording must not come back. Asserted as a STRING absence rather than by reading
     * the branch, because the failure being guarded is someone reinstating the target clause —
     * which would compile fine and read plausibly.
     */
    @Test
    fun theRetiredGamesCalendarWordingIsGone() {
        val p = prefs()
        p.selectedTeamsJson = rosterOf(2)
        assertFalse(buildSportsCard(p).summary.contains("games calendar"))
    }

    /**
     * A LEGACY account that still holds a target must not render it. The id keeps round-tripping
     * for old APKs, so this value can genuinely be present — the card simply must not care, and
     * must not resurrect the old "N teams → CalendarName" arrow for some households and not others.
     */
    @Test
    fun aLegacyTargetChangesNothing() {
        val p = prefs()
        p.selectedTeamsJson = rosterOf(3)
        p.targetCalendarId = "account2-abc@group.v.calendar.google.com"
        p.targetCalendarName = "Family"

        val card = buildSportsCard(p)
        assertEquals(CardStatus.ON, card.status)
        assertEquals("3 teams", card.summary)
        assertFalse(card.summary.contains("Family"))
    }

    // ── Controls: legs that MUST stay red-able, or the ones above prove nothing ──

    /**
     * 🔴 THE POSITIVE CONTROL. If this also returned ON, the three tests above would pass for a
     * builder that hard-coded ON and measured nothing at all.
     */
    @Test
    fun noTeamsIsOFF() {
        val p = prefs()
        p.selectedTeamsJson = "[]"

        val card = buildSportsCard(p)
        assertEquals(CardStatus.OFF, card.status)
        assertEquals("No teams followed", card.summary)
    }

    /** A legacy target with no teams is still OFF — the target alone was never the feature. */
    @Test
    fun aTargetAloneIsOFF() {
        val p = prefs()
        p.selectedTeamsJson = "[]"
        p.targetCalendarId = "account2-abc@group.v.calendar.google.com"

        assertEquals(CardStatus.OFF, buildSportsCard(p).status)
    }

    /** Singular wording, because "1 teams" is the kind of thing nobody notices until a screenshot. */
    @Test
    fun oneTeamIsSingular() {
        val p = prefs()
        p.selectedTeamsJson = rosterOf(1)
        assertEquals("1 team", buildSportsCard(p).summary)
    }

    /** Prefs unavailable is a distinct state from "follows nobody" and keeps its own wording. */
    @Test
    fun nullPrefsIsInactive() {
        val card = buildSportsCard(null)
        assertEquals(CardStatus.OFF, card.status)
        assertEquals("Inactive", card.summary)
    }
}
