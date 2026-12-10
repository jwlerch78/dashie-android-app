package com.dashieapp.Dashie.halite.widgets

import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * D-169 — the durable record of every UI-mode transition on [NativeWidgetVisibilityGate].
 *
 * ## Why the gate needed its own log
 *
 * The gate decides whether a device shows any chrome at all — sidebar, widgets, Control Center.
 * Its transition was already logged, at `Log.i(TAG, "UI mode $prev -> $newMode")`. `Log.i` is
 * **logcat only**, so the most consequential state change in the app was written exclusively where
 * it cannot be read later and never reaches an uploaded diagnostics report. Three separate
 * investigations (D-146, D-017 §3.2.4, D-168) each stalled on a question this line would have
 * answered if it had survived. Traps 85 and 86 are the write-ups.
 *
 * ## The three things it records that the old line did not
 *
 * 1. **PersistentLog, not `Log.i`.** A device report arrives hours later, from hardware nobody is
 *    holding. `Log.i` answers "what is happening while I watch" and nothing else.
 * 2. **The CALLER.** `prev -> new` alone cannot distinguish "nothing ever asserted a mode" from
 *    "something asserted it and something else took it away" — which is exactly the question D-168
 *    needed and could not answer. The caller is captured on the CALLING thread, before the post to
 *    the main looper, because by the time the posted block runs the original stack is gone.
 * 3. **The SUCCESS path, not only the miss.** A log that fires only on the surprising branch cannot
 *    establish that the ordinary branch ever ran. [noChange] exists for the same reason: a
 *    `setUiMode` that lands on the mode already held is invisible otherwise, and "it was already
 *    KIOSK" and "nobody called" are very different stories told by the same silence.
 *
 * ⚠️ **What it does NOT do.** It records the transition, never whether the resulting visibility is
 * correct — `applyVisibility()` can still be wrong, or a surface can be hidden by something other
 * than the gate (`NativeSidebarController.gateSuppressed`, fullscreen suppression, portrait mode).
 * A gate log showing KIOSK is not evidence that a sidebar is on screen.
 */
internal object GateModeLog {

    private const val TAG = "NativeWidgetGate"

    /**
     * Frames inside the gate plumbing itself, skipped when naming a caller.
     *
     * ⚠️ Matched by FULLY-QUALIFIED NAME, not by substring. The first draft used
     * `className.contains(it)`, which silently swallowed any class whose name merely CONTAINS one
     * of these — the unit test's own `GateModeLogCallSiteTest` was skipped, and the walk ran off
     * into JUnit's reflection frames and reported `DirectMethodHandleAccessor.invoke`. A caller
     * named e.g. `NativeWidgetVisibilityGateBridge` would have been misattributed the same way,
     * in production, with nothing to indicate it. Exact match plus an explicit `$` check for the
     * synthetic lambda classes the gate generates.
     */
    private val SKIP_CLASSES = setOf(
        "com.dashieapp.Dashie.halite.widgets.GateModeLog",
        "com.dashieapp.Dashie.halite.widgets.NativeWidgetVisibilityGate",
    )

    /** Runtime/VM plumbing that is never a meaningful caller. */
    private val SKIP_PREFIXES = listOf("java.", "javax.", "jdk.", "sun.", "dalvik.", "kotlin.jvm.internal.")

    private fun isPlumbing(className: String): Boolean {
        if (SKIP_PREFIXES.any { className.startsWith(it) }) return true
        // Exact class, or one of its synthetic lambda/inner classes (`Foo$setUiMode$1`).
        return SKIP_CLASSES.any { className == it || className.startsWith("$it$") }
    }

    /**
     * Name the code that asked for a mode change.
     *
     * MUST be called on the CALLING thread — before any `mainHandler.post`. Called inside the
     * posted block it would only ever name the looper, which is true and useless.
     */
    fun callSite(): String {
        val frames = Throwable().stackTrace
        val f = frames.firstOrNull { fr -> !isPlumbing(fr.className) }
            ?: return "unknown"
        return "${f.className.substringAfterLast('.')}.${f.methodName}:${f.lineNumber}"
    }

    /** A real transition. */
    fun changed(prev: NativeWidgetVisibilityGate.UiMode, next: NativeWidgetVisibilityGate.UiMode, caller: String) {
        val msg = "GATE_MODE: $prev -> $next (by $caller)"
        Log.i(TAG, msg)
        PersistentLog.info(TAG, msg)
    }

    /**
     * A `setUiMode` that asked for the mode already held.
     *
     * Logged deliberately. It is the difference between "the restore ran and was a no-op" and "the
     * restore never ran", and those two look identical if only transitions are recorded.
     */
    fun noChange(mode: NativeWidgetVisibilityGate.UiMode, caller: String) {
        val msg = "GATE_MODE: no change, already $mode (by $caller)"
        Log.i(TAG, msg)
        PersistentLog.info(TAG, msg)
    }

    /**
     * A top-level navigation's decision about the mode.
     *
     * `kept` is the KIOSK exemption added 2026-08-18: KIOSK is the one mode nothing re-asserts, so
     * resetting it strands the gate at OFF permanently and the user has no in-app route back. That
     * stranding is recorded here whichever way it goes, because the branch that does NOT strand is
     * the control for the branch that does.
     */
    fun navigation(prev: NativeWidgetVisibilityGate.UiMode, kept: Boolean, caller: String) {
        val msg = if (kept) {
            "GATE_MODE: navigation — KEPT at $prev (kiosk; nothing would re-assert it) (by $caller)"
        } else {
            "GATE_MODE: navigation — $prev -> OFF, awaiting the next setUiMode to restore (by $caller)"
        }
        Log.i(TAG, msg)
        PersistentLog.info(TAG, msg)
    }
}
