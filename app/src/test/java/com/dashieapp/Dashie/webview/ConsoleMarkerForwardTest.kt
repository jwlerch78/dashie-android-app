package com.dashieapp.Dashie.webview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fault injection for the D-109 console forward.
 *
 * ## Why both directions are asserted
 *
 * A forward whitelist has two failure modes and they are NOT symmetric:
 *   · **too narrow** — the marker never reaches PersistentLog, and D-109's pass produces a
 *     result-shaped non-result: an absence that cannot be told from a real absence (trap 85).
 *   · **too wide** — chatter is forwarded, PersistentLog (1MB x 3) rolls faster, and the forward
 *     shortens exactly the history it was added to preserve. That failure is silent and looks
 *     like success: the log is fuller than before.
 *
 * So "a marker forwards" alone is not enough. The negative cases below are the half that stops
 * this from quietly becoming a blanket forward the next time someone adds a marker.
 */
class ConsoleMarkerForwardTest {

    // ── Must forward: the D-109 markers, as HaUiTraversal actually emits them ────────────────
    // Strings copied from the emitting site, with the real tag prefix, so a reworded message
    // fails here rather than in a device pass three weeks later.

    @Test
    fun `forwards the arm marker`() {
        assertTrue(ConsoleMarkerForward.shouldForward("[Dashie] Subview observer armed on hui-root"))
        assertTrue(ConsoleMarkerForward.shouldForward("[DashieLite] Subview observer armed on hui-root"))
    }

    @Test
    fun `forwards the re-arm marker despite the em-dash`() {
        // The real message contains an em-dash. Matching a fragment that spans it would make the
        // whitelist depend on encoding; the entry matches the ASCII prefix instead. This asserts
        // the FULL real string still matches, which is what the device will produce.
        assertTrue(ConsoleMarkerForward.shouldForward(
            "[Dashie] hui-root replaced under the panel — re-applying and re-arming"
        ))
    }

    @Test
    fun `forwards the previously-silent retry markers`() {
        assertTrue(ConsoleMarkerForward.shouldForward(
            "[DashieLite] Subview observer waiting — hui-root not resolved after 30 attempt(s)"
        ))
        assertTrue(ConsoleMarkerForward.shouldForward(
            "[Dashie] Subview observer failed to arm (attempt 1): boom"
        ))
    }

    // ── Must NOT forward ────────────────────────────────────────────────────────────────────

    @Test
    fun `does not forward ordinary console chatter`() {
        for (line in listOf(
            "[Dashie] Kiosk styles applied",
            "Download the React DevTools for a better development experience",
            "[DashieLite] updateHeaderForSubview()",
            "Uncaught TypeError: Cannot read properties of null",
            "hui-root",                       // a bare token from the markers
            "observer",                       // ditto
            "",
        )) {
            assertFalse("should not forward: $line", ConsoleMarkerForward.shouldForward(line))
        }
    }

    @Test
    fun `is not a blanket forward`() {
        // The guard against the silent failure mode: if someone adds an over-broad entry (a bare
        // tag, or an empty string), this catches it. An empty marker would make `contains` true
        // for every line and turn the whitelist into a blanket forward that still "works".
        assertFalse(ConsoleMarkerForward.shouldForward("[Dashie] "))
        assertFalse(ConsoleMarkerForward.shouldForward("x"))
    }
}
