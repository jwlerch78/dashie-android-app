package com.dashieapp.Dashie.webview.injectors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * These constants exist to be byte-identical to what the three injectors already inject, so that
 * adopting them is provably not a behavior change. That property is invisible at compile time —
 * a stray character here changes what a wall tablet renders and nothing fails — so the exact text
 * is pinned.
 */
class HaUiHidingCssTest {

    /** Pinned verbatim: this is the text measured in all three injectors on 2026-09-24. */
    @Test
    fun `the shared button-hiding body is exactly what the injectors carry`() {
        assertEquals(
            "display:none !important;visibility:hidden !important;width:0 !important;" +
                "height:0 !important;overflow:hidden !important;opacity:0 !important;" +
                "pointer-events:none !important;",
            HaUiHidingCss.HIDE_BUTTON_RULES
        )
    }

    /**
     * 🔴 Bubble Card centres its popups off `--mdc-drawer-width`. Drop these and popups sit
     * off-centre whenever the sidebar is hidden — which reads as a Bubble Card bug, in a file
     * about hiding the sidebar, and is the kind of rule someone deletes as cosmetic.
     */
    @Test
    fun `the drawer-width vars keep Bubble Card popups centred`() {
        val css = HaUiHidingCss.DRAWER_WIDTH_VARS
        assertTrue("the global var rule is missing", css.contains("*{--mdc-drawer-width:0px !important;"))
        assertTrue("custom cards read these off the document root", css.contains(":root, html, body, home-assistant{"))
        assertTrue("the bubble-specific override is missing", css.contains(".bubble-pop-up{left:50% !important;"))
        assertTrue(css.contains("[class*=\"bubble\"]"))
    }

    /** Both positional rules must carry the SAME body — they were briefly mis-measured as differing. */
    @Test
    fun `both toolbar-button rules use the one shared body`() {
        assertTrue(HaUiHidingCss.SEARCH_BY_POSITION.endsWith("{${HaUiHidingCss.HIDE_BUTTON_RULES}}"))
        assertTrue(HaUiHidingCss.ASSISTANT_BY_POSITION.endsWith("{${HaUiHidingCss.HIDE_BUTTON_RULES}}"))
        assertEquals(
            "ha-icon-button[slot=\"actionItems\"]:first-of-type",
            HaUiHidingCss.SEARCH_BY_POSITION.substringBefore("{")
        )
        assertEquals(
            "ha-icon-button[slot=\"actionItems\"]:nth-of-type(2)",
            HaUiHidingCss.ASSISTANT_BY_POSITION.substringBefore("{")
        )
    }

    /**
     * ⚠️ The divergent clusters must NOT drift in here. If a later hand adds one of these
     * selectors to this file, it has taken a behavior decision that D-123 says is still open.
     */
    @Test
    fun `the two divergent clusters stay out of the shared file`() {
        val shared = listOf(
            HaUiHidingCss.HIDE_BUTTON_RULES, HaUiHidingCss.DRAWER_WIDTH_VARS,
            HaUiHidingCss.MENU_BUTTON, HaUiHidingCss.TOOLBAR, HaUiHidingCss.HEADER_CHROME,
            HaUiHidingCss.SEARCH_BY_POSITION, HaUiHidingCss.ASSISTANT_BY_POSITION,
            // added 09-24 with the D-003a fix: the modern-drawer rules are shared, so they are
            // subject to the same guard — they must not smuggle a divergent MDC selector in.
            HaUiHidingCss.MODERN_DRAWER_HIDE, HaUiHidingCss.MODERN_SIDEBAR_WIDTH_VARS
        ).joinToString("")
        for (sel in listOf("#drawer{", ".mdc-drawer{", "aside{", ".mdc-drawer-app-content{",
                           ".mdc-top-app-bar{", "app-header{", "#view{")) {
            assertTrue(
                "'$sel' differs between the three injectors (D-123) and must not be shared yet",
                !shared.contains(sel)
            )
        }
    }

