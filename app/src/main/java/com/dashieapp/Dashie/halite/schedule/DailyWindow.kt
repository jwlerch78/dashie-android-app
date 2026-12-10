package com.dashieapp.Dashie.halite.schedule

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * "Is now inside [start, end) on these days?" — the ONE copy of daily-window arithmetic.
 *
 * Callers: the sleep schedule (`SleepWakeScheduler.isInSleepWindow`) and the kid-tablet lock (A2 `kidLock`,
 * KS). Seam rule 1: the cross-midnight case was solved once, in the field, in the sleep scheduler; a second
 * copy for the lock is the drift this file exists to prevent.
 *
 * Semantics:
 * - `start` is inclusive, `end` exclusive. `start == end` is an EMPTY window (never inside), which is what the
 *   sleep scheduler has always done.
 * - `start > end` crosses midnight (22:00 → 07:00).
 * - 🔑 **A window belongs to the day it STARTS.** `19:30-07:00 days={FRI}` is inside from Friday 19:30 to
 *   Saturday 07:00, and NOT on Saturday night. Deliberate, not an asymmetry to "fix":
 *   - it is how a person reads the setting: picking FRI and being locked on Thursday night is a bug report;
 *   - it is bedtime everywhere else: "Friday bedtime" is Friday night;
 *   - it is the only reading where the day you pick and the evening you experience are the same day.
 *   (O for John, 2026-10-08.)
 * - Times are WALL-CLOCK on the device's own zone, so 19:30 stays 19:30 across a DST change. A duration such as
 *   kidLock's `unlockedUntil` is an instant and does NOT belong in here.
 *
 * ⚠️ KNOWN HAZARD, deliberately NOT built against (John deferred it, 2026-10-08): the device clock is trusted
 * as-is; there is no network/trusted time anywhere in the app. During an unlocked window a child can open
 * Android Settings and move the clock so a lock window never arrives. For sleep that fails harmlessly; for a
 * lock it means the feature quietly does not exist. Deferred with it: fail-closed on an absurd clock,
 * reporting `auto_time` to the parent's phone, and server-clock skew detection. The plan's threat model is
 * John's own: "not something someone would ever hack". Revisit if that changes.
 */
