package com.dashieapp.Dashie.halite.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * [DailyWindow.nextBoundary] (KS, for the kid lock B2; BW reviews). The gate is PARITY with [DailyWindow.contains]:
 * for every minute of a span, nextBoundary(now) must equal the first later minute at which contains() flips, found
 * by brute force. So the boundary rule is never a second statement of the window rule.
 *
 * Covered: plain and cross-midnight windows, selected days (incl. a single day and a weekend), the day/week
 * rollover, both edges in each direction (last minute inside, first minute outside), a `now` with seconds, and both
 * 2026 DST changes in America/New_York.
 */
class DailyWindowNextBoundaryTest {

    private val zone = ZoneId.of("America/New_York")
    private fun at(date: String, time: String): ZonedDateTime =
        ZonedDateTime.of(LocalDate.parse(date), LocalTime.parse(time), zone)

    private val fri = setOf(DayOfWeek.FRIDAY)
    private val weekend = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    private val schoolNights = setOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY)

    private val windows = listOf(
        DailyWindow.parse("19:30", "07:00")!!,
        DailyWindow.parse("19:30", "07:00", fri)!!,
        DailyWindow.parse("19:30", "07:00", schoolNights)!!,
        DailyWindow.parse("08:00", "15:00")!!,
        DailyWindow.parse("08:00", "15:00", weekend)!!,
        DailyWindow.parse("00:00", "06:00", fri)!!,
        DailyWindow.parse("23:59", "00:01")!!,
        DailyWindow.parse("01:30", "02:30")!!, // inside both DST changes' odd hour
    )

    /** Brute force: minute instants from [from] for [days] days, then for each the next minute where contains flips. */
    private fun assertParity(w: DailyWindow, from: ZonedDateTime, days: Long) {
        val horizon = days + 9 // nextBoundary looks up to a week ahead; scan past that so "no flip" is real
        val minutes = generateSequence(from) { it.plusMinutes(1) }.takeWhile { it.isBefore(from.plusDays(horizon)) }.toList()
        val inside = minutes.map { w.contains(it) }
        val nextFlip = arrayOfNulls<ZonedDateTime>(minutes.size)
        for (i in minutes.indices.reversed()) {
            if (i + 1 >= minutes.size) continue
            nextFlip[i] = if (inside[i + 1] != inside[i]) minutes[i + 1] else nextFlip[i + 1]
        }
        val checked = minutes.indices.filter { minutes[it].isBefore(from.plusDays(days)) }
        for (i in checked) {
            val now = minutes[i]
            assertEquals("${w.describe(now)} at $now", nextFlip[i]?.toInstant(), w.nextBoundary(now)?.toInstant())
            // A now with seconds has the same next flip as its minute (all boundaries are whole minutes).
            assertEquals("seconds at $now", nextFlip[i]?.toInstant(), w.nextBoundary(now.plusSeconds(30))?.toInstant())
        }
    }

    @Test
    fun `parity with contains, every minute of a week incl the weekend rollover`() {
        for (w in windows) assertParity(w, at("2026-10-08", "00:00"), 7) // Thu .. Wed
    }

    @Test
    fun `parity across both 2026 DST changes`() {
        for (w in windows) {
            assertParity(w, at("2026-03-07", "12:00"), 2) // spring forward Sun 2026-03-08 02:00 -> 03:00
            assertParity(w, at("2026-10-31", "12:00"), 2) // fall back Sun 2026-11-01 02:00 -> 01:00
        }
    }

    @Test
    fun `the edges by name - last minute inside, first minute outside, both directions`() {
        val w = DailyWindow.parse("19:30", "07:00", fri)!!                      // Fri 19:30 -> Sat 07:00
        assertEquals(at("2026-10-09", "19:30"), w.nextBoundary(at("2026-10-09", "19:29"))) // outside -> start
        assertEquals(at("2026-10-10", "07:00"), w.nextBoundary(at("2026-10-09", "19:30"))) // first inside -> end
        assertEquals(at("2026-10-10", "07:00"), w.nextBoundary(at("2026-10-10", "06:59"))) // last inside -> end
        assertEquals(at("2026-10-16", "19:30"), w.nextBoundary(at("2026-10-10", "07:00"))) // first outside -> next Fri
        assertEquals(at("2026-10-16", "19:30"), w.nextBoundary(at("2026-10-10", "19:30"))) // Sat night is NOT inside
    }

    @Test
    fun `no boundary for an empty window or no days`() {
        assertNull(DailyWindow.parse("07:00", "07:00")!!.nextBoundary(at("2026-10-09", "12:00")))
        assertNull(DailyWindow.parse("19:30", "07:00", emptySet())!!.nextBoundary(at("2026-10-09", "12:00")))
    }
}
