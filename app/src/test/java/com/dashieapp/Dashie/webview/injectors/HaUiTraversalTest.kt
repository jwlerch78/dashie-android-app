package com.dashieapp.Dashie.webview.injectors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [HaUiTraversal] is emitted JavaScript, so nothing in Kotlin type-checks it and nothing fails
 * loudly when it is wrong — the HA sidebar simply stays visible on someone's wall tablet.
 *
 * 🔴 Every assertion here is a fix that was already made once and then lost to a copy:
 * **D-074** (both panel names) and **D-043** (an observer that re-arms). The walk existed six
 * times; each fix reached some copies and not others, and the copy on John's Fire TV was an
 * unfixed one. These tests are what makes "fixed in one place" mean fixed.
 */
class HaUiTraversalTest {

    private val js = HaUiTraversal.script(tag = "[DashieLite]", onChange = "applyKioskStyles();")

    // ── D-074: the panel selector ────────────────────────────────────────────────────────────

    /**
     * 🔴 `ha-panel-home` is HA's newer default. A walk that queries only `ha-panel-lovelace`
     * retries forever and never arms — the fix is present in the source and unreachable on the
     * panel most users are on, which is the hardest kind of defect to see in a device test.
     */
    @Test
    fun `the walk accepts both panel names`() {
        assertTrue("ha-panel-lovelace missing", js.contains("ha-panel-lovelace"))
        assertTrue("ha-panel-home missing — D-074 regressed", js.contains("ha-panel-home"))
    }

    /** There must be no lovelace-only query left anywhere — that is the exact shape of the bug. */
    @Test
    fun `no panel query names lovelace alone`() {
        val lovelaceOnly = Regex("""querySelector\('ha-panel-lovelace'\)""")
        assertFalse(
            "a lovelace-only panel query is back: ${lovelaceOnly.find(js)?.value}",
            lovelaceOnly.containsMatchIn(js)
        )
    }

    /** The full chain, in order. A missing hop silently resolves null and styles nothing. */
    @Test
    fun `the walk goes all the way down in order`() {
        val order = listOf(
            "home-assistant", "home-assistant-main", "partial-panel-resolver",
            "ha-panel-lovelace, ha-panel-home", "hui-root"
        )
        var at = -1
        for (step in order) {
            val next = js.indexOf(step, at + 1)
            assertTrue("'$step' missing or out of order in the walk", next > at)
            at = next
        }
    }

    // ── D-043: the observer that must re-arm ─────────────────────────────────────────────────

    /**
     * The first D-043 cut observed `hui-root` once. When HA replaces `hui-root` under the panel
     * — which it does on a dashboard change — that observer is stranded and the styles never
     * re-apply. The panel-level observer is what survives that.
     */
    @Test
    fun `a second observer watches the panel so a replaced hui-root re-arms`() {
        assertEquals("expected exactly two MutationObservers", 2, Regex("new MutationObserver").findAll(js).count())
        assertTrue("the panel observer is missing", js.contains("_dashiePanelObserver.observe(r.panel.shadowRoot"))
        assertTrue("the re-arm does not call itself back", js.contains("dashieArmSubviewObserver();"))
    }

    /** Both observers are disconnected before rebinding, or every pass leaks another one. */
    @Test
    fun `observers are disconnected before being rebound`() {
        assertTrue(js.contains("if (_dashieSubviewObserver) _dashieSubviewObserver.disconnect();"))
        assertTrue(js.contains("if (_dashiePanelObserver) _dashiePanelObserver.disconnect();"))
    }

    /** Not-ready must RETRY. An early return here is a permanent no-op on a slow tablet. */
    @Test
    fun `an unresolved walk retries instead of giving up`() {
        assertEquals(2, Regex("""setTimeout\(dashieArmSubviewObserver, 1000\)""").findAll(js).count())
    }

    // ── The seam the navigation handlers depend on ───────────────────────────────────────────

    /** The nav handlers re-arm through this global after a panel swap; renaming it is silent. */
    @Test
    fun `the re-arm entry point stays globally reachable`() {
        assertTrue(js.contains("window._dashieArmSubviewObserver = dashieArmSubviewObserver;"))
    }

    // ── Per-caller parameters ────────────────────────────────────────────────────────────────

    /** Kiosk and full mode keep their own console tags, as HaParentBridgeScript does. */
    @Test
    fun `the tag and the callback are the caller's`() {
        val full = HaUiTraversal.script(tag = "[Dashie]", onChange = "reapplyStyles();")
        assertTrue(full.contains("console.log('[Dashie] Subview observer armed"))
        assertFalse("kiosk's tag leaked into the full-mode script", full.contains("[DashieLite]"))
        assertTrue(full.contains("reapplyStyles();"))
        assertFalse("kiosk's callback leaked into the full-mode script", full.contains("applyKioskStyles"))
    }

    /** The synchronous resolver the CSS path needs must stay synchronous — no retry, no observer. */
    @Test
    fun `the synchronous resolver returns rather than waiting`() {
        val fn = js.substringAfter("function dashieHuiRootShadow()").substringBefore("}")
        assertTrue(fn.contains("return r ? r.shadow : null;"))
        assertFalse("the sync resolver must not retry", fn.contains("setTimeout"))
    }
}
