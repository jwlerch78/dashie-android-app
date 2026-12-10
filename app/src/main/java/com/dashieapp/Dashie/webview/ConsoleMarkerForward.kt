package com.dashieapp.Dashie.webview

/**
 * Which injected-JS console lines are worth keeping past the logcat buffer.
 *
 * ## Why this is a whitelist and not a blanket forward
 *
 * Injected JS logs to `console.log`, and `DashieWebChromeClient.onConsoleMessage` writes that to
 * `Log.println(… "WebViewConsole" …)` — **logcat only**. `PersistentLog` is never called, so any
 * question of the form *"did this happen earlier, on a device I am not holding?"* cannot be
 * answered from an uploaded diagnostics report. D-109's whole proof is that shape: *did the
 * observer re-arm when HA replaced `hui-root`* — possibly hours into a session, on a tablet nobody
 * is watching, where the failure is an **absence**.
 *
 * 🔴 **But forwarding everything would defeat its own purpose.** `PersistentLog` rotates at 1 MB
 * with 3 files kept. A busy HA page produces console output continuously, so a blanket forward
 * would roll the buffer faster and shorten exactly the history the forward exists to preserve —
 * spending the evidence window to record noise. So: an explicit, short list of markers, and adding
 * one is a deliberate act.
 *
 * ⚠️ **Match on an ASCII-safe substring.** `HaUiTraversal`'s re-arm message contains an em-dash.
 * Matching a fragment that spans it is a needless encoding dependency — the same class of problem
 * as `strings(1)` reading 0 for a UTF-8 literal that `grep -a` finds (traps 83, 88b). Match the
 * stable prefix.
 */
internal object ConsoleMarkerForward {

    /**
     * Substrings that promote a console line to [com.dashieapp.Dashie.halite.diagnostics.PersistentLog].
     *
     * Keep this short and keep each entry earning its place. Every addition costs buffer history
     * for every other question anyone will ever ask of this log.
     */
    private val MARKERS = listOf(
        // D-109 — the subview observer's lifecycle. The re-arm line is the proof that a
        // `hui-root` swap did not strand the observer; the arm line is its positive control,
        // without which a missing re-arm cannot be told from never having armed.
        "Subview observer armed on hui-root",
        "hui-root replaced under the panel",
        "Subview observer waiting",
        "Subview observer failed",

        // dashie-ha-integration#5 — the JS power engine actuates the charging switch through
        // the HA iframe, so both of its failure paths (no `evalInHaIframe`, no `hass` inside
        // the iframe) used to exist only in a WebView console, and one of them logs from
        // INSIDE the iframe. A plug that never switched was therefore indistinguishable from
        // one that was never configured. One prefix covers both paths and the throw.
        // ⚠️ Earns its place by being a DROP only: the success line is deliberately NOT
        // forwarded, so a working household spends no buffer history on this at all.
        "PowerEngine DROP:",
    )

    /** True when [message] should also be written durably. */
    fun shouldForward(message: String): Boolean = MARKERS.any { message.contains(it) }
}