    /**
     * ⚠️ Comment lines are stripped before matching, and the reason is not hypothetical: the
     * first run of the assertion below went red on THIS fix's own comment in
     * MainHaKioskCssInjector, which explains that the file has no `document.head` injection. A
     * predicate that matches the defect's NAME instead of the defect. `HaParentBridgeScriptTest`
     * records the identical trap; the note did not stop it being repeated, so it is repeated here.
     */
    private fun code(f: java.io.File) = f.readLines()
        .filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") }
        .joinToString("\n")

    private fun source(relative: String): java.io.File {
        for (prefix in listOf("", "app/", "../app/")) {
            val f = java.io.File("$prefix$relative")
            if (f.isFile) return f
        }
        throw AssertionError(
            "BLIND: cannot locate $relative from ${java.io.File("").absolutePath} — " +
                "nothing was compared, which is NOT a pass"
        )
    }

    /**
     * D-003a: all three injectors must carry the modern-drawer rules, and must still carry the
     * MDC ones.
     *
     * This chain has shipped three half-fixes (D-002, D-003a, D-043) for one reason: a change
     * landed in some copies and not others, and nothing failed. The modern rules are SHARED
     * precisely so that cannot recur — this test is what makes "shared" enforceable rather than
     * aspirational.
     *
     * Behavioural proof that the rules actually collapse HA's drawer lives in
     * `test-rig/js/sidebar-hide-harness.js`, which renders HA's own vendored stylesheet in
     * headless Chrome and measures the painted width. It reproduces the reporter's uploaded
     * number (255px) before the fix and 0 after. A string test cannot do that, which is exactly
     * how the MDC-only rules shipped and stayed green for 19 days.
     */
    @Test
    fun `every injector carries the modern drawer rules and keeps the MDC ones`() {
        val injectors = mapOf(
            "KioskCssInjector" to "src/main/java/com/dashieapp/Dashie/halite/KioskCssInjector.kt",
            "HaUiHidingInjector" to
                "src/main/java/com/dashieapp/Dashie/webview/injectors/HaUiHidingInjector.kt",
            "MainHaKioskCssInjector" to
                "src/main/java/com/dashieapp/Dashie/MainHaKioskCssInjector.kt"
        ).mapValues { code(source(it.value)) }

        for ((name, src) in injectors) {
            assertTrue(
                "BLIND: $name has no SIDEBAR_CSS — the anchor moved and this test is comparing nothing",
                src.contains("const SIDEBAR_CSS =")
            )
            assertTrue(
                "$name does not reference HaUiHidingCss.MODERN_DRAWER_HIDE. On HA 2026.6+ its " +
                    "sidebar rules match nothing and the sidebar stays on screen (D-003a).",
                src.contains("\${HaUiHidingCss.MODERN_DRAWER_HIDE}")
            )
            assertTrue(
                "$name dropped the MDC drawer rules. Anyone below HA 2026.6 still needs them — " +
                    "including John's own box at core 2026.5.4. The fix is ADDITIVE.",
                src.contains(".mdc-drawer-app-content{")
            )
        }

        // The light-DOM half goes only where a document.head injection exists.
        for (name in listOf("KioskCssInjector", "HaUiHidingInjector")) {
            assertTrue(
                "$name must also zero --ha-sidebar-width in the LIGHT DOM, or custom cards " +
                    "(Bubble Card) inset popups for a sidebar that is no longer on screen",
                injectors[name]!!.contains("\${HaUiHidingCss.MODERN_SIDEBAR_WIDTH_VARS}")
            )
            assertTrue(
                "BLIND: $name has no document.head injection, so the assertion above is vacuous",
                injectors[name]!!.contains("document.head")
            )
        }
        // ...and deliberately NOT in mainha, which has no head injection at all. Asserted so the
        // gap is a recorded decision rather than something a later reader assumes is an oversight.
        assertTrue(
            "MainHaKioskCssInjector has gained a document.head injection — if so it should now " +
                "also carry MODERN_SIDEBAR_WIDTH_VARS, and D-003a's note about full/linked mode " +
                "being uncorrected needs updating",
            !injectors["MainHaKioskCssInjector"]!!.contains("document.head")
        )
    }
}
