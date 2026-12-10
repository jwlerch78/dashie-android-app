package com.dashieapp.Dashie.halite.lock

import android.os.Handler
import android.os.Looper
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import org.json.JSONObject
import java.time.ZonedDateTime

/**
 * The kid lock, applied (B2, KS; structure `.reference/threads/KS-STRUCTURE-B2.md`). Evaluates [KidLockState] and
 * feeds the answer to [DeviceLockPolicy] as its `kidLockActive` input — the ONE caller of the kiosk-lock engine stays
 * the one caller. Arms one alarm at the next boundary.
 *
 * 🔑 The alarm is an OPTIMISATION, not the mechanism. Every recompute reads the clock and the settings afresh, and
 * recompute runs on boot, on every resume, on a settings change, on the kid-tablet bit arriving, on TIMEZONE_CHANGED /
 * TIME_CHANGED and on the alarm. So a lost alarm (doze, an OEM killer, a reboot) costs at most until the next resume,
 * never a wrong state on screen. The zone/clock re-arm is CORRECTNESS, not anti-tamper (BW, O condition 5): the armed
 * instant came from the wall clock in the old zone, so after travel or a clock correction it fires in the wrong place.
 *
 * "Exit Dashie once" (behind the PIN): unlocked until the next resume or 60 s, whichever first, so a cancelled exit
 * dialog cannot leave the tablet unlocked.
 *
 * Markers: `KIDLOCK: pinned|unpinned reason=… via=… next=…` (on a change), `KIDLOCK: rearm via=… next=…`.
 */
object KidLockController {
    private const val TAG = "KidLock"
    private const val EXIT_ONCE_MS = 60_000L

    /** Where the next boundary goes. Android: KidLockScheduler; tests: a recorder (or a silent stub). */
    fun interface Alarm { fun arm(at: ZonedDateTime?) }

    @Volatile private var prefs: HalitePreferences? = null
    @Volatile private var isKidTablet: () -> Boolean = { false }
    /** AlphaSurfaces.kidLock(accessLevel) read fresh each recompute; false until bound (fails closed). */
    @Volatile private var lockOffered: () -> Boolean = { false }
    @Volatile private var alarm: Alarm? = null
    @Volatile private var now: () -> ZonedDateTime = { ZonedDateTime.now() }
    /** The settings sync notifier, for [userWrite]'s loud-echo check; null in tests and before the registry exists. */
    @Volatile private var syncNotifier: () -> com.dashieapp.Dashie.halite.preferences.SettingsSyncNotifier? = { null }
    /** Called when the lock turns ON while running (not at boot): Dashie takes the screen back (KidTakeBack). */
    @Volatile private var takeBack: ((String) -> Unit)? = null
    @Volatile private var current: KidLockState.Verdict? = null
    @Volatile private var exitOnceUntil = 0L
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Called after every recompute with [stateJson]; DialogHostWiring dispatches it to the page as 'kid-lock-changed'. */
    @Volatile var onStateChanged: ((String) -> Unit)? = null

    fun bind(
        prefs: HalitePreferences,
        isKidTablet: () -> Boolean,
        lockOffered: () -> Boolean,
        alarm: Alarm,
        now: () -> ZonedDateTime = { ZonedDateTime.now() },
        takeBack: ((String) -> Unit)? = null,
        syncNotifier: () -> com.dashieapp.Dashie.halite.preferences.SettingsSyncNotifier? = { null },
    ) {
        this.takeBack = takeBack
        this.syncNotifier = syncNotifier
        this.prefs = prefs
        this.isKidTablet = isKidTablet
        this.lockOffered = lockOffered
        this.alarm = alarm
        this.now = now
        current = null
        recompute("boot")
    }

    fun isBound(): Boolean = prefs != null

    /**
     * Is this a kid tablet, for the kid lock? The page's answer once it has given one in this process; until then the
     * persisted copy (KidBootPreferences.isKidTabletDevice, cleared on sign-out). Without the fallback every fresh start
     * was UNLOCKED until the page loaded (~10 s on the Fire, 10-10: `unpinned reason=not-kid-tablet via=boot`, then
     * `pinned … via=kid-tablet-bit` 10 s later). A stale-true copy fails safe: locked a few seconds too long, never
     * unlocked when it should be locked - the page's answer replaces it as soon as it arrives.
     */
    fun kidTabletNow(answered: Boolean, live: Boolean, persisted: Boolean): Boolean = if (answered) live else persisted

    /** DeviceLockPolicy's kidLockActive input. */
    fun isLocked(): Boolean = current?.locked == true && System.currentTimeMillis() >= exitOnceUntil

