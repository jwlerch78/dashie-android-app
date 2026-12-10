package com.dashieapp.Dashie.halite.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * [DailyWindow] is the shared "inside [start, end) on these days" for the sleep schedule and kidLock.
 *
 * The PARITY leg is the instrument for the extraction: the sleep scheduler's old arithmetic is kept below
 * VERBATIM, and must agree with [DailyWindow] at every minute of a day for every window in [PARITY_WINDOWS],
 * including start == end and cross-midnight, where the two are likeliest to drift.
 */
class DailyWindowTest {

    private val zone = ZoneId.of("America/New_York")

    /** 2026-10-09 is a Friday. */
    private fun at(date: String, time: String): ZonedDateTime =
        ZonedDateTime.of(LocalDate.parse(date), LocalTime.parse(time), zone)

    /** The pre-extraction `SleepWakeScheduler.isInSleepWindow()` body, verbatim except `now` is passed in. */
    private fun legacyIsInSleepWindow(sleepTime: String, wakeTime: String, nowMin: Int): Boolean {
        val sleepParts = sleepTime.split(":").mapNotNull { it.toIntOrNull() }
        val wakeParts = wakeTime.split(":").mapNotNull { it.toIntOrNull() }
        if (sleepParts.size != 2 || wakeParts.size != 2) return false
        val sleepMin = sleepParts[0] * 60 + sleepParts[1]
        val wakeMin = wakeParts[0] * 60 + wakeParts[1]
        if (sleepMin == wakeMin) return false
        return if (sleepMin > wakeMin) {
            nowMin >= sleepMin || nowMin < wakeMin
        } else {
            nowMin >= sleepMin && nowMin < wakeMin
        }
    }

    @Test
    fun `parity with the old sleep arithmetic at every minute of a day`() {
        val day = LocalDate.parse("2026-10-09")
        var compared = 0
        for ((s, e) in PARITY_WINDOWS) {
            val w = DailyWindow.parse(s, e)!!
            for (m in 0 until 24 * 60) {
                val now = ZonedDateTime.of(day, LocalTime.of(m / 60, m % 60), zone)
                assertEquals("window $s-$e at minute $m", legacyIsInSleepWindow(s, e, m), w.contains(now))
                compared++
            }
        }
        // Control on the instrument itself: the loop really ran over every window and minute.
        assertEquals(PARITY_WINDOWS.size * 1440, compared)
    }

    @Test
    fun `the parity set really exercises both outcomes, so agreement is not vacuous`() {
        // If every window were empty, old and new would agree trivially (both always false).
        val day = LocalDate.parse("2026-10-09")
        val outcomes = PARITY_WINDOWS.flatMap { (s, e) ->
            val w = DailyWindow.parse(s, e)!!
            (0 until 1440).map { w.contains(ZonedDateTime.of(day, LocalTime.of(it / 60, it % 60), zone)) }
        }.toSet()
        assertEquals(setOf(true, false), outcomes)
    }

    @Test
    fun `boundaries - start inclusive, end exclusive, across midnight`() {
        val w = DailyWindow.parse("22:00", "07:00")!!
        assertFalse(w.contains(at("2026-10-09", "21:59")))
        assertTrue(w.contains(at("2026-10-09", "22:00")))
        assertTrue(w.contains(at("2026-10-10", "00:00")))
        assertTrue(w.contains(at("2026-10-10", "06:59")))
        assertFalse(w.contains(at("2026-10-10", "07:00")))
    }

    @Test
    fun `start equal to end is an empty window`() {
        val w = DailyWindow.parse("12:00", "12:00")!!
        assertFalse(w.contains(at("2026-10-09", "12:00")))
        assertFalse(w.contains(at("2026-10-09", "00:00")))
    }

    @Test
    fun `a cross-midnight window belongs to the day it STARTS`() {
        val fri = DailyWindow.parse("19:30", "07:00", setOf(DayOfWeek.FRIDAY))!!
        assertFalse("Thu night is not Friday's window", fri.contains(at("2026-10-08", "23:00")))
        assertFalse("Fri morning belongs to Thursday's window", fri.contains(at("2026-10-09", "06:00")))
        assertFalse(fri.contains(at("2026-10-09", "19:29")))
        assertTrue(fri.contains(at("2026-10-09", "19:30")))
        assertTrue("Sat early morning is still Friday's night", fri.contains(at("2026-10-10", "02:00")))
        assertFalse(fri.contains(at("2026-10-10", "07:00")))
        assertFalse("Sat night is not selected", fri.contains(at("2026-10-10", "20:00")))
    }

    @Test
    fun `a same-day window only on its selected days`() {
        val mon = DailyWindow.parse("09:00", "15:00", setOf(DayOfWeek.MONDAY))!!
        assertTrue(mon.contains(at("2026-10-12", "10:00")))
        assertFalse(mon.contains(at("2026-10-13", "10:00")))
    }

    @Test
    fun `no days means never inside`() {
        assertFalse(DailyWindow.parse("00:00", "23:59", emptySet())!!.contains(at("2026-10-09", "12:00")))
    }

    @Test
    fun `unreadable times are refused`() {
        for ((s, e) in listOf("" to "07:00", "7" to "07:00", "24:00" to "07:00", "07:60" to "08:00", "ab:cd" to "07:00", "22:00" to "")) {
            assertNull("$s-$e", DailyWindow.parse(s, e))
        }
        // and the forms the sleep scheduler always accepted still read
        assertEquals(LocalTime.of(7, 0), DailyWindow.parse("7:00", "9:30")!!.start)
    }

    @Test
    fun `day names use the existing lowercase three-letter encoding`() {
        assertEquals(DailyWindow.ALL_DAYS, DailyWindow.parseDays(null))
        assertEquals(emptySet<DayOfWeek>(), DailyWindow.parseDays(emptyList()))
        assertEquals(setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY), DailyWindow.parseDays(listOf("Fri", " mon ")))
        assertNull("a typo is refused, never a shorter schedule", DailyWindow.parseDays(listOf("mon", "fry")))
    }

    @Test
    fun `describe carries every input and the verdict`() {
        val d = DailyWindow.parse("19:30", "07:00", setOf(DayOfWeek.FRIDAY))!!.describe(at("2026-10-09", "19:42"))
        assertEquals("now=2026-10-09T19:42 tz=America/New_York window=19:30-07:00 days=fri → inside", d)
    }

    companion object {
        val PARITY_WINDOWS = listOf(
            "22:00" to "07:00",  // the sleep default, cross-midnight
            "19:30" to "07:00",  // the kidLock example
            "23:59" to "00:00",  // one-minute window across midnight
            "00:00" to "07:00",  // starts at midnight
            "07:00" to "22:00",  // same-day
            "9:15" to "9:16",    // one minute, no leading zero
            "12:00" to "12:00",  // start == end: empty
            "00:00" to "00:00",  // start == end at midnight
        )
    }
}
