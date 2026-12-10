package com.dashieapp.Dashie.halite.kidcalendar

import com.dashieapp.Dashie.halite.settings.data.CalendarInfo
import com.dashieapp.Dashie.halite.settings.data.FamilyMember
import com.dashieapp.Dashie.halite.settings.schemas.KidCalendarPageSchema
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * N9 piece 8 (KS 2026-10-12). Contracts row 206: the Kotlin values are the JS list, read from the staging clone's
 * `js/shared/kid-tablet/kid-calendar-modes.js` when it sits beside this repo (HouseholdPinStoreTest's pattern).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidCalendarPermsTest {

    private fun reply(map: String, defaulted: Boolean = false, page: Boolean = true, tagged: Boolean = true) = JSONObject(
        """{"success":true,"defaulted":$defaulted,"permissions":{"cal_page":$page,"cal_tagged":$tagged,"cal_visibility":$map}}"""
    )

    @Test
    fun `the Kotlin values are the JS list (contracts row 206)`() {
        val js = listOf("../dashieapp_staging", "../../projects/dashieapp_staging", System.getProperty("user.home") + "/projects/dashieapp_staging")
            .map { File(it, "js/shared/kid-tablet/kid-calendar-modes.js") }.firstOrNull { it.exists() }
        val jsModes = js?.readText()?.let { Regex("""CAL_VISIBILITY_MODES = Object\.freeze\(\[([^\]]*)\]\)""").find(it)?.groupValues?.get(1) }
            ?.split(",")?.map { it.trim().trim('\'', '"') }
        assertEquals(jsModes ?: listOf("show", "hide"), KidCalendarPerms.MODES)
    }

    // KIDCAL3 contracts row 206: Kotlin modeOf answers every case in the ONE table the JS rule (kid-calendar-mode.js) is
    // tested against. Mutation: change modeOf's default => red here AND nowhere in JS, which is the drift this catches.
    @Test
    fun `modeOf answers every case in the shared table js-shared-kid-tablet-kid-calendar-mode-cases-json`() {
        val home = System.getProperty("user.home")
        val table = listOf("../dashieapp_staging", "../../projects/dashieapp_staging", "$home/projects/dashieapp_staging", "$home/projects/worktrees/ks-web")
            .map { File(it, "js/shared/kid-tablet/kid-calendar-mode.cases.json") }.firstOrNull { it.exists() }
        assertTrue("no kid-calendar-mode.cases.json beside this repo - the gate cannot run (pull dashieapp_staging dev)", table != null)
        val cases = JSONObject(table!!.readText()).getJSONArray("cases")
        assertTrue("the table read no cases", cases.length() >= 10)
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val map = c.getJSONObject("map")
            val p = KidCalendarPerms.fromReply(JSONObject().put("permissions", JSONObject().put("cal_visibility", map)))!!
            // taggable comes FROM THE TABLE (JS's expectations, row 206), absent => true; Kotlin holds no expected values of its own.
            assertEquals(c.toString(), c.getString("expect"), p.modeOf(c.getString("id"), c.getBoolean("assigned"), c.optBoolean("taggable", true)))
        }
    }

    // KIDCAL3: the same rule as kid-calendar-scope.js applyKidHide. Mutation: absent -> SHOW for an unassigned calendar => red.
    @Test
    fun `modeOf - hide wins, own calendars are show or hide, absent and unknown non-own calendars are tagged`() {
        val p = KidCalendarPerms.fromReply(reply("""{"a":"hide","b":"show","t":"tagged","r":"mine","own_t":"tagged"}"""))!!
        assertEquals(mapOf("a" to "hide", "b" to "show", "t" to "tagged", "own_t" to "tagged"), p.visibility)   // retired 'mine' dropped
        assertEquals("hide", p.modeOf("a", assigned = true))
        assertEquals("show", p.modeOf("b", assigned = false))
        assertEquals("tagged", p.modeOf("t", assigned = false))
        assertEquals("show", p.modeOf("own_t", assigned = true))
        assertEquals("tagged", p.modeOf("zz", assigned = false))
        assertEquals("show", p.modeOf("zz", assigned = true))
        assertEquals("tagged", p.modeOf("r", assigned = false))
        assertEquals(setOf("a"), p.hidden)
    }

    // D-683 (O, 11-23): an explicit "Shown" on an UNTAGGABLE feed is STORED, so the parent's choice survives the feed
    // later becoming taggable. Mutation: key defaultFor on taggable too => the entry is dropped and this reds.
    @Test
    fun `an explicit show on an untaggable feed survives the feed becoming taggable`() {
        val p = KidCalendarPerms.fromReply(reply("{}"))!!.withMode("sport", "show", assigned = false, taggable = false)
        assertEquals("stored, not dropped as a default", "show", p.visibility["sport"])
        assertEquals("show", p.modeOf("sport", assigned = false, taggable = false))
        assertEquals("the flip: still show once taggable", "show", p.modeOf("sport", assigned = false, taggable = true))
    }

    // D-683: an untaggable feed has no "Only <kid>'s", so a forged tagged is stored as show, and an absent entry reads show.
    @Test
    fun `an untaggable feed is show or hide only - absent reads show, a forged tagged is stored as show`() {
        val empty = KidCalendarPerms.fromReply(reply("{}"))!!
        assertEquals("show", empty.modeOf("sport", assigned = false, taggable = false))
        assertEquals("CONTROL: a taggable non-own calendar still defaults to tagged", "tagged", empty.modeOf("sport", assigned = false))
        assertEquals("show", empty.withMode("sport", "tagged", assigned = false, taggable = false).visibility["sport"])
        assertEquals("hide", empty.withMode("sport", "hide", assigned = false, taggable = false).modeOf("sport", false, false))
    }

    @Test
    fun `defaulted is carried as its own fact, and a reply with no permissions is null (a failure, not an empty success)`() {
        assertTrue(KidCalendarPerms.fromReply(reply("{}", defaulted = true))!!.defaulted)
        assertNull(KidCalendarPerms.fromReply(JSONObject("""{"success":true}""")))
    }

    // Mutation: always write the entry (never drop a default) => the first assert reds.
    @Test
    fun `the map sent holds only non-default entries - a calendar's default is never written in`() {
        val p = KidCalendarPerms()
            .withMode("work", "hide", assigned = false)
            .withMode("school", "show", assigned = false)
            .withMode("soccer", "show", assigned = true)      // own + show = its default: not written
            .withMode("dad", "tagged", assigned = false)      // unassigned + tagged = its default: not written
            .withMode("work", "tagged", assigned = false)     // back to default: the hide entry goes
        assertEquals(listOf("school"), p.visibilityJson().keys().asSequence().toList())
        assertEquals("show", p.visibilityJson().getString("school"))
        assertEquals("hide", KidCalendarPerms().withMode("soccer", "hide", assigned = true).visibilityJson().getString("soccer"))
        // 🔑 No writer ever sends 'tagged' (the server takes show|hide): on a non-own calendar it IS the default (deleted);
        // an own calendar has no such choice, and a forged one reads as show. Mutation: drop the own-calendar coercion => red.
        assertFalse(KidCalendarPerms().withMode("soccer", "tagged", assigned = true).visibilityJson().toString().contains("tagged"))
        assertFalse(KidCalendarPerms(visibility = mapOf("x" to "hide")).withMode("x", "tagged", assigned = false).visibilityJson().toString().contains("tagged"))
    }

    // KIDCAL3: one inline Choice per calendar. Mutation: offer "Only <kid>'s" on an own calendar => red.
    @Test
    fun `rows - three choices on a parent's calendar, two on the kid's own, and the own one says so`() {
        val bart = FamilyMember(id = "bart", fullName = "Bart", nickname = null, relationship = "child", assignedColor = "#fff",
            avatarUrl = null, notes = null, assignedCalendars = listOf("primary-family"), deviceLinked = false, deviceName = null,
            devicePlatform = null, inviteCode = null, invitePending = false, gpsEnabled = false, linkedEmail = null,
            linkedAuthUserId = null, haPersonEntityId = null, maUserId = null, haAvatarUrl = null)
        val cal = { id: String -> CalendarInfo(prefixedId = id, rawId = id, summary = id, backgroundColor = "#000", isActive = true) }
        val work = KidCalendarPageSchema.calendarRow(cal("primary-work"), bart)
        assertEquals(listOf("show" to "Shown", "tagged" to "Only Bart's", "hide" to "Hidden"), work.options.map { it.value to it.label })
        assertNull(work.sublabel)
        assertEquals(KidCalendarPageSchema.keyMode("primary-work"), work.settingKey)
        val own = KidCalendarPageSchema.calendarRow(cal("primary-family"), bart)
        assertEquals(listOf("show", "hide"), own.options.map { it.value })
        assertEquals("Bart's own calendar", own.sublabel)
        assertFalse(KidCalendarPerms.MODES.contains("tagged"))   // readers-first: joins with the edge handler, last
    }
}
