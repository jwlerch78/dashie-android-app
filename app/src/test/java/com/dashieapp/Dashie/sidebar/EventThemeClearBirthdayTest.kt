package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import com.dashieapp.Dashie.R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "Clear birthday theme" in the Event Theme chooser (John, 2026-10-08): the payload read, the row's visibility, and the
 * literal facade call `lint:bridge-members` checks.
 *
 * The legs that can fail are the HIDDEN ones: a row shown with no occasion would offer a tap that clears nothing (a
 * hand-picked Birthday theme sends `occasion: null`), and each has a CONTROL beside it showing the row CAN appear.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventThemeClearBirthdayTest {

    private val maggie = EventThemeOccasion("birthday-pink", listOf("Maggie"))

    @Test
    fun parsesTheOccasionTheWebSends() {
        val json = JSONObject("""{"occasion":{"family":"birthday-pink","names":["Maggie",null,""]}}""")
        assertEquals(maggie, EventThemeOccasion.fromThemePayload(json))
    }

    @Test
    fun nullAbsentOrFamilylessIsNoOccasion() {
        assertNull(EventThemeOccasion.fromThemePayload(JSONObject("""{"occasion":null}""")))
        assertNull(EventThemeOccasion.fromThemePayload(JSONObject("""{"isDark":true}""")))      // an older web bundle
        assertNull(EventThemeOccasion.fromThemePayload(JSONObject("""{"occasion":{"family":null}}""")))
        assertNull(EventThemeOccasion.fromThemePayload(JSONObject("""{"occasion":"birthday-pink"}""")))
    }

    @Test
    fun clearCallsTheFacadeMemberLiterallyAndReportsAMissingFacade() {
        val js = EventThemePopout.clearBirthdayJs()
        assertTrue(js, js.contains("window.dashieOccasion.clearToday()"))
        assertTrue(js, js.contains("return '${EventThemePopout.RESULT_MISSING}'"))
    }

    private fun bound(state: EventThemeState?, occasion: EventThemeOccasion?): View {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val content = LayoutInflater.from(activity).inflate(R.layout.popout_event_theme, null)
        EventThemePopout { null }.bindChooser(content, state, occasion = occasion) {}
        return content
    }

    private fun rowShown(content: View) =
        content.findViewById<View>(R.id.popoutEventThemeClearBirthday).visibility == View.VISIBLE

    @Test
    fun controlTheRowShowsWhileABirthdayIsPaintedEvenWithNoTeams() {
        assertTrue(rowShown(bound(null, maggie)))
    }

    @Test
    fun noOccasionNoRow() {
        assertEquals(false, rowShown(bound(null, null)))
    }

    @Test
    fun theRowShowsBesideTeamsToo() {
        val kc = EventThemeState.Choice("kansas-city-chiefs", "Kansas City Chiefs", "#e31837", "8:15 PM")
        val withTeams = bound(EventThemeState(current = kc, choices = listOf(kc)), maggie)
        assertTrue(rowShown(withTeams))
        assertEquals(false, rowShown(bound(EventThemeState(current = kc, choices = listOf(kc)), null)))
    }

    @Test
    fun aTapClosesTheChooserFirst() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val content = LayoutInflater.from(activity).inflate(R.layout.popout_event_theme, null)
        var picked = 0
        EventThemePopout { null }.bindChooser(content, null, occasion = maggie) { picked++ }
        content.findViewById<View>(R.id.popoutEventThemeClearBirthday).performClick()
        assertEquals(1, picked)
    }
}