data class DailyWindow(
    val start: LocalTime,
    val end: LocalTime,
    val days: Set<DayOfWeek> = ALL_DAYS,
) {
    /** True when [now] (wall clock, in its own zone) falls inside this window. */
    fun contains(now: ZonedDateTime): Boolean {
        if (start == end || days.isEmpty()) return false
        val t = now.toLocalTime()
        val today = now.dayOfWeek
        return if (start < end) {
            today in days && t >= start && t < end
        } else {
            // Crosses midnight: the evening half belongs to today, the morning half to YESTERDAY's window.
            (t >= start && today in days) || (t < end && today.minus(1) in days)
        }
    }

    /**
     * The first instant AFTER [now] at which [contains] changes its answer, or null when it never will (an empty
     * window, or no days). For a scheduler: arm one alarm here, and on it re-evaluate [contains] and re-arm
     * (kidLock B2, KS; the sleep scheduler keeps its own "next HH:mm" arithmetic).
     *
     * A boundary is a start or an end of the window of some day in [days]; a cross-midnight window's end falls on
     * the next date. Candidates are taken from yesterday to a week ahead (any boundary that can change the answer
     * lies within that), then the first one where [contains] actually flips is returned, so the rule stays
     * [contains]'s own and is not restated here. Wall clock in [now]'s zone. A boundary inside a DST GAP (02:30 on
     * spring-forward day does not exist) is the END of the gap (03:00), which is when [contains] actually flips;
     * `ZonedDateTime.of` would shift it a whole gap later (03:30), 30 minutes late. And a DST change is itself a
     * candidate: on fall-back the clock jumps 01:59 -> 01:00, so a 01:30-02:30 window is LEFT at the jump and entered
     * again at the second 01:30, a flip at no start or end. Both caught by the DST parity test.
     */
    fun nextBoundary(now: ZonedDateTime): ZonedDateTime? {
        if (start == end || days.isEmpty()) return null
        val inside = contains(now)
        val today = now.toLocalDate()
        val horizon = now.plusDays(9).toInstant()
        val dstChanges = generateSequence(now.zone.rules.nextTransition(now.toInstant())) { now.zone.rules.nextTransition(it.instant) }
            .takeWhile { it.instant.isBefore(horizon) }
            .map { it.instant.atZone(now.zone) }
        return ((-1L..8L).asSequence()
            .map { today.plusDays(it) }
            .filter { it.dayOfWeek in days }
            .flatMap { d ->
                wallClock(d, start, now.zone) + wallClock(if (start < end) d else d.plusDays(1), end, now.zone)
            } + dstChanges)
            .filter { it.isAfter(now) }
            .sorted()
            .firstOrNull { contains(it) != inside }
    }

    /**
     * The inputs and the answer on one line, for a caller's log
     * (e.g. `KIDLOCK: eval <describe>` → `now=2026-10-08T19:42 tz=America/New_York window=19:30-07:00 days=fri → inside`).
     * A wrong answer is then diagnosable from the log alone: the clock, the zone, the window and the days.
     */
    fun describe(now: ZonedDateTime): String {
        val dayList = if (days == ALL_DAYS) "all" else DAY_NAMES.filter { it.value in days }.keys.joinToString(",")
        val verdict = if (contains(now)) "inside" else "outside"
        return "now=${now.toLocalDateTime().withSecond(0).withNano(0)} tz=${now.zone.id} " +
            "window=${hhmm(start)}-${hhmm(end)} days=$dayList → $verdict"
    }

    companion object {
        val ALL_DAYS: Set<DayOfWeek> = DayOfWeek.values().toSet()

        /**
         * Day names as they already cross JS↔Kotlin: lowercase three-letter (`js/shared/chores-rewards/chore-utils.js`
         * `DAY_INDEX_TO_NAME`, chores' `repeat_days`; the calendar week-start "sun"/"mon"/"sat" in
         * `JsBridgeSystemDelegate`). Matched, not invented, so no second encoding exists.
         */
        val DAY_NAMES: Map<String, DayOfWeek> = linkedMapOf(
            "sun" to DayOfWeek.SUNDAY, "mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY,
            "wed" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY, "fri" to DayOfWeek.FRIDAY,
            "sat" to DayOfWeek.SATURDAY,
        )

        /**
         * Build a window from stored "HH:mm" strings. Returns null when either time is unreadable; the caller
         * decides what null means (sleep: not in the window) and logs it. Accepts "7:00" as well as "07:00",
         * as the sleep scheduler always has.
         */
        fun parse(start: String, end: String, days: Set<DayOfWeek> = ALL_DAYS): DailyWindow? {
            val s = parseTime(start) ?: return null
            val e = parseTime(end) ?: return null
            return DailyWindow(s, e, days)
        }

        /**
         * Day names → days. `null` input (the setting is absent) means every day, the documented default.
         * An explicit empty list means no days (never inside). Returns null if any name is unknown, so a typo
         * is a refusal the caller logs, never a silently shorter schedule.
         */
        fun parseDays(names: List<String>?): Set<DayOfWeek>? {
            if (names == null) return ALL_DAYS
            val out = mutableSetOf<DayOfWeek>()
            for (n in names) out += DAY_NAMES[n.trim().lowercase()] ?: return null
            return out
        }

        private fun parseTime(s: String): LocalTime? {
            val parts = s.trim().split(":").mapNotNull { it.toIntOrNull() }
            if (parts.size != 2) return null
            val (h, m) = parts
            if (h !in 0..23 || m !in 0..59) return null
            return LocalTime.of(h, m)
        }

        private fun hhmm(t: LocalTime) = "%02d:%02d".format(t.hour, t.minute)

        /**
         * The instants at which the wall clock reads [date] [time]: one normally; in a DST gap, the gap's end (the
         * first instant at or past it); in a fall-back overlap, BOTH occurrences (01:30 happens twice).
         */
        private fun wallClock(date: java.time.LocalDate, time: LocalTime, zone: java.time.ZoneId): Sequence<ZonedDateTime> {
            val local = java.time.LocalDateTime.of(date, time)
            val change = zone.rules.getTransition(local)
            val at = ZonedDateTime.of(local, zone)
            return when {
                change == null -> sequenceOf(at)
                change.isGap -> sequenceOf(change.instant.atZone(zone))
                else -> sequenceOf(at.withEarlierOffsetAtOverlap(), at.withLaterOffsetAtOverlap())
            }
        }
    }
}