    /** Re-read the settings and the clock; tell the policy if the answer moved; re-arm. Safe from any thread. */
    fun recompute(via: String) {
        val p = prefs ?: run { PersistentLog.warn(TAG, "DROP: KIDLOCK recompute via=$via before bind - the next launch recomputes"); return }
        val exitOnceEnded = via == "resume" && exitOnceUntil != 0L
        if (via == "resume") exitOnceUntil = 0L
        val k = p.kidLock
        val t = now()
        val v = KidLockState.evaluate(isKidTablet(), lockOffered(), k.mode, k.lockAt, k.unlockAt, k.days, k.unlockedUntil, t)
        if (v.reason == "bad-schedule") PersistentLog.warn(TAG, "DROP: KIDLOCK unreadable schedule (${k.describe()}) - left UNLOCKED")
        val before = current
        current = v
        val next = v.next?.toLocalDateTime()?.withNano(0)
        if (before == null || before.locked != v.locked) {
            val reason = if (v.locked && before?.reason == "unlock-for") "unlock-expired" else v.reason
            PersistentLog.info(TAG, "KIDLOCK: ${if (v.locked) "pinned" else "unpinned"} reason=$reason via=$via next=${next ?: "none"}")
        } else if (exitOnceEnded && v.locked) {
            PersistentLog.info(TAG, "KIDLOCK: pinned reason=exit-once-ended via=$via")
        } else if (via == "timezone" || via == "time" || before.next != v.next) {
            PersistentLog.info(TAG, "KIDLOCK: rearm via=$via next=${next ?: "none"}")
        }
        if (before != null && !before.locked && v.locked && via != "resume") takeBack?.invoke(via)
        // Always: the policy applies only when ITS derived value moves (an exit-once ending changes isLocked() while
        // the verdict stays the same, which a verdict-change check here would miss).
        DeviceLockPolicy.recompute("kid lock via $via (${v.reason})")
        alarm?.arm(v.next)
        onStateChanged?.invoke(stateJson())
    }

    /**
     * A PARENT's change made on the tablet (the lock sheet): write it, then recompute. The write reaches the phone the
     * usual way (SettingsSyncNotifier → `native-settings-changed` display → the webapp's readback uploads it). One known
     * hole, made LOUD rather than tested (O 10-15): if a cloud→tablet apply is in flight at that instant, the notifier
     * takes this write for an echo and drops it, and the parent's choice would never reach the phone. So: a DROP line
     * naming it, and the display category re-dispatched, which is what the notifier would have done.
     * (The other hole, an older cloud value pushed down after this write, is the general boot-sync clobber whose fix is
     * dirty tracking, memory `device_boot_sync_dirty_tracking`; deliberately not worked around per key here.)
     */
    fun userWrite(what: String, write: (com.dashieapp.Dashie.halite.preferences.KidLockPreferences) -> Unit) {
        val p = prefs ?: run { PersistentLog.warn(TAG, "DROP: KIDLOCK $what before bind - not written"); return }
        write(p.kidLock)
        val n = syncNotifier()
        when {
            n == null -> PersistentLog.warn(TAG, "DROP: KIDLOCK $what written with no sync notifier - the phone sees it at the next display sync")
            n.isApplying -> {
                PersistentLog.warn(TAG, "DROP: KIDLOCK $what written during a settings apply - its sync echo was suppressed; re-dispatching display")
                n.requestDispatch("display")
            }
        }
        recompute(what)
    }

    /** "Exit Dashie once" after the PIN: drop the lock long enough to leave; resume (or 60 s) brings it back. */
    fun exitOnce() {
        if (current?.locked != true) return
        exitOnceUntil = System.currentTimeMillis() + EXIT_ONCE_MS
        PersistentLog.info(TAG, "KIDLOCK: exit-once (unlocked until the next resume or 60 s)")
        DeviceLockPolicy.recompute("kid lock exit-once")
        main.postDelayed({ if (exitOnceUntil != 0L) { exitOnceUntil = 0L; DeviceLockPolicy.recompute("kid lock exit-once expired") } }, EXIT_ONCE_MS)
    }

    /**
     * For the page (chip, Exit gate, take-back screen) and the Control Center row:
     * {locked, reason, next, unlockedUntil, summary, chip, takenBackAt}. `summary`/`chip` are [KidLockSummary]'s wording, so the chip
     * shows the same words as the row; `takenBackAt` (epoch ms, 0 = never) is when Dashie last took the screen back.
     */
    fun stateJson(): String {
        val v = current ?: return """{"locked":false,"reason":"unknown","summary":"","chip":"","takenBackAt":${KidTakeBack.lastAt}}"""
        return JSONObject()
            .put("locked", isLocked())
            .put("reason", v.reason)
            .put("next", v.next?.toInstant()?.toString() ?: JSONObject.NULL)
            .put("unlockedUntil", v.unlockedUntil?.toString() ?: JSONObject.NULL)
            .put("summary", summary())
            .put("chip", KidLockSummary.chip(current, now(), prefs?.display?.use24HourClock == true))
            .put("takenBackAt", KidTakeBack.lastAt)
            .toString()
    }

    /** The current verdict, for the Control Center row and the sheet (null before bind). */
    fun verdict(): KidLockState.Verdict? = current

    fun summary(): String = KidLockSummary.of(current, now(), prefs?.display?.use24HourClock == true)
}
