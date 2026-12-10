package com.dashieapp.Dashie.sidebar

import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * Standing rule 2 (no silent drops) for the two sidebar-reveal refusals.
 *
 * ## Why this is a file and not two log lines
 *
 * `NativeSidebarController.showPinned()` and `showOverlay()` both bail when the visibility
 * gate is suppressing the sidebar. Both used to do it at `Log.d` — debug level, logcat only.
 *
 * `showOverlay()` is where the EDGE-SWIPE GESTURE lands (`revealSidebar()`), so while the gate
 * is stuck suppressed, every swipe a user makes to recover their sidebar dies on that branch.
 * The one action a stuck user actually performs was also the only one leaving no durable trace.
 * D-168 was diagnosable only from John's sentence describing it (2026-09-28: *"it seems like it
 * was pinned, but not showing so the swipe wouldn't reopen it"*), because the device said nothing.
 *
 * PersistentLog, not `Log.d`: D-029's lesson is that a logcat-only line cannot settle a report
 * that arrives hours later from a device you are not holding.
 *
 * ## Why both callers share ONE sink (standing rule 1)
 *
 * The two messages must carry the SAME fields. The whole diagnostic value here is letting a
 * reader tell *"the pin was lost"* apart from *"the pin is intact and the gate is hiding it"* —
 * a hand-mirrored pair that drifts cannot do that. Sharing is also why this lives outside
 * `NativeSidebarController.kt`, which is at its file-size budget.
 */
internal object SidebarRevealDrop {

    private const val TAG = "NativeSidebar"

    /**
     * Record a reveal refused by gate suppression.
     *
     * Logs the INPUTS, not just the refusal. `gateSuppressed` hides the sidebar without
     * touching [pinned] — `applySidebarVisibility()` returns at the gate check BEFORE it reads
     * the pin — so the state reads "pinned" while nothing is on screen. A reader who sees only
     * "suppressed" goes hunting for a lost pin that was never lost.
     */
    fun refused(site: String, pinned: Boolean, enabled: Boolean, locked: Boolean) {
        val msg = "DROP: $site refused — gateSuppressed=true, so the sidebar cannot be revealed " +
            "(including by edge swipe). State is intact, NOT lost: pinned=$pinned " +
            "enabled=$enabled locked=$locked. Whatever set the gate must assert a mode again " +
            "to release this; a process restart also clears it."
        Log.w(TAG, msg)
        PersistentLog.warn(TAG, msg)
    }
}
