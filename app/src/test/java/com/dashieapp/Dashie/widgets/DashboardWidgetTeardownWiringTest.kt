package com.dashieapp.Dashie.widgets

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * D-011: the dashboard's native widgets must come off when the USER switches to kiosk, not only
 * as a side effect of the kiosk shell finishing its page load.
 *
 * ## What this is, and what it is not
 * This is a WIRING guard, asserted against source text. It cannot prove the widgets leave the
 * screen — that needs a device, and the acceptance test is a screenshot plus a `WIDGETTEARDOWN`
 * line in an uploaded log. It exists because the thing that actually failed was wiring, and
 * failed in a way nothing could observe.
 *
 * ## The failure it pins
 * 2026-09-24, John's SM-X200. He switched widget view -> kiosk. The kiosk shell page
 * demonstrably loaded (`PAGELOAD: kiosk shell ready` at 14:55:57.933, emitted two statements
 * before `onKioskShellLoaded?.invoke()` inside the same `if`). There is **not one
 * `WIDGETTEARDOWN` line** anywhere in the persistent log or in a logcat window spanning
 * 14:30:34 to 14:56:53. The widgets were still painted over the kiosk shell at 14:56:43.
 *
 * `onKioskShellLoaded` is a nullable callback invoked with `?.`. An unwired callback and a
 * callback that ran and found nothing to remove produced **identical** evidence: none. That is
 * why D-011 sat as "intermittent and niche" for 15 days.
 */
class DashboardWidgetTeardownWiringTest {

    private fun source(relative: String): File {
        for (prefix in listOf("", "app/", "../app/")) {
            val f = File("$prefix$relative")
            if (f.isFile) return f
        }
        throw AssertionError(
            "BLIND: cannot locate $relative from ${File("").absolutePath} — nothing was compared"
        )
    }

    private fun code(f: File) = f.readLines()
        .filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") }
        .joinToString("\n")

    /**
     * The user's action owns the teardown. Relying on the page-load callback alone is what
     * failed: it is one `?.` away from doing nothing at all.
     */
    @Test
    fun `the kiosk switch broadcast tears the widgets down itself`() {
        val src = code(source("src/main/java/com/dashieapp/Dashie/MainBroadcastManager.kt"))
        assertTrue(
            "BLIND: no ACTION_SWITCH_TO_KIOSK branch in MainBroadcastManager — the anchor moved",
            src.contains("ACTION_SWITCH_TO_KIOSK\" ->")
        )
        val branch = src.substringAfter("ACTION_SWITCH_TO_KIOSK\" ->").substringBefore("ACTION_SWITCH_TO_FULL")
        assertTrue(
            "ACTION_SWITCH_TO_KIOSK must call DashboardWidgetTeardown.removeAll. Without it the " +
                "only teardown is a nullable page-load callback, and on 2026-09-24 that callback " +
                "produced no WIDGETTEARDOWN line at all while the shell provably loaded.",
            branch.contains("DashboardWidgetTeardown.removeAll")
        )
        assertTrue(
            "ACTION_SWITCH_TO_KIOSK must also move the gate to KIOSK. Removal alone is not enough: " +
                "the weather rotator re-asserts setVisible(true) every 10s, so a hide that is not " +
                "backed by a mode change has a ten-second shelf life.",
            branch.contains("UiMode.KIOSK")
        )
    }

    /** Standing rule 2 — the guarded call that hid this must announce its own miss. */
    @Test
    fun `an unwired kiosk-shell callback announces itself`() {
        val src = code(source("src/main/java/com/dashieapp/Dashie/halite/DashieWebViewClient.kt"))
        assertTrue(
            "BLIND: onKioskShellLoaded is no longer invoked here — the anchor moved",
            src.contains("onKioskShellLoaded?.invoke()")
        )
        val line = src.lines().first { it.contains("onKioskShellLoaded?.invoke()") }
        assertTrue(
            "the kiosk-shell callback must log a DROP when it is not wired, or an unwired " +
                "callback stays indistinguishable from one that ran and found nothing",
            line.contains("DROP:")
        )
    }

    /**
     * The teardown's own line must keep reporting REMOVALS, not wiring. A count that cannot go
     * down is not evidence — this already fooled two readers once (see DashboardWidgetTeardown).
     */
    @Test
    fun `teardown reports removals rather than how many controllers exist`() {
        val src = code(source("src/main/java/com/dashieapp/Dashie/halite/widgets/DashboardWidgetTeardown.kt"))
        assertTrue("BLIND: removeAll is gone", src.contains("fun removeAll("))
        assertTrue(
            "the teardown line must print removals AND the wired total, so `removed 0 of 3 wired` " +
                "is legible as the vacuous case rather than reading as success",
            src.contains("removed \${removed.size} of \${wired.size} wired")
        )
        assertFalse(
            "removeWidget()'s return value must still gate the count — dropping it reintroduces " +
                "the number that cannot go down",
            src.contains("listOfNotNull(\n            \"photos\".takeIf { photo != null }")
        )
    }
}
