package com.dashieapp.Dashie.halite.darkschedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Light/Dark Mode's pure clock (A, John 11-16). */
class DarkModeScheduleStateTest {

    private val zone = ZoneId.of("America/New_York")
    private fun at(day: Int, h: Int, m: Int) = ZonedDateTime.of(2026, 11, day, h, m, 0, 0, zone)

    @Test fun `overnight window - dark through the evening and the small hours, light from the light time`() {
        val evening = DarkModeScheduleState.evaluate("19:00", "07:00", at(16, 20, 0))!!
        assertTrue(evening.dark)
        assertEquals(at(16, 19, 0), evening.since)
        assertEquals(at(17, 7, 0), evening.next)

        val smallHours = DarkModeScheduleState.evaluate("19:00", "07:00", at(17, 6, 59))!!
        assertTrue(smallHours.dark)
        assertEquals(at(16, 19, 0), smallHours.since)

        val noon = DarkModeScheduleState.evaluate("19:00", "07:00", at(17, 12, 0))!!
        assertEquals(false, noon.dark)
        assertEquals(at(17, 7, 0), noon.since)
        assertEquals(at(17, 19, 0), noon.next)
    }

    @Test fun `a boundary minute belongs to the mode it starts, and next is strictly after now`() {
        val v = DarkModeScheduleState.evaluate("19:00", "07:00", at(17, 7, 0))!!
        assertEquals(false, v.dark)
        assertEquals(at(17, 7, 0), v.since)
        assertEquals(at(17, 19, 0), v.next)
    }

    @Test fun `a daytime window that does not cross midnight`() {
        assertTrue(DarkModeScheduleState.evaluate("13:00", "15:00", at(16, 14, 0))!!.dark)
        assertEquals(false, DarkModeScheduleState.evaluate("13:00", "15:00", at(16, 16, 0))!!.dark)
        val morning = DarkModeScheduleState.evaluate("13:00", "15:00", at(16, 12, 0))!!
        assertEquals(false, morning.dark)
        assertEquals(at(15, 15, 0), morning.since)
    }

    @Test fun `unreadable or equal times give no verdict, never a throw`() {
        assertNull(DarkModeScheduleState.evaluate("", "07:00", at(16, 12, 0)))
        assertNull(DarkModeScheduleState.evaluate("25:00", "07:00", at(16, 12, 0)))
        assertNull(DarkModeScheduleState.evaluate("19:00", "19:00", at(16, 12, 0)))
        assertNotNull(DarkModeScheduleState.evaluate("7:00", "19:00", at(16, 12, 0)))   // a one-digit hour reads
    }

    @Test fun `the spring-forward gap does not throw and next stays in the future`() {
        // 2026-03-08 02:00 -> 03:00 in New York: a 02:30 dark time does not exist that day.
        val now = ZonedDateTime.of(2026, 3, 8, 1, 0, 0, 0, zone)
        val v = DarkModeScheduleState.evaluate("02:30", "07:00", now)!!
        assertTrue(v.next.isAfter(now))
    }
}
