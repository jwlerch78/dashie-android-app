package com.dashieapp.Dashie.halite.lock

import com.dashieapp.Dashie.halite.schedule.DailyWindow
import java.time.Instant
import java.time.ZonedDateTime

/**
 * Is the kid tablet locked right now, why, and when does that answer next change? (B2, KS.) Pure: the settings and
 * the clock in, a [Verdict] out. [KidLockController] applies it; nothing here touches Android.
 *
 * Rules (contracts row 194; John 10-08/10-09):
 *  - not a kid tablet -> never locked by the kid lock (the dashboard lock is a different input of DeviceLockPolicy);
 *  - the account is not in the lock's cohort ([com.dashieapp.Dashie.halite.preferences.AlphaSurfaces.kidLock], John 10-15)
 *    -> unlocked, reason no-access, whatever the stored mode says. Required argument, so no caller can forget it;
 *  - mode never -> unlocked; always -> locked; scheduled -> locked inside [lockAt, unlockAt) on [days]
 *    (DailyWindow: a window crossing midnight belongs to its START day; absent days = every day);
 *  - an unreadable schedule -> UNLOCKED, reason bad-schedule (a lock that cannot be read must not trap a child's
 *    tablet forever; the caller logs it as a DROP);
 *  - an "Unlock for…" (unlockedUntil in the future) wins over a lock until it expires; a past one is ignored.
 *
 * [Verdict.next] is the instant to re-evaluate at (lock start/end, unlock expiry), null when nothing will change.
 */
object KidLockState {

    /** The verdict reason when the account is not in the lock's cohort: every surface hides the lock on it. */
    const val NO_ACCESS = "no-access"

    data class Verdict(val locked: Boolean, val reason: String, val next: ZonedDateTime?, val unlockedUntil: Instant?)

    fun evaluate(
        isKidTablet: Boolean,
        /** AlphaSurfaces.kidLock(accessLevel): false = the lock is not offered to this account. */
        offered: Boolean,
        mode: String,
        lockAt: String,
        unlockAt: String,
        days: List<String>?,
        unlockedUntil: String,
        now: ZonedDateTime,
    ): Verdict {
        if (!isKidTablet) return Verdict(false, "not-kid-tablet", null, null)
        if (!offered) return Verdict(false, NO_ACCESS, null, null)
        val (base, baseReason, baseNext) = when (mode) {
            "always" -> Triple(true, "always", null)
            "scheduled" -> {
                val d = DailyWindow.parseDays(days)
                val w = d?.let { DailyWindow.parse(lockAt, unlockAt, it) }
                    ?: return Verdict(false, "bad-schedule", null, null)
                Triple(w.contains(now), if (w.contains(now)) "schedule" else "outside-window", w.nextBoundary(now))
            }
            else -> Triple(false, "never", null)
        }
        val until = unlockedUntil.takeIf { it.isNotBlank() }
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?.takeIf { it.isAfter(now.toInstant()) }
        if (base && until != null) {
            val untilZ = until.atZone(now.zone)
            val next = listOfNotNull(untilZ, baseNext).minOrNull()
            return Verdict(false, "unlock-for", next, until)
        }
        return Verdict(base, baseReason, baseNext, null)
    }
}
