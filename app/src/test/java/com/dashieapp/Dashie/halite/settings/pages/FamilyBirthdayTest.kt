package com.dashieapp.Dashie.halite.settings.pages

import com.dashieapp.Dashie.halite.settings.data.FamilyMember
import com.dashieapp.Dashie.halite.settings.schema.wiring.ConnectionSettingsWiring.FamilyEditState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Family → Edit → Birthday (Y, 2026-11-16; John: "Happy Birthday Dad"). The birthday theme matches a calendar birthday to
 * the member whose saved birth_date falls on it, so these pin what is read, what is shown, and when a save may CLEAR it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FamilyBirthdayTest {
    private fun member(extra: String) =
        FamilyMember.fromJson(JSONObject("""{"id":"m1","full_name":"John Lerch","nickname":"Dad"$extra}"""))

    @Test fun `birth_date is read as a day, and junk or null reads as not set`() {
        assertEquals("1978-11-16", member(""","birth_date":"1978-11-16"""").birthDate)
        assertEquals("1978-11-16", member(""","birth_date":"1978-11-16T00:00:00Z"""").birthDate)
        assertNull(member(""","birth_date":null""").birthDate)
        assertNull(member(""","birth_date":"soon"""").birthDate)
        assertNull("an older server that never sends it", member("").birthDate)
    }

    @Test fun `the row shows the date or Not set, and never throws on a bad value`() {
        assertEquals("Not set", FamilyBirthday.display(""))
        assertEquals("Not set", FamilyBirthday.display("1978-13-40"))
        assertTrue(FamilyBirthday.display("1978-11-16").contains("1978"))
    }

    @Test fun `a birthday change makes the form dirty, so Back asks before discarding it`() {
        FamilyEditState.loadFrom(member(""","birth_date":"1978-11-16""""))
        val snap = FamilyEditState.snapshot()
        assertFalse(FamilyEditState.isDirtyFrom(snap))
        FamilyEditState.birthDate = "1978-11-17"
        assertTrue(FamilyEditState.isDirtyFrom(snap))
    }

    @Test fun `loading remembers what the member had, so only a removal clears it`() {
        FamilyEditState.loadFrom(member(""))
        assertEquals("", FamilyEditState.loadedBirthDate)   // nothing loaded: a blank form must not send a clear
        FamilyEditState.loadFrom(member(""","birth_date":"1978-11-16""""))
        assertEquals("1978-11-16", FamilyEditState.loadedBirthDate)
        FamilyEditState.resetForNew()
        assertEquals("" to "", FamilyEditState.birthDate to FamilyEditState.loadedBirthDate)
    }
}
