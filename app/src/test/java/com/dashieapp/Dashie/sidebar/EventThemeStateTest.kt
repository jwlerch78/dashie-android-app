package com.dashieapp.Dashie.sidebar

import org.json.JSONArray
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
import org.robolectric.shadows.ShadowLog

/**
 * The Event Theme chooser's input (Thread A s196; the hamburger row that also read it was removed in a75e5043).
 *
 * The failure this guards is the escape hatch going MISSING: a household sees a game-day theme and
 * the one control that turns it off is not in the menu — or, since John's 2026-09-13 "switch back and
 * forth between eligible themes for the day", the way BACK disappearing once today is off. So most
 * legs are about when the row exists, and the non-obvious one is [jsonNullIsNotATeamCalledNull] —
 * Android's org.json turns a JSON null into the STRING "null" through `optString`.
 *
 * Robolectric only for a real `org.json` and `ShadowLog`; `EventThemeState` touches no framework.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventThemeStateTest {

    private fun payload(gameDay: Any?): JSONObject =
        JSONObject().put("bgPrimary", "#000").apply { if (gameDay !== ABSENT) put("gameDay", gameDay ?: JSONObject.NULL) }

    private fun team(key: String?, label: String? = null, color: String? = null, kickoff: String? = null) =
        JSONObject().apply {
            put("teamKey", key ?: JSONObject.NULL)
            if (label != null) put("label", label)
            if (color != null) put("color", color)
            if (kickoff != null) put("kickoffLabel", kickoff)
        }

    /** The payload `theme-applier.js` sends while today is off: one literal, every value but choices null. */
    private fun offToday(vararg rows: JSONObject) = JSONObject()
        .put("teamKey", JSONObject.NULL).put("label", JSONObject.NULL).put("color", JSONObject.NULL)
        .put("choices", JSONArray().apply { rows.forEach { put(it) } })

    @Test
    fun absentKeyMeansAnOlderWebBundleAndNoRow() {
        assertNull(EventThemeState.fromThemePayload(payload(ABSENT)))
    }

    @Test
    fun nullMeansNoFollowedTeamPlaysAndNoRow() {
        assertNull(EventThemeState.fromThemePayload(payload(null)))
    }

    @Test
    fun oneTeamWithNoChoicesListIsAToggleNotAChooser() {
        val parsed = EventThemeState.fromThemePayload(payload(team("florida-gators", "Florida Gators")))
        assertNotNull(parsed)
        val s = parsed!!
        assertEquals("florida-gators", s.current?.teamKey)
        assertEquals("Florida Gators", s.current?.label)
        assertEquals(1, s.choices.size)
        assertFalse(s.isChooser)
        assertFalse(s.isOff)
    }

    @Test
    fun twoContendersMakeAChooserInThePayloadsOrder() {
        val gd = team("florida-gators", "Florida Gators", "#0021a5").put(
            "choices",
            JSONArray()
                .put(team("florida-gators", "Florida Gators", "#0021a5", "3:30 PM"))
                .put(team("tbu-charlie", "TBU — Charlie", null, "9:00 AM"))
        )
        val s = EventThemeState.fromThemePayload(payload(gd))!!
        assertTrue(s.isChooser)
        assertEquals(listOf("florida-gators", "tbu-charlie"), s.choices.map { it.teamKey })
        assertEquals("9:00 AM", s.choices[1].kickoffLabel)
        assertNull("no colour is null, not a string", s.choices[1].color)
    }

    /** A list that omitted the painted team would offer every way out except back to the screen. */
    @Test
    fun thePaintedTeamIsAlwaysOfferedEvenWhenTheListOmitsIt() {
        val gd = team("florida-gators", "Florida Gators").put(
            "choices", JSONArray().put(team("michigan-wolverines", "Michigan Wolverines"))
        )
        val s = EventThemeState.fromThemePayload(payload(gd))!!
        assertEquals(listOf("florida-gators", "michigan-wolverines"), s.choices.map { it.teamKey })
    }

    // ── Off today, teams still playing (John, 2026-09-13) ───────────────────────────────────────────

    @Test
    fun `🔴 off today with two teams keeps the row - nothing painted, both offered, the chooser opens`() {
        ShadowLog.clear()
        val s = EventThemeState.fromThemePayload(payload(offToday(
            team("new-york-giants", "New York Giants", "#0b2265", "8:20 PM"),
            team("tampa-bay-buccaneers", "Tampa Bay Buccaneers", "#d50a0a", "1:00 PM"),
        )))
        assertNotNull("teamKey:null WITH rows is off today, not a fault - the row must stay so the household can switch back", s)
        assertTrue(s!!.isOff)
        assertNull(s.current)
        assertEquals(listOf("new-york-giants", "tampa-bay-buccaneers"), s.choices.map { it.teamKey })
        assertTrue(
            "an ordinary off day must not log DROP (O, s196): ${ShadowLog.getLogsForTag("EventThemeState").map { it.msg }}",
            ShadowLog.getLogsForTag("EventThemeState").none { it.msg.startsWith("DROP") }
        )
    }

    @Test
    fun `off today with one team is still a state - nothing painted, that team offered`() {
        val s = EventThemeState.fromThemePayload(payload(offToday(team("new-york-giants", "New York Giants"))))!!
        assertTrue(s.isOff)
        assertFalse(s.isChooser)
        assertEquals(listOf("new-york-giants"), s.choices.map { it.teamKey })
    }

    @Test
    fun `no teamKey and no rows is still a DROP and no row`() {
        ShadowLog.clear()
        assertNull(EventThemeState.fromThemePayload(payload(offToday())))
        assertTrue(ShadowLog.getLogsForTag("EventThemeState").any { it.msg.startsWith("DROP") })
    }

    @Test
    fun jsonNullIsNotATeamCalledNull() {
        assertNull("a null teamKey with no rows is no row", EventThemeState.fromThemePayload(payload(team(null, "Ghost"))))
        val s = EventThemeState.fromThemePayload(
            payload(JSONObject().put("teamKey", "florida-gators").put("label", JSONObject.NULL))
        )!!
        assertEquals(EventThemeState.FALLBACK_LABEL, s.current?.label)
    }

    @Test
    fun `🔴 an unlabelled row reads Your team - not Today's team, since the chooser lists the next 7 days`() {
        // A4 (plan 214ff3a13; wording structure approved by O -33, "Your team" is A's recommendation pending
        // John): a chooser row can now be a game later in the week, so "Today's team" would be false.
        val s = EventThemeState.fromThemePayload(payload(JSONObject().put("teamKey", "kansas-city-chiefs")))!!
        assertEquals("Your team", s.current?.label)
    }

    @Test
    fun anUnreadableChoiceIsSkippedNotFatal() {
        val gd = team("florida-gators", "Florida Gators").put(
            "choices", JSONArray().put("not an object").put(team(null)).put(team("tbu-charlie", "Charlie"))
        )
        val s = EventThemeState.fromThemePayload(payload(gd))!!
        assertEquals(listOf("florida-gators", "tbu-charlie"), s.choices.map { it.teamKey })
    }

    @Test
    fun aNonObjectGameDayHidesTheRow() {
        assertNull(EventThemeState.fromThemePayload(payload("florida-gators")))
    }

    private companion object {
        val ABSENT = Any()
    }
}
