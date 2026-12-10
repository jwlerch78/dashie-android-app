package com.dashieapp.Dashie.halite.diagnostics

/**
 * Render the WebView JS-error block for a **user-triggered** diagnostics report.
 *
 * ## Why this exists (GitHub issue #1, and the class of bug it stands for)
 *
 * `DashieWebChromeClient` has recorded the last 20 `console.error`s from the WebView since long
 * before this file — but only the **crash-report** builder ever read them. A user-triggered
 * "send diagnostics" carried a `WEBVIEW INFO` section containing exactly one line, the version
 * string. Measured over 30 days of prod reports: **0 of 4** user-sent reports carried a JS error,
 * against 1 of 180 crash reports.
 *
 * That gap is what makes issue #1 undebuggable. The reporter's symptom — HA sidebar destinations
 * and view tabs *highlight but do not navigate*, cleared by a WebView refresh — is the signature
 * of the frontend router or a lazily-loaded panel chunk throwing. **It shows up as a JS error and
 * as nothing else**: no crash, no ANR, nothing in the native log. So the one report we could ask
 * the reporter for could not have contained the one field that would answer it.
 *
 * ⚠️ **An absent section and a healthy page must not look the same** — that ambiguity is the whole
 * defect. So an empty buffer prints an explicit "none captured" line naming what the buffer does
 * and does not record, rather than the section silently disappearing. A reader must be able to
 * tell "this page threw nothing" from "we do not collect this".
 *
 * Pure and Android-free so it can be tested directly.
 */
internal object JsErrorSection {

    /** Matches `DashieWebChromeClient.MAX_JS_ERRORS`. Only used for the "n of max" wording. */
    const val BUFFER_CAPACITY = 20

    /**
     * One error line can be arbitrarily long (a stack-bearing message, a data: URL). Cap it so a
     * pathological page cannot push the rest of the report past the upload limit — the earlier
     * entries are the ones that explain a wedged router, and truncation is marked so nobody reads
     * a cut line as the whole message.
     */
    const val MAX_LINE_CHARS = 300

    /**
     * @param errors newest-last, as `DashieWebChromeClient.getRecentJsErrors()` returns them.
     */
    fun render(errors: List<String>): String {
        if (errors.isEmpty()) {
            return buildString {
                appendLine("Recent JS Errors: none captured this session")
                appendLine(
                    "  (console.error only — not warnings; last $BUFFER_CAPACITY kept; " +
                        "cleared after a crash report is uploaded)"
                )
            }
        }

        return buildString {
            val capped = if (errors.size >= BUFFER_CAPACITY) " (buffer full — older errors dropped)" else ""
            appendLine("Recent JS Errors (${errors.size} of max $BUFFER_CAPACITY)$capped:")
            // Newest LAST, matching the buffer's own order — a reader scanning for "what happened
            // just before I hit send" wants the bottom of the list, the same place the persistent
            // log puts its most recent line.
            errors.forEach { appendLine("  - ${truncate(it)}") }
        }
    }

    private fun truncate(line: String): String {
        val flat = line.replace('\n', ' ').replace('\r', ' ').trim()
        return if (flat.length <= MAX_LINE_CHARS) flat
        else flat.take(MAX_LINE_CHARS) + "… (truncated from ${flat.length} chars)"
    }
}
