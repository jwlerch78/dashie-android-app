package com.dashieapp.Dashie.widgets

import com.dashieapp.Dashie.halite.widgets.GateModeLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D-169 positive control for [GateModeLog.callSite].
 *
 * ## Why this test exists at all
 *
 * `callSite()` walks a stack trace and filters frames by class name. If that filter is wrong — one
 * frame off, a skip pattern too greedy, line numbers stripped — it does not throw. It returns
 * `"unknown"`, or it names the logger itself, forever. Every gate transition would still be logged,
 * the log would still look populated and plausible, and the one field the whole D-169 change exists
 * to add would be worthless. That is trap 13: an instrument reporting confidently about something
 * it never actually inspected.
 *
 * So the assertions below are deliberately about what callSite must NOT return as much as what it
 * must. A test that only checked "returns a non-empty string" would pass on `"unknown"`.
 */
class GateModeLogCallSiteTest {

    private fun helperThatCalls(): String = GateModeLog.callSite()

    @Test
    fun `names the immediate caller, not the logger and not unknown`() {
        val site = GateModeLog.callSite()

        assertNotEquals("callSite fell through its filter and named nothing", "unknown", site)
        assertTrue(
            "callSite named itself or the gate instead of the caller: $site",
            // Trailing dot matters: this test class is itself named GateModeLog*, and a bare
            // prefix check would reject the correct answer.
            !site.startsWith("GateModeLog.") && !site.startsWith("NativeWidgetVisibilityGate.")
        )
        assertTrue("expected this test class in the call site, got: $site", site.startsWith("GateModeLogCallSiteTest."))
        assertTrue("expected the calling method name, got: $site", site.contains("names the immediate caller"))
    }

    @Test
    fun `distinguishes two different call sites`() {
        val direct = GateModeLog.callSite()
        val viaHelper = helperThatCalls()

        // The whole value of the field is telling two callers apart. If the walk is off by a frame
        // or pinned to a fixed depth, these collapse to the same string and the log cannot answer
        // "who asserted this mode" — which is the question D-168 needed.
        assertNotEquals("two distinct call sites produced the same name", direct, viaHelper)
        assertTrue("helper site wrong: $viaHelper", viaHelper.contains("helperThatCalls"))
    }

    @Test
    fun `reports a real line number`() {
        val site = GateModeLog.callSite()
        val line = site.substringAfterLast(':').toIntOrNull()
        assertTrue("no parseable line number in: $site", line != null && line > 0)
    }

    @Test
    fun `shape is Class dot method colon line`() {
        val site = GateModeLog.callSite()
        assertEquals("unexpected shape: $site", 2, site.split(':').size)
        assertTrue("missing class-dot-method separator: $site", site.substringBefore(':').contains('.'))
    }
}
