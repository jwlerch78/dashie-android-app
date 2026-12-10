package com.dashieapp.Dashie.halite.lock

import android.app.ActivityManager
import com.dashieapp.Dashie.halite.diagnostics.DiagnosticBuffer
import org.json.JSONObject

/**
 * What the lock ACTUALLY did, reported to the account so the phone never shows a green "Locked" that
 * isn't (KS, 2026-10-09; O ruling 3). Lands in `user_devices.device_metadata.reported.lockEngaged`
 * via the `report_device_state` op (staging: supabase/functions/database-operations/handlers/
 * device-state-report.ts, which validates the same five states).
 *
 *   owner     silent lock task (device owner) — the shade and Home are blocked
 *   pinned    screen pinning engaged
 *   awaiting  pinning requested; the system's OK prompt is showing ON THE TABLET (Samsung) and
 *             nothing is locked until someone taps it
 *   immersive bars hidden, but Home still works (every Fire until B2; a declined or absent pin)
 *   none      not locked
 *
 * `forLocked` = the intent the engine was applying when it reached `state` (U's rule: the phone counts
 * a report only against the intent it names, so no clocks are compared anywhere).
 *
 * Re-reports on every CHANGE of (state, forLocked), and the JS side re-sends the latest after the
 * device has registered (`getLockEngaged`), which also covers a boot.
 */
object LockEngagedReporter {
    private const val TAG = "LockEngagedReporter"

    /** Mirrored in device-state-report.ts LOCK_ENGAGED_STATES (JS_KOTLIN_CONTRACTS row). */
    val STATES = listOf("owner", "pinned", "awaiting", "immersive", "none")

    /** Delivers the JSON to the webapp, which calls the op. Set by the wiring; null = not yet. */
    @Volatile var sink: ((String) -> Unit)? = null
    @Volatile private var lastJson: String? = null

    /** The state an engaged lock task is in, from `ActivityManager.lockTaskModeState`. */
    fun stateForLockTaskMode(mode: Int): String = when (mode) {
        ActivityManager.LOCK_TASK_MODE_LOCKED -> "owner"
        ActivityManager.LOCK_TASK_MODE_PINNED -> "pinned"
        else -> "immersive"
    }

    /** The payload for the op: `{lockEngaged: {state, forLocked}}`. */
    fun payload(state: String, forLocked: Boolean): String =
        JSONObject().put("lockEngaged", JSONObject().put("state", state).put("forLocked", forLocked)).toString()

    /** Report `state` for the intent currently applied. A repeat of the last report is not re-sent. */
    fun report(state: String, why: String) {
        if (state !in STATES) {
            DiagnosticBuffer.warn(TAG, "DROP: LOCKREPORT unknown state=$state ($why)")
            return
        }
        val json = payload(state, DeviceLockPolicy.appliedIntent())
        if (json == lastJson) return
        lastJson = json
        DiagnosticBuffer.info(TAG, "LOCKREPORT: $json ($why)")
        sink?.invoke(json) ?: DiagnosticBuffer.warn(TAG, "DROP: LOCKREPORT no sink yet; held for getLockEngaged ($why)")
    }

    /** The latest report, for the webapp to (re)send once it has registered. "" = nothing yet. */
    fun latest(): String = lastJson ?: ""
}
