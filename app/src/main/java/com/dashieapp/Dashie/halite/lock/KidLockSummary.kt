package com.dashieapp.Dashie.halite.lock

import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The kid lock in words (B2 step 5, KS), for the Control Center row AND the kid chip: the chip shows
 * `stateJson().summary`, so the two can never word the same state differently. Pure.
 *
 *   Locked · Locked until 7:00 AM · Unlocked · 12 min left · Unlocked until 9:30 PM · Unlocked · locks at 7:30 PM
 *   Off · Schedule unreadable - fix it on your phone
 */
object KidLockSummary {
    private const val MINUTES_SHOWN_BELOW = 60L

    /**
     * The kid chip's short form (mock-up: "🔒 until 7:00 AM", "🔓 12 min left"): the words after the icon, "" = no chip
     * (lock off, not a kid tablet, unreadable schedule - the Control Center row says that one).
     */
    fun chip(v: KidLockState.Verdict?, now: ZonedDateTime, use24h: Boolean = false): String {
        v ?: return ""
        return when (v.reason) {
            "always" -> "🔒 Locked"
            "schedule" -> v.next?.let { "🔒 until ${at(it, now, use24h)}" } ?: "🔒 Locked"
            "unlock-for" -> v.unlockedUntil?.atZone(now.zone)?.let { until ->
                val mins = minutesLeft(now, until)
                if (mins <= MINUTES_SHOWN_BELOW) "🔓 $mins min left" else "🔓 until ${at(until, now, use24h)}"
            } ?: "🔓"
            else -> ""
        }
    }

    /** Rounded UP: 11:59 left reads as 12, and exactly 12:00 also as 12 (a bare "+ 1" read it as 13). */
    private fun minutesLeft(now: ZonedDateTime, until: ZonedDateTime) = (Duration.between(now, until).seconds.coerceAtLeast(0) + 59) / 60

    fun of(v: KidLockState.Verdict?, now: ZonedDateTime, use24h: Boolean = false): String {
        v ?: return ""
        return when (v.reason) {
            "always" -> "Locked"
            "schedule" -> v.next?.let { "Locked until ${at(it, now, use24h)}" } ?: "Locked"
            "unlock-for" -> v.unlockedUntil?.atZone(now.zone)?.let { until ->
                val mins = minutesLeft(now, until)
                if (mins <= MINUTES_SHOWN_BELOW) "Unlocked · $mins min left" else "Unlocked until ${at(until, now, use24h)}"
            } ?: "Unlocked"
            "outside-window" -> v.next?.let { "Unlocked · locks at ${at(it, now, use24h)}" } ?: "Unlocked"
            "never" -> "Off"
            "bad-schedule" -> "Schedule unreadable - fix it on your phone"
            else -> ""
        }
    }

    /** "7:00 AM" within the next 24 hours; "Fri 7:30 PM" further out. */
    fun at(t: ZonedDateTime, now: ZonedDateTime, use24h: Boolean): String {
        val time = t.withZoneSameInstant(now.zone)
        val clock = DateTimeFormatter.ofPattern(if (use24h) "H:mm" else "h:mm a", Locale.US).format(time)
        return if (time.isBefore(now.plusHours(24))) clock
        else DateTimeFormatter.ofPattern("EEE", Locale.US).format(time) + " " + clock
    }
}
