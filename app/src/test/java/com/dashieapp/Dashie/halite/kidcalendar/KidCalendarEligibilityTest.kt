package com.dashieapp.Dashie.halite.kidcalendar

import com.dashieapp.Dashie.halite.settings.data.CalendarInfo
import com.dashieapp.Dashie.halite.settings.data.FamilyMember
import com.dashieapp.Dashie.halite.settings.schemas.KidCalendarPageSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** D-683, contracts row 284: reading JS's eligibility answer, and the native page offering "Only <kid>'s" from it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidCalendarEligibilityTest {

    // Every non-answer is null (= today's rule). Mutation: answer an object with no ownCalendarIds as EMPTY eligibility =>
    // every calendar would read NOT own, so an own calendar would grow an "Only" choice; the last case reds.
    @Test fun `every kind of non-answer is null`() {
        for (raw in listOf(null, "", "null", KidCalendarEligibility.ABSENT, "error:boom", "{not json", "[]", """{"taggable":{}}""")) {
            assertNull("raw=$raw", KidCalendarEligibility.parse(raw))
        }
    }

    @Test fun `an answer is read as JS gave it - absent from taggable means taggable`() {
        val e = KidCalendarEligibility.parse("""{"ownCalendarIds":["g-own","",7],"taggable":{"g-sport":false,"g-mom":true,"g-odd":"no"}}""")!!
        assertEquals(setOf("g-own", "7"), e.ownCalendarIds)
        assertFalse(e.taggableOf("g-sport"))
        assertTrue(e.taggableOf("g-mom"))
        assertTrue("a non-boolean value is not an answer", e.taggableOf("g-odd"))
        assertTrue("absent => taggable (row 284)", e.taggableOf("g-never-listed"))
    }

    private fun kid(own: List<String>) = FamilyMember(id = "w", fullName = "Winston", nickname = null, relationship = "child",
        assignedColor = "#fff", avatarUrl = null, notes = null, assignedCalendars = own, deviceLinked = false, deviceName = null,
        devicePlatform = null, inviteCode = null, invitePending = false, gpsEnabled = false, linkedEmail = null,
        linkedAuthUserId = null, haPersonEntityId = null, maUserId = null, haAvatarUrl = null)
    private fun cal(id: String) = CalendarInfo(prefixedId = id, rawId = id, summary = id, backgroundColor = "#000", isActive = true)
    private fun optionsOf(cal: String, member: FamilyMember, e: KidCalendarEligibility?) =
        KidCalendarPageSchema.calendarRow(cal(cal), member, e).options.map { it.value }

    // John 11-23: "Let's make read-only accounts shown by default" + "a sports team that has been designated to that kid
    // should only have the shown/hidden option". Mutation: drop `&& taggable` in calendarRow => the sport row offers tagged.
    @Test fun `the page offers Only-kid's only on a calendar that is neither own nor untaggable`() {
        val e = KidCalendarEligibility(ownCalendarIds = setOf("team"), taggable = mapOf("sport" to false))
        val w = kid(own = emptyList())
        assertEquals("an untaggable feed", listOf("show", "hide"), optionsOf("sport", w, e))
        assertEquals("own per JS (a youth team), though not in assignedCalendars", listOf("show", "hide"), optionsOf("team", w, e))
        assertEquals("CONTROL: an ordinary shared calendar keeps all three", listOf("show", "tagged", "hide"), optionsOf("mom", w, e))
    }

    @Test fun `with no eligibility the page keeps today's rule`() {
        val w = kid(own = listOf("family"))
        assertEquals(listOf("show", "hide"), optionsOf("family", w, null))
        assertEquals(listOf("show", "tagged", "hide"), optionsOf("sport", w, null))
    }
}
