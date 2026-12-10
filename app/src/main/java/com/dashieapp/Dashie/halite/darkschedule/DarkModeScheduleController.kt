package com.dashieapp.Dashie.halite.darkschedule

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.preferences.DarkModeSchedulePreferences
import java.time.ZonedDateTime

/**
 * Light/Dark Mode, applied (John 2026-11-16). Same shape as KidLockController: every recompute reads the settings and
 * the clock afresh, and arms ONE alarm at the next boundary.
 *
 * 🔑 The alarm is an optimisation, not the mechanism. Recompute runs on boot, on every resume, on a settings change, on
 * TIMEZONE_CHANGED / TIME_SET and on the alarm, so a lost alarm (doze, an OEM killer, a reboot) costs at most until the
 * next resume.
 *
 * 🔑 A tap on the sidebar sun icon HOLDS until the next scheduled switch (John, 11-16). The schedule applies a boundary
 * once and records it ([DarkModeSchedulePreferences.handledAt]); a resume re-applies only a NEWER boundary, so a manual
 * flip after 19:00 is left alone until 07:00. A settings change re-applies at once (the parent just set the times).
 *
 * The flip itself goes through the live MainDarkModeHandler (the same full path a JS or settings write takes), with
 * its own source string so the page push says `source=schedule:dark|light`.
 *
 * Markers: `DARKSCHED: dark|light via=… next=…` (applied), `DARKSCHED: already dark|light via=… next=…` (the boundary
 * arrived and the tablet was already there — a reading, not silence), `DARKSCHED: rearm via=… next=…`,
 * `DARKSCHED: off via=…`, and `DROP: DARKSCHED …` for an unreadable schedule, no handler, or a recompute before bind.
 */
object DarkModeScheduleController {
    private const val TAG = "DarkSchedule"

    fun interface Alarm { fun arm(at: ZonedDateTime?) }

    /** Sets the mode; false when nothing could apply it (no handler yet), so the boundary is retried, not lost. */
    fun interface Apply { fun set(dark: Boolean, source: String): Boolean }

    @Volatile private var prefs: DarkModeSchedulePreferences? = null
    @Volatile private var isDark: () -> Boolean = { false }
    @Volatile private var apply: Apply? = null
    @Volatile private var alarm: Alarm? = null
    @Volatile private var now: () -> ZonedDateTime = { ZonedDateTime.now() }
    @Volatile private var lastNext: ZonedDateTime? = null

    fun bind(
        prefs: DarkModeSchedulePreferences,
        isDark: () -> Boolean,
        apply: Apply,
        alarm: Alarm,
        now: () -> ZonedDateTime = { ZonedDateTime.now() },
    ) {
        this.prefs = prefs
        this.isDark = isDark
        this.apply = apply
        this.alarm = alarm
        this.now = now
        lastNext = null
        recompute("boot")
    }

    fun isBound(): Boolean = prefs != null

    /**
     * Point the flip and the alarm at a NEW MainActivity, keeping the settings and the clock. Called on every resume
     * after the first.
     *
     * 🔴 Why (A, 2026-11-19, John's kitchen Kingtop VCK215CB26900121, vc500): [bind] ran once per PROCESS and its
     * `apply` captured the FIRST activity's dark-mode handler. After the WebView crash recovery recreated the activity
     * (20:37), every scheduled switch (21:03, 22:29, 08:00) went to the destroyed activity: `DARKSCHED: light via=alarm`
     * logged, handledAt was recorded, and the page never heard it (no `colorScheme push` line at all). A sun-icon tap,
     * which uses the live activity, worked every time.
     */
    fun attach(apply: Apply, alarm: Alarm, owner: String) {
        if (prefs == null) { PersistentLog.warn(TAG, "DROP: DARKSCHED attach($owner) before bind - ignored"); return }
        this.apply = apply
        this.alarm = alarm
        if (owner != this.owner) PersistentLog.info(TAG, "DARKSCHED: attached to $owner (was ${this.owner})")
        this.owner = owner
    }

    @Volatile private var owner: String? = null

    /** Re-read the settings and the clock; apply a boundary not yet applied; re-arm. `via` starting "settings" forces. */
    @Synchronized
    fun recompute(via: String) {
        val p = prefs ?: run { PersistentLog.warn(TAG, "DROP: DARKSCHED recompute via=$via before bind - the next launch recomputes"); return }
        val force = via.startsWith("settings")
        if (!p.enabled) {
            alarm?.arm(null)
            if (force || lastNext != null) PersistentLog.info(TAG, "DARKSCHED: off via=$via")
            lastNext = null
            return
        }
        val v = DarkModeScheduleState.evaluate(p.darkAt, p.lightAt, now()) ?: run {
            PersistentLog.warn(TAG, "DROP: DARKSCHED unreadable schedule dark=${p.darkAt} light=${p.lightAt} - mode left as it is")
            alarm?.arm(null)
            lastNext = null
            return
        }
        val mode = if (v.dark) "dark" else "light"
        val next = v.next.toLocalDateTime()
        val sinceMs = v.since.toInstant().toEpochMilli()
        if (force || sinceMs > p.handledAt) {
            if (isDark() == v.dark) {
                PersistentLog.info(TAG, "DARKSCHED: already $mode via=$via next=$next")
                p.handledAt = sinceMs
            } else if (apply?.set(v.dark, "schedule:$mode") == true) {
                PersistentLog.info(TAG, "DARKSCHED: $mode via=$via next=$next")
                p.handledAt = sinceMs
            } else {
                PersistentLog.warn(TAG, "DROP: DARKSCHED $mode via=$via not applied (no dark-mode handler yet) - retried on the next recompute")
            }
        } else if (lastNext != v.next) {
            PersistentLog.info(TAG, "DARKSCHED: rearm via=$via next=$next")
        }
        lastNext = v.next
        alarm?.arm(v.next)
    }
}
