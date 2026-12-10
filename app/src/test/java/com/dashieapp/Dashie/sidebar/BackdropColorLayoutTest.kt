package com.dashieapp.Dashie.sidebar

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 204 — the sidebar backdrop strip must match WHAT IS BEHIND IT.
 *
 * ## The defect
 *
 * `currentBackdropColor()` preferred the theme's `gridGap`, on the documented rationale that the
 * strip should unify with the dashboard's gap area. True in widgets layout; **false in HA/kiosk
 * layout**, where the webview shows Home Assistant's own page and there is no Dashie gap area —
 * so the strip painted a periwinkle band around the white rounded panel.
 *
 * Device-confirmed on a Samsung tablet (2026-09-07):
 * `currentBackdropColor: themedStripBackdrop → #FF9EB4FE` against a light HA dashboard.
 *
 * 📌 The old code never consulted the layout at all — it read `backdropNeutral` (fullscreen-modal
 * path only) and the theme. Not a decision that outlived its reason; one whose reason was never
 * encoded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackdropColorLayoutTest {

    private val gridGap = 0xFF9EB4FE.toInt()   // the periwinkle actually observed on the device
    private val panel = 0xFFFFFFFF.toInt()     // the white rounded panel it was banding against

    /** THE LEG: HA/kiosk layout must not paint the gap colour. */
    @Test
    fun `HA layout uses the panel colour, not gridGap`() {
        val (color, source) = resolveBackdropColor(
            backdropNeutral = false,
            showsDashboard = false,
            themedStripBackdrop = gridGap,
            panelBackdrop = panel,
            isDarkMode = false
        )

        assertNotEquals(
            "HA/kiosk layout must NOT paint gridGap — there is no dashboard gap area behind " +
                "the strip, so it reads as a stray band framing the panel (the reported bug)",
            gridGap,
            color
        )
        assertEquals("HA layout should match the panel so the two read as one surface", panel, color)
        assertEquals("PANEL (HA/kiosk layout — no dashboard gap area to unify with)", source)
    }

    /**
     * The control that stops the fix becoming "never use gridGap". Widgets layout is the case
     * gridGap was chosen for and it must be untouched.
     */
    @Test
    fun `widgets layout still uses gridGap`() {
        val (color, source) = resolveBackdropColor(
            backdropNeutral = false,
            showsDashboard = true,
            themedStripBackdrop = gridGap,
            panelBackdrop = panel,
            isDarkMode = false
        )

        assertEquals("widgets layout is exactly what gridGap is for — unchanged", gridGap, color)
        assertEquals("gridGap (widgets layout)", source)
    }

    /**
     * The transition hold outranks the layout: during a reload nothing is painted behind the
     * strip, so there is nothing to match.
     */
    @Test
    fun `the neutral transition hold wins over the layout term`() {
        val (light, _) = resolveBackdropColor(
            backdropNeutral = true,
            showsDashboard = false,
            themedStripBackdrop = gridGap,
            panelBackdrop = panel,
            isDarkMode = false
        )
        val (dark, _) = resolveBackdropColor(
            backdropNeutral = true,
            showsDashboard = false,
            themedStripBackdrop = gridGap,
            panelBackdrop = panel,
            isDarkMode = true
        )

        assertEquals(Color.WHITE, light)
        assertEquals(Color.BLACK, dark)
    }

    /**
     * An un-themed kiosk (HA user who never signed into Dashie and never chose a theme) must fall
     * to neutral rather than to gridGap — gridGap is the wrong quantity in HA layout by
     * construction, so it must not be reachable as a fallback there.
     */
    @Test
    fun `an un-themed HA device falls to neutral, never to gridGap`() {
        val (color, source) = resolveBackdropColor(
            backdropNeutral = false,
            showsDashboard = false,
            themedStripBackdrop = gridGap,
            panelBackdrop = null,
            isDarkMode = false
        )

        assertNotEquals(
            "gridGap must not be reachable as a fallback in HA layout",
            gridGap,
            color
        )
        assertEquals(Color.WHITE, color)
        assertEquals("NEUTRAL (HA/kiosk layout, no panel colour pushed)", source)
    }

    /**
     * Dark HA theme is why the HA branch resolves to the PANEL rather than the neutral used for
     * transition holds: neutral white would band against a dark HA dashboard just as visibly as
     * periwinkle did against a light one.
     */
    @Test
    fun `a dark HA device matches the panel, not white`() {
        val darkPanel = 0xFF1C1C1E.toInt()
        val (color, _) = resolveBackdropColor(
            backdropNeutral = false,
            showsDashboard = false,
            themedStripBackdrop = gridGap,
            panelBackdrop = darkPanel,
            isDarkMode = true
        )

        assertEquals("must match the panel, not fall back to a neutral", darkPanel, color)
    }
}
