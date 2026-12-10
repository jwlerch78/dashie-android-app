package com.dashieapp.Dashie.util

import com.dashieapp.Dashie.halite.diagnostics.PersistentLog

/**
 * **Standing rule 2, on the last route to Settings a customer has.**
 *
 * ⚠️ "Row 183" is a BOARD row (2026-09-06), NOT `JS_KOTLIN_CONTRACTS.md` row 183, which is the unrelated Freeform
 * prompt assembly order. Grepping the contracts file for 183 lands on the wrong row (KS 10-17, verified by O).
 *
 * Row 183, 2026-09-06: N observed Settings unreachable on an HA-only device with HA down, and X
 * traced both branches and could not make the code do it (`9b26cec59`). The mechanism that looked
 * responsible — the CC gate's `OVERLAY_FULL_ONLY` plus `WebViewRetryManager` — does not apply: the
 * kiosk shell loads from APK assets, `onKioskShellReady` disables retries, and iframe navigations
 * never reach the gate.
 *
 * What the trace DID find is the reason the observation is unexplainable rather than explained:
 * **the route to Settings has several guards in a row, and every one of them is silent.** A tap
 * that produces no log and no screen is indistinguishable from a tap that never happened, so
 * nobody can say which guard declined — or whether any did.
 *
 * ## Why one marker rather than five ad-hoc log lines
 *
 * These sites sit in four files across four packages, and they are one story: *the user asked for
 * a native surface and did not get it.* One grep has to find all of them —
 *
 * ```
 * adb logcat | grep NATIVE-ROUTE
 * ```
 *
 * — otherwise the next person debugging this needs to know all five call sites in advance, which
 * is the situation this row is already stuck in. The shared constant is also what the tests assert
 * on, so the marker cannot drift in the source while the test keeps passing against its own copy.
 *
 * ⚠️ **These are MARKERS, not guards.** Nothing here changes behaviour: every site still declines
 * exactly as it did, and the value it was given is unchanged. If a fix is ever warranted it is a
 * separate unit with its own proof — a marker that quietly started repairing things would be worse
 * than the silence it replaces, because the log would then describe a path nobody took.
 */
object NativeRouteDrop {

    /** The one grep. Distinctive on purpose — `DROP:` alone is used across the codebase. */
    const val MARKER = "DROP: NATIVE-ROUTE"

    private const val TAG = "NativeRouteDrop"

    /**
     * @param site  where the route stopped, specific enough to distinguish it from its neighbours
     *   — two guards one call apart must not produce the same line, or the marker cannot say which
     *   of them declined, which is the whole point.
     * @param lost  what was null / missing, i.e. the value the decision was made on.
     * @param effect what the user sees, in their terms. A log line that names an internal symbol
     *   and stops does not tell the next reader whether it mattered.
     */
    fun drop(site: String, lost: String, effect: String) {
        sink("$MARKER $site — $lost; $effect")
    }

    /**
     * Where a drop line goes: PersistentLog (`dashie_events.log`), so a drop outlives the Fire's rotating logcat buffer
     * (O 10-17). Tests swap it to record lines exactly.
     *
     * 🔴 COUNT DROPS IN `dashie_events.log`, NEVER IN LOGCAT. PersistentLog ALSO writes each line to logcat, TWICE,
     * byte-identical (itself, then DiagnosticBuffer: PersistentLog.kt log(), DiagnosticBuffer.kt), and only once when
     * it is not initialized. So a logcat count is 2× or 1× depending on state nobody at the call site can see. That is
     * why this REPLACES the old Log.w rather than adding to it, which would have made it 3×.
     *
     * ⚠️ This does NOT make drops readable in the field on a shipped build: `run-as` fails on release-signed builds
     * (sideload / prod / amazon; DP measured `package not debuggable`, 10-17). Debuggable builds (.staging) can read it.
     */
    @Volatile internal var sink: (String) -> Unit = { PersistentLog.warn(TAG, it) }

    /**
     * Open the Control Center, or say why not. Two call sites in `MainActivity` reach it — the
     * SIDEBAR entry and the JS-BRIDGE route — and both were a bare `?.show()`.
     *
     * A helper rather than two inline blocks for two reasons, in this order: the seam rule (they
     * are the same decision, and a hand-copy is how the two lines drift), and because `MainActivity`
     * is a file under an enforced size budget — instrumenting it must not be the thing that pushes
     * it over. `route` keeps the two distinguishable, which is the entire point of the marker.
     */
    fun controlCenterShowOrDrop(route: String, show: (() -> Unit)?) {
        if (show != null) { show(); return }
        drop(
            site = "MainActivity/$route controlCenterShow",
            lost = "controlCenterOverlay is null",
            effect = "the $route Control Center open does nothing — no Settings route this way"
        )
    }

    /** The factory declined, so the overlay will not exist for the life of this Activity. */
    fun controlCenterNotBuilt() = drop(
        site = "MainActivity.initializeControlCenter",
        lost = "MainControlCenterFactory.create returned null",
        effect = "controlCenterOverlay stays null for the life of this Activity"
    )
}
