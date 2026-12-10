package com.dashieapp.Dashie.halite.settings.schema.wiring

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The native youth-team draft (A s198). Kotlin decides NO roster rule: every blank goes to
 * `dashieSports.saveYouthTeam` as `null`, which `createYouthTeam` ignores and `updateYouthTeam` reads as
 * CLEAR — so one payload shape is right for both, and name / hex / clash rules stay in `youth-teams.js`.
 * Robolectric for a real `org.json`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouthTeamEditStateTest {

    private val state = YouthTeamEditState

    private fun entry(json: String) = JSONObject(json)

    @Test fun `🔴 a new team sends blanks as null, never omitted and never empty strings`() {
        state.resetForNew()
        state.name = "  Celtic "
        state.color = "#112233"
        val draft = JSONObject(state.toDraftJson())
        assertFalse("a new team has no id", draft.has("id"))
        assertEquals("Celtic", draft.getString("name"))
        for (k in listOf("shortName", "sport", "alternateColor")) {
            assertTrue("$k must be present as null", draft.has(k) && draft.isNull(k))
        }
        assertEquals("#112233", draft.getString("color"))
        assertEquals(0, draft.getJSONArray("calendarIds").length())
    }

    // ── Who plays on the team is NOT a draft field (John, 2026-09-16): players come from calendar assignment ──────

    @Test fun `KID - the draft never sends memberId`() {
        state.loadFrom(entry("""{"id":"y-1","kind":"youth","name":"Celtic U13","memberId":"m-jack"}"""))
        assertFalse(JSONObject(state.toDraftJson()).has("memberId"))
    }

    @Test fun `🔴 an existing team carries its id, sends a cleared field as null, and never writes logoPath`() {
        state.loadFrom(entry("""{"id":"y1","kind":"youth","name":"TBU","shortName":"TBU","color":"#000000",
            "calendarIds":["c1","c2"],"logoPath":"u/y1-1.png"}"""))
        state.shortName = ""
        val draft = JSONObject(state.toDraftJson())
        assertEquals("y1", draft.getString("id"))
        assertTrue(draft.isNull("shortName"))
        assertEquals("#000000", draft.getString("color"))
        val cals = draft.getJSONArray("calendarIds")
        assertEquals(listOf("c1", "c2"), (0 until cals.length()).map { cals.getString(it) })
        assertFalse("native never writes the crest path", draft.has("logoPath"))
        assertTrue("the Logo row reads a stored crest", state.hasLogo)
    }

    @Test fun `🔴 a legacy single calendarId loads as a one-calendar list`() {
        state.loadFrom(entry("""{"id":"y2","kind":"youth","name":"Raptors","calendarId":"c9"}"""))
        assertEquals(listOf("c9"), state.calendarIds)
        assertFalse(state.hasLogo)
    }

    @Test fun `🔴 a SERIES team's draft omits calendarIds - sending it marked the team DORMANT`() {
        // 🔴 THE BUG THIS EXISTS FOR, measured on the JS side before it was fixed here. `toDraftJson` put
        // `calendarIds` on EVERY save, so opening a series-identified team and pressing Save sent `[]` — and
        // `setTeamCalendars` wrote it, stamping `calendarIds: []` + `calendarId: null`. That is John's
        // "season over, keep the team" marker (decision 10), applied to a team whose games keep arriving.
        // It was SILENT: the series survived, so the team went on matching and theming, and the only trace
        // was the list sublabel reading "No calendar yet" — which looks like cosmetic copy.
        state.loadFrom(JSONObject("""{"id":"y3","name":"Flag Football",
            "series":[{"calendarId":"google-family@group.calendar.google.com","recurringEventId":"r-flag"}]}"""))
        assertTrue("the entry must be recognised as series-identified", state.isSeriesTeam)
        val draft = JSONObject(state.toDraftJson())
        assertFalse("an empty calendarIds is the dormant marker, not 'no calendars'", draft.has("calendarIds"))
        assertEquals("y3", draft.optString("id"))
        assertEquals("Flag Football", draft.optString("name"))

        // 🔴 CONTROL: an ordinary team STILL sends the field, including empty — that is how a household ends a
        // season on purpose. Without this leg, "never send calendarIds" would pass the assertion above and
        // silently remove a state John ruled.
        state.loadFrom(JSONObject("""{"id":"y1","name":"Celtic","calendarIds":["c1"]}"""))
        assertFalse(state.isSeriesTeam)
        assertEquals("[\"c1\"]", JSONObject(state.toDraftJson()).optJSONArray("calendarIds").toString())
        state.calendarIds = emptyList()
        assertEquals("[]", JSONObject(state.toDraftJson()).optJSONArray("calendarIds").toString())
    }

    @Test fun `resetForNew clears the series flag - a new team is never treated as series-identified`() {
        state.loadFrom(JSONObject("""{"id":"y3","name":"F","series":[{"calendarId":"c","titleKey":"t"}]}"""))
        assertTrue(state.isSeriesTeam)
        state.resetForNew()
        assertFalse("a stale flag would make the Add screen hide its Calendars row", state.isSeriesTeam)
        assertTrue("and a new team must still send calendarIds", JSONObject(state.toDraftJson()).has("calendarIds"))
    }

    @Test fun `🔴 dirty only on a real change`() {
        state.loadFrom(entry("""{"id":"y3","kind":"youth","name":"Celtic","calendarIds":["c1"]}"""))
        val snap = state.snapshot()
        assertFalse(state.isDirtyFrom(snap))
        state.name = "Celtic"
        assertFalse("re-typing the same value is not a change", state.isDirtyFrom(snap))
        state.calendarIds = listOf("c1", "c2")
        assertTrue(state.isDirtyFrom(snap))
    }

    // ── "Who plays": the TRI-STATE on the way out. These are the legs that can destroy a roster. ──────────

    @Test
    fun `an UNTOUCHED screen omits playerMemberIds entirely`() {
        // 🔴 THE MOST IMPORTANT LEG. Opening a team and pressing Save must leave the stored players exactly as
        // they were. Sending [] would erase an explicit roster the event sheet had set; sending null would
        // silently return an explicitly-picked team to Automatic. Both look like a no-op save and neither is.
        YouthTeamEditState.resetForNew()
        YouthTeamEditState.loadFrom(JSONObject("""{"id":"y-1","name":"Flag Football","playerMemberIds":["m-jack"]}"""))
        assertEquals(listOf("m-jack"), YouthTeamEditState.playerMemberIds)
        assertFalse("loading a team is not touching the picker", YouthTeamEditState.playersTouched)
        val o = JSONObject(YouthTeamEditState.toDraftJson())
        assertFalse("the field must be ABSENT, not null and not []", o.has("playerMemberIds"))
    }

    @Test
    fun `choosing AUTOMATIC after touching sends JSON null, which the writer reads as CLEAR`() {
        YouthTeamEditState.resetForNew()
        YouthTeamEditState.loadFrom(JSONObject("""{"id":"y-1","name":"Flag Football","playerMemberIds":["m-jack"]}"""))
        YouthTeamEditState.playerMemberIds = null
        YouthTeamEditState.playersTouched = true
        val o = JSONObject(YouthTeamEditState.toDraftJson())
        assertTrue("the key must be present", o.has("playerMemberIds"))
        assertEquals("and it must be JSON null, the CLEAR signal", JSONObject.NULL, o.get("playerMemberIds"))
    }

    @Test
    fun `an explicit list is sent as an array, in the order it was picked`() {
        YouthTeamEditState.resetForNew()
        YouthTeamEditState.loadFrom(JSONObject("""{"id":"y-1","name":"Flag Football"}"""))
        YouthTeamEditState.playerMemberIds = listOf("m-char", "m-jack")
        YouthTeamEditState.playersTouched = true
        val arr = JSONObject(YouthTeamEditState.toDraftJson()).getJSONArray("playerMemberIds")
        assertEquals(2, arr.length())
        assertEquals("m-char", arr.getString(0))
        assertEquals("m-jack", arr.getString(1))
    }

    @Test
    fun `an EMPTY explicit list is nobody, and is NOT the same as automatic`() {
        // Reachable state: the household ticked somebody and then explicitly wants nobody. It must survive as
        // [] rather than collapsing to null, or "nobody" becomes unexpressible.
        YouthTeamEditState.resetForNew()
        YouthTeamEditState.loadFrom(JSONObject("""{"id":"y-1","name":"Flag Football"}"""))
        YouthTeamEditState.playerMemberIds = emptyList()
        YouthTeamEditState.playersTouched = true
        val v = JSONObject(YouthTeamEditState.toDraftJson()).get("playerMemberIds")
        assertTrue("an empty ARRAY, not JSON null", v is org.json.JSONArray && v.length() == 0)
    }

    @Test
    fun `a stored ABSENT list loads as null, and an empty one loads as empty`() {
        YouthTeamEditState.resetForNew()
        YouthTeamEditState.loadFrom(JSONObject("""{"id":"y-1","name":"A"}"""))
        assertEquals(null, YouthTeamEditState.playerMemberIds)
        YouthTeamEditState.loadFrom(JSONObject("""{"id":"y-2","name":"B","playerMemberIds":[]}"""))
        assertEquals(emptyList<String>(), YouthTeamEditState.playerMemberIds)
    }

    @Test
    fun `a NEW team starts on automatic and untouched, so it stores nothing`() {
        YouthTeamEditState.resetForNew()
        assertEquals(null, YouthTeamEditState.playerMemberIds)
        assertFalse(YouthTeamEditState.playersTouched)
        assertFalse(JSONObject(YouthTeamEditState.toDraftJson()).has("playerMemberIds"))
    }

    @Test
    fun `a SERIES team still omits calendarIds while carrying players`() {
        // The existing guard must not regress: a series team sending calendarIds:[] is John's DORMANT marker.
        YouthTeamEditState.resetForNew()
        YouthTeamEditState.loadFrom(JSONObject("""{"id":"y-1","name":"Flag Football","series":[{"calendarId":"c","titleKey":"k"}]}"""))
        YouthTeamEditState.playerMemberIds = listOf("m-jack")
        YouthTeamEditState.playersTouched = true
        val o = JSONObject(YouthTeamEditState.toDraftJson())
        assertFalse("a series team must never send calendarIds", o.has("calendarIds"))
        assertTrue("but it can still set its players", o.has("playerMemberIds"))
    }
}
