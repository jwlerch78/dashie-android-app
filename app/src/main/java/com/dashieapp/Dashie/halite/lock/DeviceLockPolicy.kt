package com.dashieapp.Dashie.halite.lock

import android.os.Handler
import android.os.Looper
import com.dashieapp.Dashie.halite.diagnostics.DiagnosticBuffer
import com.dashieapp.Dashie.halite.HalitePreferences

/**
 * The ONE place that decides whether this device is locked (KS, 2026-10-09; O ruling 2).
 *
 *   locked = kidLockActive() || prefs.lock.dashboardLocked
 *
 * The kid lock (B2) and the phone's dashboard Lock drive the same kiosk-lock engine
 * (`NativeDialogHost.updateKioskLockState`, "the method used for kiosk mode"). Two callers each
 * starting and stopping pinning is how turning one off unpins the other, so both are INPUTS here and
 * [apply] is the only path to the engine. It runs only when the derived value CHANGES: the webapp
 * pushes every setting to native on every settings apply, and a recompute on each push would undo a
 * lock set locally from the Lock App dialog.
 *
 * `kidLockActive` returns false until B2 binds it, so B2 plugs into this predicate instead of adding
 * a second caller.
 *
 * Process-wide because its inputs arrive from the JS bridge (binder thread), the native Lock App
 * dialog and the :2323 kiosk API; [bind] is re-run by the wiring whenever the Activity is recreated.
 */
object DeviceLockPolicy {
    private const val TAG = "DeviceLockPolicy"

    @Volatile private var prefs: HalitePreferences? = null
    @Volatile private var isKidTablet: () -> Boolean = { false }
    @Volatile private var kidLockActive: () -> Boolean = { false }
    @Volatile private var engine: ((Boolean) -> Unit)? = null
    /** The last value handed to [engine], or that the engine was found in. Null until [bind]. */
    @Volatile private var lastApplied: Boolean? = null
    private val main = Handler(Looper.getMainLooper())

    /**
     * Wire the inputs and the engine. Does NOT apply: at boot the persisted `lockToApp` pref has
     * already started (or not started) the lock in `MainKioskController`, so the baseline is the
     * engine's current state, and only a later change of an input moves it.
     */
    fun bind(
        prefs: HalitePreferences,
        isKidTablet: () -> Boolean,
        engine: (Boolean) -> Unit,
        kidLockActive: () -> Boolean = { false },
    ) {
        this.prefs = prefs
        this.isKidTablet = isKidTablet
        this.kidLockActive = kidLockActive
        this.engine = engine
        lastApplied = prefs.lock.lockAppExit
        DiagnosticBuffer.info(TAG, "LOCKPOLICY: bound (engine locked=$lastApplied, dashboardLocked=${prefs.lock.dashboardLocked})")
    }

    /** The intent the engine was last given — what a lock report says it was "for". */
    fun appliedIntent(): Boolean = lastApplied ?: (prefs?.lock?.lockAppExit == true)

    private fun desired(p: HalitePreferences): Boolean = kidLockActive() || p.lock.dashboardLocked

    /** An input changed. Recompute on the main thread and apply only if the derived value moved. */
    fun recompute(reason: String) {
        main.post {
            val p = prefs ?: run { DiagnosticBuffer.warn(TAG, "DROP: LOCKPOLICY recompute($reason) before bind"); return@post }
            val want = desired(p)
            if (want == lastApplied) return@post
            val e = engine ?: run { DiagnosticBuffer.warn(TAG, "DROP: LOCKPOLICY recompute($reason) with no engine"); return@post }
            DiagnosticBuffer.info(TAG, "LOCKPOLICY: $reason -> locked=$want")
            lastApplied = want
            e(want)
        }
    }

    /**
     * Cloud -> native push of `display.dashboardLocked` (SETTINGS_KEY_MAP `native: setDashboardLocked`).
     * A push that does not change the stored value is a no-op.
     */
    fun setDashboardLockedFromCloud(value: Boolean) {
        val p = prefs ?: run { DiagnosticBuffer.warn(TAG, "DROP: LOCKPOLICY setDashboardLocked($value) before bind"); return }
        if (p.lock.dashboardLocked == value) return
        p.lock.dashboardLocked = value
        recompute("phone set dashboardLocked=$value")
    }

    /**
     * A lock or unlock made ON the device (Lock App dialog, PIN unlock, the :2323 kiosk API).
     *
     * On a dashboard it becomes the synced intent, so the phone sees the tablet's real state: the pref
     * write syncs through SettingsSyncNotifier (`dashboard_locked` -> display). On a kid tablet it does
     * NOT touch `dashboardLocked` — a kid tablet's unlock belongs to the kidUnlockedUntil path (B2), and
     * letting it clear a dashboard lock would be the cross-wiring ruling 2 forbids.
     *
     * [alreadyApplied] = the engine already holds this state (the dialog applied it itself), so only
     * the bookkeeping moves; otherwise this goes through [apply] like any other change.
     */
    fun localLockChanged(locked: Boolean, source: String, alreadyApplied: Boolean) {
        val p = prefs ?: run { DiagnosticBuffer.warn(TAG, "DROP: LOCKPOLICY local $source before bind"); return }
        if (!isKidTablet()) p.lock.dashboardLocked = locked
        if (alreadyApplied) {
            lastApplied = locked
            DiagnosticBuffer.info(TAG, "LOCKPOLICY: $source locked=$locked (applied by the dialog; kid=${isKidTablet()})")
            return
        }
        if (isKidTablet()) {
            // B2: on a kid tablet the KID LOCK decides (its schedule, Unlock for…, Lock again now — KidLockSheet). A
            // lock or unlock from elsewhere (the :2323 kiosk API) is not applied over it; it is logged and the
            // policy re-derives, so the engine ends up where the kid lock says.
            DiagnosticBuffer.warn(TAG, "DROP: LOCKPOLICY $source locked=$locked on a kid tablet - the kid lock decides (use Unlock for… / Lock again now)")
        }
        recompute("$source locked=$locked")
    }
}
