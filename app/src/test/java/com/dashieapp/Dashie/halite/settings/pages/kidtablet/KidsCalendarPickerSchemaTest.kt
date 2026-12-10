package com.dashieapp.Dashie.halite.settings.pages.kidtablet

import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarEligibility
import com.dashieapp.Dashie.halite.kidcalendar.KidCalendarPerms
import com.dashieapp.Dashie.halite.settings.data.CalendarInfo
import com.dashieapp.Dashie.halite.settings.data.FamilyMember
import com.dashieapp.Dashie.halite.settings.schema.SchemaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** KIDCAL3 piece 8: the Kids "Calendars" picker's rows and chips (mock-up XKBuSCyvqyxU1gvQBZqk7x v11). */
class KidsCalendarPickerSchemaTest {

    private fun kid(id: String, name: String, own: List<String>) = FamilyMember(id = id, fullName = name, nickname = null,
        relationship = "child", assignedColor = "#fff", avatarUrl = null, notes = null, assignedCalendars = own, deviceLinked = false,
        deviceName = null, devicePlatform = null, inviteCode = null, invitePending = false, gpsEnabled = false, linkedEmail = null,
        linkedAuthUserId = null, haPersonEntityId = null, maUserId = null, haAvatarUrl = null)
    private fun cal(id: String) = CalendarInfo(prefixedId = id, rawId = id, summary = id, backgroundColor = "#000", isActive = true)
    private val cals = listOf(cal("family"), cal("soccer"), cal("dad"), cal("mom"))
    private val winston = kid("w", "Winston", listOf("family", "soccer"))

    // Counts resolve through modeOf, so ABSENT entries count as their default. Mutation: count only explicit entries => red.
    @Test fun `chips - page off, all shown, and his events only, and what a parent changed`() {
        assertEquals("Calendar page off", KidsCalendarPickerSchema.chip(KidCalendarPerms(page = false), winston, cals))
        // "Say what he sees" (John 11-19): the default once, then only what a parent changed.
        assertEquals("Winston's events only", KidsCalendarPickerSchema.chip(KidCalendarPerms(), winston, cals))
        assertEquals("Winston's events · 1 in full", KidsCalendarPickerSchema.chip(KidCalendarPerms(visibility = mapOf("mom" to "show")), winston, cals))
        assertEquals("Winston's events · 1 hidden",
            KidsCalendarPickerSchema.chip(KidCalendarPerms(visibility = mapOf("mom" to "hide")), winston, cals))
        assertEquals("Winston's events · 1 in full · 1 hidden",
            KidsCalendarPickerSchema.chip(KidCalendarPerms(visibility = mapOf("dad" to "show", "family" to "hide")), winston, cals))
        assertEquals("1 hidden", KidsCalendarPickerSchema.chip(KidCalendarPerms(visibility = mapOf("dad" to "show", "mom" to "hide")), winston, cals))
        assertEquals("All shown", KidsCalendarPickerSchema.chip(KidCalendarPerms(visibility = mapOf("dad" to "show", "mom" to "show")), winston, cals))
        assertNull("no calendars loaded: no chip rather than a wrong one", KidsCalendarPickerSchema.chip(KidCalendarPerms(), winston, emptyList()))
    }

    // D-683: an untaggable (read-only) feed defaults to SHOW and is not "a parent change" - the web's picksSummaryOf split
    // (free = own || !taggable). Mutation: count `full` without the taggable term => "1 in full" here and red.
    @Test fun `chips - an untaggable feed on its default show is not counted as in full`() {
        val five = cals + cal("aunt")
        val elig = KidCalendarEligibility(ownCalendarIds = setOf("family", "soccer"), taggable = mapOf("mom" to false))
        // dad + aunt are tagged by default; mom (untaggable) shows by default and is NOT a parent's change.
        assertEquals("Winston's events only", KidsCalendarPickerSchema.chip(KidCalendarPerms(), winston, five, elig))
        assertEquals("a TAGGABLE calendar shown in full still counts", "Winston's events · 1 in full",
            KidsCalendarPickerSchema.chip(KidCalendarPerms(visibility = mapOf("dad" to "show")), winston, five, elig))
    }

    // D-683: JS's own-calendar answer wins over assignedCalendars (row 284: OWN includes youth teams the kid plays on).
    @Test fun `chips - eligibility's own calendars replace assignedCalendars`() {
        val elig = KidCalendarEligibility(ownCalendarIds = setOf("family", "soccer", "dad"), taggable = emptyMap())
        // dad is now OWN, so an explicit show on it is the default, not "in full".
        assertEquals("Winston's events only", KidsCalendarPickerSchema.chip(KidCalendarPerms(visibility = mapOf("dad" to "show")), winston, cals, elig))
    }

    @Test fun `rows - one per kid, each opening that kid's screen - loading and no-kids say so`() {
        val layla = kid("l", "Layla", emptyList())
        val s = KidsCalendarPickerSchema.create(listOf(winston, layla), cals, mapOf("w" to KidCalendarPerms()), loading = false)
        val rows = s.sections.single().items.map { it as SchemaItem.Navigation }
        assertEquals(listOf("Winston", "Layla"), rows.map { it.label })
        assertEquals(listOf("ext:kids_calendar_kid:w", "ext:kids_calendar_kid:l"), rows.map { it.navigateTo })
        assertEquals(listOf("Winston's events only", null), rows.map { it.sublabel })
        assertEquals("kidscal_loading", KidsCalendarPickerSchema.create(emptyList(), cals, emptyMap(), loading = true).sections.single().items.single().id)
        assertEquals("kidscal_none", KidsCalendarPickerSchema.create(emptyList(), cals, emptyMap(), loading = false).sections.single().items.single().id)
    }
}
