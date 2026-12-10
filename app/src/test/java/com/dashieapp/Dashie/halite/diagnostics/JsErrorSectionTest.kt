package com.dashieapp.Dashie.halite.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GitHub issue **#1** (Nerwyn, Lenovo ThinkSmart View, Android 8.1): HA sidebar destinations and
 * view tabs highlight but do not navigate, cleared by a WebView refresh.
 *
 * ## What this is really testing
 *
 * Not string formatting — the **reachability** of a field that already existed. The JS-error
 * buffer has been filled by `DashieWebChromeClient` for a long time, and only the crash-report
 * builder ever read it. A user-triggered diagnostics report carried the WebView version and
 * nothing else, so the report we would ask an affected user for could not contain the one signal
 * that explains his symptom: a page that renders correctly and stops routing throws a JS error
 * and produces no crash, no ANR, and nothing in the native log.
 *
 * Measured over 30 days of prod reports before this change: **0 of 4** user-sent reports carried a
 * JS error line. The legs below pin the two halves of that gap — errors are rendered when present,
 * and their absence is stated rather than silent.
 */
class JsErrorSectionTest {

    /**
     * The real shape. `DashieWebChromeClient.onConsoleMessage` formats each entry as
     * `[sourceId:lineNumber] message`, so these are what the buffer actually holds — not prose
     * invented to suit the renderer.
     */
    private val haRouterError =
        "[http://192.168.2.21:8123/frontend_latest/abc123.js:1] Uncaught (in promise) TypeError: " +
            "Cannot read properties of undefined (reading 'navigate')"
    private val chunkLoadError =
        "[http://192.168.2.21:8123/frontend_latest/def456.js:2] Uncaught SyntaxError: Unexpected token '?'"

    @Test
    fun `a captured error reaches the report`() {
        val out = JsErrorSection.render(listOf(haRouterError))

        assertTrue("the error text itself must be present, not just a count: $out",
            out.contains("Cannot read properties of undefined"))
        assertTrue("the source file and line are what make it actionable: $out",
            out.contains("frontend_latest/abc123.js:1"))
        assertTrue("the count orients the reader: $out", out.contains("1 of max 20"))
    }

    /**
     * ⚠️ THE LEG THAT MATTERS MOST, and the one a formatting-focused test would omit.
     *
     * If an empty buffer rendered nothing, a healthy page and a build that does not collect JS
     * errors would produce byte-identical reports — which is exactly the ambiguity that made #1
     * unanswerable in the first place. Absence must be stated.
     */
    @Test
    fun `an empty buffer says so, instead of vanishing`() {
        val out = JsErrorSection.render(emptyList())

        assertTrue("an empty buffer must still produce a line: $out", out.isNotBlank())
        assertTrue("it must say none were captured: $out",
            out.contains("none captured", ignoreCase = true))
        assertTrue(
            "and it must say WHAT is collected, or 'none' is unreadable — a page throwing only " +
                "warnings would look identical to a clean one: $out",
            out.contains("console.error")
        )
    }

    @Test
    fun `every buffered error is rendered, not just the last few`() {
        // The crash builder shows takeLast(5). For a live UI bug the relevant error is often the
        // FIRST one after load — the chunk that failed — with later noise stacked on top of it.
        val errors = (1..12).map { "[http://h/f$it.js:1] Error number $it" }
        val out = JsErrorSection.render(errors)

        assertTrue("the oldest error must survive: $out", out.contains("Error number 1"))
        assertTrue("and the newest: $out", out.contains("Error number 12"))
        assertEquals("one line per error, plus the header", 13, out.trim().lines().size)
    }

    @Test
    fun `a full buffer admits that older errors were dropped`() {
        val errors = (1..JsErrorSection.BUFFER_CAPACITY).map { "[http://h/f.js:1] Error $it" }
        val out = JsErrorSection.render(errors)

        assertTrue(
            "a full buffer means the first error may already be gone, and a reader concluding " +
                "'this is everything that happened' would be wrong: $out",
            out.contains("buffer full")
        )
    }

    @Test
    fun `a pathological error line is truncated, and says that it was`() {
        val huge = "[http://h/f.js:1] " + "x".repeat(5000)
        val out = JsErrorSection.render(listOf(huge))

        assertTrue("must not paste 5000 chars into the report: $out",
            out.length < 1000)
        assertTrue("a cut line must not read as the whole message: $out",
            out.contains("truncated from"))
    }

    @Test
    fun `newlines inside an error cannot forge report structure`() {
        // A JS error can contain a stack with newlines. Left raw, it would break the one-line-per
        // -error shape and could be mistaken for a new report section by anyone (or anything)
        // parsing the upload.
        val multiline = "[http://h/f.js:1] Error\n═══ FAKE SECTION ═══\n  at foo"
        val out = JsErrorSection.render(listOf(multiline))

        assertEquals("still exactly one entry line plus the header", 2, out.trim().lines().size)
        assertTrue("the text is kept, just flattened: $out", out.contains("FAKE SECTION"))
    }
}
