package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two calls the Event Theme control makes into the webapp, and which chooser row is checked
 * (Thread A s196).
 *
 * What is pinned here is what `lint:bridge-members` and the web facade depend on: the member names
 * appear LITERALLY (an alias or an interpolated name is invisible to that gate), and a team key is
 * quoted as a JS string — a key is data from a roster, and it must never be able to close the string
 * and run as code.
 *
 * Robolectric for a real `org.json` (`JSONObject.quote`) and real layout inflation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventThemePopoutTest {

    private val giants = EventThemeState.Choice("new-york-giants", "New York Giants", "#0b2265", "8:20 PM")
    private val bucs = EventThemeState.Choice("tampa-bay-buccaneers", "Tampa Bay Buccaneers", "#d50a0a", "1:00 PM")

    @Test
    fun chooseCallsTheFacadeMemberLiterallyWithAQuotedKey() {
        val js = EventThemePopout.chooseJs("florida-gators")
        assertTrue(js, js.contains("window.dashieGameDay.chooseToday(\"florida-gators\")"))
    }

    @Test
    fun turnOffCallsTheFacadeMemberLiterally() {
        assertTrue(EventThemePopout.turnOffJs().contains("window.dashieGameDay.turnOffToday()"))
    }

    @Test
    fun bothReportAMissingFacadeInsteadOfThrowing() {
        listOf(EventThemePopout.chooseJs("x"), EventThemePopout.turnOffJs()).forEach { js ->
            assertTrue(js, js.contains("return '${EventThemePopout.RESULT_MISSING}'"))
        }
    }

    /** A hostile key cannot leave the string literal. */
    @Test
    fun aKeyContainingQuotesCannotBreakOutOfTheString() {
        val js = EventThemePopout.chooseJs("a\"); alert(1); (\"")
        assertFalse(js, js.contains("chooseToday(\"a\");"))
        assertEquals(
            "window.dashieGameDay.chooseToday(\"a\\\"); alert(1); (\\\"\")",
            js.substringAfter("return String(").substringBeforeLast("); })()")
        )
    }

    // ── The check mark ──────────────────────────────────────────────────────────────────────────────

    private fun boundChooser(state: EventThemeState): View {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val content = LayoutInflater.from(activity).inflate(R.layout.popout_event_theme, null)
        EventThemePopout { null }.bindChooser(content, state) {}
        return content
    }

    private fun teamChecks(content: View): List<Boolean> {
        val rows = content.findViewById<LinearLayout>(R.id.popoutEventThemeChoices)
        return (0 until rows.childCount).map {
            rows.getChildAt(it).findViewById<View>(R.id.eventThemeRowCheck).visibility == View.VISIBLE
        }
    }

    private fun offChecked(content: View) =
        content.findViewById<View>(R.id.popoutEventThemeOffCheck).visibility == View.VISIBLE

    @Test
    fun `🔴 off today - No theme today is checked and no team is`() {
        val content = boundChooser(EventThemeState(current = null, choices = listOf(giants, bucs)))
        assertEquals("both teams are still offered, so the household can switch back", listOf(false, false), teamChecks(content))
        assertTrue("the chooser must say today is off", offChecked(content))
    }

    @Test
    fun `with teams - the title is Event Theme and both No theme today and Change default theme show`() {
        val content = boundChooser(EventThemeState(current = bucs, choices = listOf(giants, bucs)))
        assertEquals("Event Theme", content.findViewById<android.widget.TextView>(R.id.popoutEventThemeTitle).text.toString())
        assertEquals(View.VISIBLE, content.findViewById<View>(R.id.popoutEventThemeOff).visibility)
        assertEquals(View.VISIBLE, content.findViewById<View>(R.id.popoutEventThemeChangeTheme).visibility)
    }

    @Test
    fun `a painted team is checked and No theme today is not`() {
        val content = boundChooser(EventThemeState(current = bucs, choices = listOf(giants, bucs)))
        assertEquals(listOf(false, true), teamChecks(content))
        assertFalse(offChecked(content))
    }
}
