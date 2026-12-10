package com.dashieapp.Dashie.halite.darkschedule

import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Pure: given the two times and the clock, which mode the schedule says it is, since when, and when it next switches.
 * The window may cross midnight (dark 19:00 → light 07:00 is the usual case) or not (dark 13:00 → light 15:00).
 */
object DarkModeScheduleState {

    /** [since] = the boundary that put the schedule in [dark]; [next] = the following boundary, strictly after now. */
    data class Verdict(val dark: Boolean, val since: ZonedDateTime, val next: ZonedDateTime)

    /** 'HH:mm' → time, or null for anything else (a bad stored value must not throw on the boot path). */
    fun parse(hhmm: String): LocalTime? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(hhmm.trim()) ?: return null
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }

    /** null when a time is unreadable, or both are the same time (no window: neither mode would ever end). */
    fun evaluate(darkAt: String, lightAt: String, now: ZonedDateTime): Verdict? {
        val d = parse(darkAt) ?: return null
        val l = parse(lightAt) ?: return null
        if (d == l) return null
        val lastDark = lastAt(d, now)
        val lastLight = lastAt(l, now)
        val dark = lastDark.isAfter(lastLight)
        val next = nextAt(d, now).let { nd -> nextAt(l, now).let { nl -> if (nd.isBefore(nl)) nd else nl } }
        return Verdict(dark, if (dark) lastDark else lastLight, next)
    }

    /** The latest occurrence of [t] at or before [now]. */
    private fun lastAt(t: LocalTime, now: ZonedDateTime): ZonedDateTime {
        val today = now.with(t).withSecond(0).withNano(0)
        return if (today.isAfter(now)) today.minusDays(1) else today
    }

    /** The first occurrence of [t] strictly after [now]. */
    private fun nextAt(t: LocalTime, now: ZonedDateTime): ZonedDateTime {
        val today = now.with(t).withSecond(0).withNano(0)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }
}
