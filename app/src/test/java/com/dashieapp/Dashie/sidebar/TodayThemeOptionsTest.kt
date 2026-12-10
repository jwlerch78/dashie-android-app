package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.dashieapp.Dashie.R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "Change today's theme" (A, John 2026-11-18): the ONE list the dashboard chooser and Settings both render, the payload's
 * `holiday`, and the chooser drawing it. John: "Holiday row + one 'off'" — every theme that can show today is a row,
 * and "No theme today" always means the household's own theme.
 *
 * What a green does NOT prove: that the web sends `holiday` (theme-today.test.js, lint:theme-payload), or a Kingtop.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TodayThemeOptionsTest {

    private val dogs = EventThemeState.Choice("dogs", "Dogs", "#b3122e", "3:30 PM")
    private val celtic = EventThemeState.Choice("celtic", "Celtic U13", "#0a7a3a", null)
    private fun holiday(painted: Boolean = true, offToday: Boolean = false) =
        EventThemeHoliday("thanksgiving", "thanksgiving", "Thanksgiving", "#c2601e", offToday, painted)

    private fun kinds(s: TodayThemeSnapshot) = TodayThemeOptions.build(s).map { it::class.simpleName to it.checked }

    @Test fun nothingTodayOffersNothing() {
        assertEquals(emptyList<Any>(), TodayThemeOptions.build(TodayThemeSnapshot()))
        assertNull(TodayThemeOptions.now(TodayThemeSnapshot()))
    }

    @Test fun aHolidayOnlyDayOffersTheHolidayAndNoThemeToday() {
        val s = TodayThemeSnapshot(holiday = holiday())
        assertEquals(listOf("Holiday" to true, "NoTheme" to false), kinds(s))
        assertEquals(TodayThemeNow("Thanksgiving", "Holiday theme"), TodayThemeOptions.now(s))
    }

    @Test fun afterNoThemeTodayTheHolidayIsStillOfferedAndOffIsChecked() {
        val s = TodayThemeSnapshot(holiday = holiday(painted = false, offToday = true))
        assertEquals(listOf("Holiday" to false, "NoTheme" to true), kinds(s))
        assertNull(TodayThemeOptions.now(s))
    }

    @Test fun aGameDayInHolidayWeekListsTeamsThenTheHeldHoliday() {
        val s = TodayThemeSnapshot(state = EventThemeState(dogs, listOf(dogs, celtic)), holiday = holiday(painted = false))
        assertEquals(listOf("Team" to true, "Team" to false, "Holiday" to false, "NoTheme" to false), kinds(s))
        assertEquals("Dogs game day", TodayThemeOptions.now(s)?.name)
    }

    @Test fun aBirthdayOutranksAndAddsClearBirthday() {
        val s = TodayThemeSnapshot(occasion = EventThemeOccasion("birthday-blue", listOf("Sam")), holiday = holiday(painted = false))
        assertEquals("Sam’s birthday", TodayThemeOptions.now(s)?.name)
        assertEquals("ClearBirthday", TodayThemeOptions.build(s).last()::class.simpleName)
    }

    @Test fun thePayloadParsesAndAJsonNullIsNoRow() {
        val h = EventThemeHoliday.fromThemePayload(JSONObject(
            """{"holiday":{"id":"thanksgiving","family":"thanksgiving","name":"Thanksgiving","color":"#c2601e","offToday":true,"painted":false}}"""))
        assertEquals(holiday(painted = false, offToday = true), h)
        assertNull(EventThemeHoliday.fromThemePayload(JSONObject("""{"holiday":null}""")))
        assertNull(EventThemeHoliday.fromThemePayload(JSONObject("""{}""")))
        assertNull(EventThemeHoliday.fromThemePayload(JSONObject("""{"holiday":{"id":null,"family":"x"}}""")))
    }

    // ── The chooser draws the same list ──────────────────────────────────────────────────────────

    private fun bound(state: EventThemeState?, h: EventThemeHoliday?): View {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val content = LayoutInflater.from(activity).inflate(R.layout.popout_event_theme, null)
        EventThemePopout { null }.bindChooser(content, state, holiday = h) {}
        return content
    }

    @Test fun theChooserOnAHolidayOnlyDayShowsTheHolidayRowAndTheOffRow() {
        val v = bound(null, holiday())
        val rows = v.findViewById<LinearLayout>(R.id.popoutEventThemeChoices)
        assertEquals(1, rows.childCount)
        assertEquals("Thanksgiving", rows.getChildAt(0).findViewById<TextView>(R.id.eventThemeRowLabel).text.toString())
        assertEquals(View.VISIBLE, rows.getChildAt(0).findViewById<View>(R.id.eventThemeRowCheck).visibility)
        assertEquals(View.VISIBLE, v.findViewById<View>(R.id.popoutEventThemeOff).visibility)
        assertEquals(EventThemePopout.TITLE_NO_TEAMS, v.findViewById<TextView>(R.id.popoutEventThemeTitle).text.toString())
    }

    @Test fun CONTROL_withNoHolidayAndNoTeamsTheChooserIsAsBefore() {
        val v = bound(null, null)
        assertEquals(0, v.findViewById<LinearLayout>(R.id.popoutEventThemeChoices).childCount)
        assertEquals(View.GONE, v.findViewById<View>(R.id.popoutEventThemeOff).visibility)
    }

    @Test fun noThemeTodayPrefersTheNewFacadeAndFallsBackLoudly() {
        val js = EventThemePopout.turnOffJs()
        assertTrue(js, js.contains("window.dashieThemeToday.noThemeToday()"))
        assertTrue(js, js.contains("'${EventThemePopout.RESULT_FALLBACK}' + String(window.dashieGameDay.turnOffToday())"))
        assertTrue(js.indexOf("dashieThemeToday.noThemeToday") < js.indexOf("dashieGameDay.turnOffToday"))
        assertTrue(EventThemePopout.chooseHolidayJs().contains("window.dashieThemeToday.chooseHoliday()"))
        assertFalse(EventThemePopout.chooseHolidayJs().contains("dashieGameDay"))
    }
}
