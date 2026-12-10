package com.dashieapp.Dashie.halite.lock

import android.app.Activity
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.schedule.DailyWindow
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

/**
 * The kid lock's ONE control: a TOGGLE, and an unlock screen ([sheet]; the dialog is [KidLockSheetDialog]). Opened from
 * the Parents page's "Lock Dashie" tile, the Control Center "Kid lock" row and the kid chip
 * (`DashieNative.showKidLockSheet()`), so there is one list of durations and one writer of each choice.
 *
 * John 10-15, on the device: "I think it's overly complex of an interface for right now (before we have scheduling). I
 * think it should just work as a lock toggle rather than having an always/never. I think it should just say: Lock Dashie
 * (keep kids in Dashie as subtext). then, the unlock screen comes up when the user clicks the lock option in the top or
 * from this menu. the always/off toggle doesn't really need to be there." So, [tap]:
 *  - not locked (and no "Unlock for…" running) -> LOCK NOW: mode always, no PIN (it only ever locks more);
 *  - locked, or unlocked for a while -> the unlock screen: "Unlock" (until a parent locks it again), the fixed durations
 *    (5 min ... 1 day), and while unlocked for a while "Lock again now". Unlocking asks the household PIN.
 * "Unlock" with the lock on Always turns it OFF (no fake far-future time is ever written). A lock the phone set to
 * times (scheduling is cut from MVP, John 10-11 U1, but a stored one still works) unlocks until its next lock time
 * (John 10-15, "Until the next lock time"), then the schedule takes over again.
 * Every write goes through [KidLockController.userWrite], so it reaches the phone, or says loudly why not.
 *
 * Markers: `KIDLOCK: lock-now`, `KIDLOCK: unlock-for <label> until=<instant> (pin ok)`,
 * `KIDLOCK: unlock until=<instant>|off (pin ok)`, `KIDLOCK: lock-again-now`, plus the dialog's overlay lines.
 */
object KidLockSheet {
    private const val TAG = "KidLock"

    /** The three positions of the switch, with the stored `kid_lock_mode` value each one writes. */
    enum class Mode(val wire: String, val label: String) {
        OFF("never", "Off"), SET_TIMES("scheduled", "At set times"), ALWAYS("always", "Always");

        companion object {
            fun of(wire: String): Mode = entries.firstOrNull { it.wire == wire } ?: OFF
        }
    }

    /** One fixed duration. Its end is taken at the TAP ([until]), not when the screen was drawn. */
    data class Choice(val label: String, val duration: Duration) {
        fun until(at: Instant): Instant = at.plus(duration)
    }

    /** "Unlock": [until] = the next lock start, or null = turn the lock Off (Always has no next lock time). */
    data class UnlockNow(val detail: String, val until: Instant?)

    /** What a tap on the lock (the Parents tile, the chip, the Control Center row) does right now. */
    enum class Tap { LOCK_NOW, UNLOCK_SCREEN }

    data class Sheet(
        /** The status chip: KidLockSummary's own words ("Locked", "Unlocked · 12 min left", ...). */
        val status: String,
        /** null = no "Unlock" button. */
        val unlockNow: UnlockNow?,
        val durations: List<Choice>,
        val lockAgainNow: Boolean,
    )

    private val DURATIONS = listOf(
        "5 min" to Duration.ofMinutes(5), "15 min" to Duration.ofMinutes(15), "30 min" to Duration.ofMinutes(30),
        "1 hour" to Duration.ofHours(1), "2 hours" to Duration.ofHours(2), "1 day" to Duration.ofDays(1),
    )

    /** The toggle: lock when nothing holds it locked or unlocked-for, else the unlock screen. Pure. */
    fun tap(v: KidLockState.Verdict?): Tap =
        if (v?.locked == true || v?.reason == "unlock-for") Tap.UNLOCK_SCREEN else Tap.LOCK_NOW

    /** The unlock screen for this verdict and the stored settings (the stored mode decides what "Unlock" means). */
    fun sheet(
        v: KidLockState.Verdict?,
        mode: String,
        lockAt: String,
        unlockAt: String,
        days: List<String>?,
        now: ZonedDateTime,
        use24h: Boolean,
    ): Sheet {
        val reason = v?.reason
        val open = reason == "schedule" || reason == "always" || reason == "unlock-for"
        val unlockNow = when {
            !open -> null
            Mode.of(mode) == Mode.SET_TIMES -> {
                val window = DailyWindow.parseDays(days)?.let { DailyWindow.parse(lockAt, unlockAt, it) }
                nextLockStart(window, v, now)?.let { UnlockNow("Locks again at ${whenLabel(it, now, use24h)}, the next lock time", it.toInstant()) }
            }
            else -> UnlockNow("Stays unlocked until you lock it again", null)
        }
        return Sheet(
            status = KidLockSummary.of(v, now, use24h).ifBlank { "Off" },
            unlockNow = unlockNow,
            durations = if (open) DURATIONS.map { (label, d) -> Choice(label, d) } else emptyList(),
            lockAgainNow = reason == "unlock-for",
        )
    }

    /**
     * The next time the schedule LOCKS, after now: when locked by the schedule, the start after this window's end
     * ([KidLockState.Verdict.next] is the end); otherwise the next start from now.
     */
    internal fun nextLockStart(window: DailyWindow?, v: KidLockState.Verdict?, now: ZonedDateTime): ZonedDateTime? {
        window ?: return null
        var t = now
        // At most a week of boundaries: find the first one where the window turns ON.
        repeat(16) {
            val b = window.nextBoundary(t) ?: return null
            if (window.contains(b)) return b
            t = b
        }
        PersistentLog.warn(TAG, "DROP: KIDLOCK no next lock start found (${window.describe(now)}, reason=${v?.reason})")
        return null
    }

    /** "7:30 PM" today, "7:30 PM tomorrow", else "Fri 7:30 PM" (mock-up V3LockSheet: "7:30 PM tomorrow"). */
    internal fun whenLabel(t: ZonedDateTime, now: ZonedDateTime, use24h: Boolean): String {
        val local = t.withZoneSameInstant(now.zone)
        val clock = KidLockSummary.at(local, local.with(java.time.LocalTime.MIN), use24h)
        return when (local.toLocalDate()) {
            now.toLocalDate() -> clock
            now.toLocalDate().plusDays(1) -> "$clock tomorrow"
            else -> "${local.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.US)} $clock"
        }
    }

    /**
     * The lock's tap, from every doorway. Must be called on the UI thread. [onDone] runs after a write (the Parents page
     * re-draws).
     */
    fun show(activity: Activity, prefs: HalitePreferences, onDone: () -> Unit = {}) {
        if (!KidLockController.isBound()) {
            PersistentLog.warn(TAG, "DROP: KIDLOCK sheet before the controller is bound")
            return
        }
        when (tap(KidLockController.verdict())) {
            Tap.LOCK_NOW -> {
                // A plain lock: Always, and any old "Unlock for…" cleared. No PIN: it only ever locks more.
                KidLockController.userWrite("lock-now") { it.mode = Mode.ALWAYS.wire; it.unlockedUntil = "" }
                PersistentLog.info(TAG, "KIDLOCK: lock-now")
                android.widget.Toast.makeText(activity, LOCKED_TOAST, android.widget.Toast.LENGTH_SHORT).show()
                onDone()
            }
            Tap.UNLOCK_SCREEN -> KidLockSheetDialog(activity, prefs, onDone).show()
        }
    }

    const val LOCKED_TOAST = "Dashie is locked"
}
