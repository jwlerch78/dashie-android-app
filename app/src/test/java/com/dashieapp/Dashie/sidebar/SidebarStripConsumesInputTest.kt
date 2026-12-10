package com.dashieapp.Dashie.sidebar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * D-003b: the native sidebar strip must consume input its children don't, so a
 * click on the strip cannot reach the WebView underneath.
 *
 * ## The failure it pins
 *
 * gohamstergo, GitHub #3, 09-05: *"When clicking (via USB mouse) on buttons on the
 * Dashie sidebar, it seems to click-through and interact with the HA Dashboard
 * beneath"* — and later, *"i just armed my house alarm when sending diagnostics XD."*
 *
 * Reproduced 2026-09-25 on a Fire TV Stick 4K Max with a physical USB mouse: six
 * trusted mouse events reached the Home Assistant document while John was clicking
 * the Kotlin strip. Only the icon buttons were `clickable`, so every other pixel of
 * the 69dp panel passed straight through to `dashboardWebView`, which is full-screen
 * (`0,0-1920,1080`) underneath.
 *
 * The dead area was most of the strip: ~24dp either side of each 54px icon, 9px
 * between rows, and in KIOSK mode — where the view-switcher buttons are `GONE` —
 * the entire 404px `sidebarStripTopSpacer`.
 *
 * ## Why this is a source-text guard and not a behavioural test
 *
 * What failed is a missing XML attribute. There is no logic to exercise: the defect
 * is that a view does not consume, which needs a real view hierarchy and a real
 * input event to observe. The acceptance test is on-device — clicks on the strip's
 * dead zones producing ZERO entries in HA's document, with a click on bare HA still
 * registering as the positive control.
 *
 * ## ⚠️ The assertion that matters most is [rootMustNotBeClickable]
 *
 * `sidebarStripRoot` is `match_parent` × `match_parent`. Making IT clickable would
 * "fix" the click-through by swallowing every WebView interaction on the screen —
 * a far worse bug, and an easy mistake for someone who reads only the symptom.
 * `MainActivity:1499` already carries the same warning for the dim path.
 */
class SidebarStripConsumesInputTest {

    private val layout: String by lazy {
        val f = File("src/main/res/layout/sidebar_strip.xml")
        assertTrue("sidebar_strip.xml not found at ${f.absolutePath}", f.exists())
        f.readText()
    }

    /** The attributes declared on the element carrying [id], up to its first `>`. */
    private fun elementWith(id: String): String {
        val marker = "android:id=\"@+id/$id\""
        val at = layout.indexOf(marker)
        assertTrue("$id not present in sidebar_strip.xml", at >= 0)
        val open = layout.lastIndexOf('<', at)
        val close = layout.indexOf('>', at)
        assertTrue("could not bound the $id element", open in 0 until close)
        return layout.substring(open, close)
    }

    @Test
    fun panelConsumesWhatItsChildrenDoNot() {
        val panel = elementWith("sidebarStripPanel")
        assertTrue(
            "sidebarStripPanel must be clickable so input landing on the strip " +
                "background, icon margins or the top spacer is consumed instead of " +
                "falling through to dashboardWebView (D-003b)",
            panel.contains("android:clickable=\"true\"")
        )
    }

    @Test
    fun panelIsNotFocusable() {
        // Load-bearing on Fire TV / Echo Show: a clickable view can be pulled into
        // D-pad focus order, and a focus trap on the panel would be worse than the
        // click-through it fixes.
        val panel = elementWith("sidebarStripPanel")
        assertTrue(
            "sidebarStripPanel must declare focusable=false explicitly — clickable " +
                "alone can make it a D-pad focus candidate on TV devices",
            panel.contains("android:focusable=\"false\"")
        )
    }

    @Test
    fun rootMustNotBeClickable() {
        // sidebarStripRoot is match_parent x match_parent. Clickable here would
        // consume the whole screen and make the WebView entirely inert.
        val root = elementWith("sidebarStripRoot")
        assertTrue(
            "sidebarStripRoot is full-screen — making it clickable would swallow " +
                "EVERY WebView interaction, not just strip clicks. Consume on " +
                "sidebarStripPanel (the 69dp strip) instead.",
            !root.contains("android:clickable=\"true\"")
        )
    }

    @Test
    fun panelIsNarrowNotFullScreen() {
        // Guards the shape of the fix: consuming is only safe because the panel is
        // a narrow strip. If this ever becomes match_parent, the consume above
        // silently turns into the full-screen block that rootMustNotBeClickable
        // exists to prevent.
        val panel = elementWith("sidebarStripPanel")
        val width = Regex("android:layout_width=\"([^\"]+)\"").find(panel)?.groupValues?.get(1)
        assertEquals(
            "sidebarStripPanel must stay a fixed-width strip; a match_parent panel " +
                "that also consumes input would block the whole WebView",
            "69dp", width
        )
    }
}
