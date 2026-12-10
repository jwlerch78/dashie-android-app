package com.dashieapp.Dashie.sidebar

/**
 * Who reserved the space the native sidebar strip occupies — and a loud answer when nobody did.
 *
 * ## 🔴 The defect this exists to make visible (row 157, Guest Office Fire TV, 2026-09-04)
 * The dashboard rendered with the native sidebar drawn OVER it: widgets misplaced, highlight
 * wrong, sidebar unreachable. The inset is a **two-owner** decision:
 *  · Kotlin sets the WebView `leftMargin` only when it believes JS is *not* doing it
 *    (`jsLayoutOwnsOffset`); in full Dashie mode it defers to the JS canvas.
 *  · JS (`js/core/native-sidebar-layout.js`) sets `--native-sidebar-offset` from the same
 *    pinned/width inputs.
 *
 * When Kotlin defers and JS then also computes 0, **nobody has reserved the strip** — and the
 * app looked exactly as broken as a layout bug while being, in each half, individually correct.
 *
 * ⚠️ It emitted **no marker in either language**. `applyWebViewLeftMarginForKioskMode` returns
 * before its `Log.i` whenever the margin is already what it should be — and the failing state is
 * *stable* (0, still 0) — while the JS half logged at `debug`. Diagnosis cost a live session with
 * a human at the TV, and the reinstall that fixed it wiped the state, so which input was zero is
 * permanently unknowable for that device.
 *
 * ## What this deliberately does NOT do
 * It does not repair anything. An unpinned sidebar is a legitimate user choice, and forcing
 * `dashMenuPinned = true` at boot would silently overwrite a real preference to paper over a
 * layout bug. This names the responsible input so the next occurrence is one log line instead of
 * one session. Mirrors `classifyZeroOffsetCause()` on the JS side.
 *
 * Pure by design — no Android types, no controller state — so every branch is unit-testable
 * without a device, which is what lets the rule-9 injections below be run at all.
 */
object SidebarOffsetOwnership {

    /**
     * @return a `DROP:` message when the strip occupies space that this side has not reserved
     *         and is trusting the JS canvas to reserve, or `null` when the state is accounted for.
     */
    fun unownedOffsetDrop(
        sidebarOccupiesSpace: Boolean,
        targetMargin: Int,
        jsLayoutOwnsOffset: Boolean,
        pinned: Boolean,
        enabled: Boolean,
        locked: Boolean,
        gateSuppressed: Boolean
    ): String? {
        // Not occupying space (hidden, or an unpinned overlay) ⇒ a zero margin is correct.
        if (!sidebarOccupiesSpace) return null
        // This side DID reserve the space ⇒ owned, nothing to report.
        if (targetMargin != 0) return null
        // Occupying space, reserved nothing, and NOT deferring ⇒ a different bug, but not the
        // handoff gap this reports; saying "deferring to JS" here would be a false explanation.
        if (!jsLayoutOwnsOffset) return null

        return "DROP: sidebar occupies space but this side reserved 0 — deferring to the JS " +
            "canvas (jsLayoutOwnsOffset=true). If the dashboard is NOT inset, the JS half " +
            "computed 0 too and nobody reserved the strip. Inputs here: pinned=$pinned " +
            "enabled=$enabled locked=$locked gateSuppressed=$gateSuppressed. The JS half's " +
            "inputs (pinned, widthPx, orientation) are logged by NativeSidebarLayout — read both."
    }

    /** Identity of a reported state, so the DROP names each distinct state once rather than spamming. */
    fun stateKey(pinned: Boolean, enabled: Boolean, locked: Boolean, gateSuppressed: Boolean): String =
        "$pinned/$enabled/$locked/$gateSuppressed"
}
