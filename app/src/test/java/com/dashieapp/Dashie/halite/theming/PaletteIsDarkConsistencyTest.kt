package com.dashieapp.Dashie.halite.theming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Board row 227 — a native widget must never paint its CARD from one theme and its TEXT from another.
 *
 * ## The defect
 *
 * "Is the UI light or dark" is one fact that travelled on TWO channels: the palette pushed by the
 * webapp (`setSidebarThemeColors` → [NativeThemeManager]) and `DarkModeManager`'s stored preference.
 * The native Weather and Photo widgets took their card colour from the first and their text colour
 * from the second. When the two disagreed the widget rendered half of each — **white text on a white
 * card**, which is what John reported on the Fire TV as "the text isn't visible".
 *
 * ## Why this is a unit test and not a device walk
 *
 * Measured on a Samsung SM-X200 (2026-09-09, CDP over ADB, logcat cleared):
 *
 * ```
 * 57.630  setDarkMode(true)                    ← bridge call arrives
 * 57.635  PhotoWidgetCtrl:   isDark=false      ← NEW palette, OLD boolean
 * 57.662  DarkModeManager: setDarkMode(true)   ← the preference is written HERE, 27 ms LATER
 * 57.679  PhotoWidgetCtrl:   isDark=true       ← corrected, +44 ms
 * ```
 *
 * 🔴 **On that device it self-corrects in ~44 ms, so the device LOOKS fine.** A hardware check would
 * pass under almost any change, including a wrong one. The inconsistency is only observable in the
 * window between the two paints — which is exactly what a unit test can hold still and a device
 * cannot. John's Fire TV is the same mechanism stuck; why it stays stuck there is NOT established
 * and this test does not claim to reproduce it.
 *
 * ## What this pins
 *
 * That the flag and the colours are read from ONE snapshot. It does not pin any particular colour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PaletteIsDarkConsistencyTest {

    /**
     * [NativeThemeManager] is an object (process-global), so a value left by one test would leak
     * into the next and could make a red test look green. Reset to the "no palette yet" state.
     */
    @Before
    fun reset() {
        NativeThemeManager.reset()
    }

    @Test
    fun `no palette yet - the flag is absent and the caller's fallback is honoured`() {
        assertNull("a manager with no palette must not invent a light-or-dark answer", NativeThemeManager.getIsDark())
        // Both directions: the fallback is the CALLER's, not a hardcoded false. At boot the stored
        // preference is the only real answer, and defaulting to light would flash a light widget
        // onto a dark dashboard.
        assertTrue(NativeThemeManager.getIsDarkOr(true))
        assertFalse(NativeThemeManager.getIsDarkOr(false))
    }

    @Test
    fun `a palette push carries the flag alongside the colours`() {
        NativeThemeManager.update(bgPrimaryHex = "#FCFCFF", textPrimaryHex = "#424242", isDark = false)

        assertEquals(false, NativeThemeManager.getIsDark())
        // 🔴 THE ROW 227 ASSERTION. The caller here is a stale `true` — exactly the state measured on
        // the Samsung, where the listener re-read a preference that had not been written yet. The
        // palette must win, or the widget paints dark text against this light background.
        assertFalse(
            "a stale caller value must not override the flag that arrived WITH these colours",
            NativeThemeManager.getIsDarkOr(true)
        )
    }

    @Test
    fun `the flag and the colours move together - no update can leave them disagreeing`() {
        NativeThemeManager.update(bgPrimaryHex = "#FCFCFF", textPrimaryHex = "#424242", isDark = false)
        assertEquals(false, NativeThemeManager.getIsDark())

        // Switch to dark in a single push, as the webapp sends it.
        NativeThemeManager.update(bgPrimaryHex = "#2A2A3E", textPrimaryHex = "#FFFFFF", isDark = true)

        // The invariant: after ANY update, the flag describes the colours in the SAME update.
        assertEquals(true, NativeThemeManager.getIsDark())
        assertEquals(android.graphics.Color.parseColor("#2A2A3E"), NativeThemeManager.getBgPrimary())
        assertTrue(NativeThemeManager.getIsDarkOr(false))
    }

    @Test
    fun `an old webapp build that omits the flag leaves the previous value alone`() {
        NativeThemeManager.update(bgPrimaryHex = "#2A2A3E", isDark = true)
        assertEquals(true, NativeThemeManager.getIsDark())

        // A push with no `isDark` (older JS). Null must mean "not carried", never "false" — treating
        // a missing field as light is how a dark household would get a light-painted widget.
        NativeThemeManager.update(bgPrimaryHex = "#2A2A3E", isDark = null)

        assertEquals(
            "a push that omits the flag must not silently reset it to light",
            true,
            NativeThemeManager.getIsDark()
        )
    }

    @Test
    fun `listeners observe the flag and the colours already consistent`() {
        NativeThemeManager.update(bgPrimaryHex = "#FCFCFF", textPrimaryHex = "#424242", isDark = false)

        // The real consumer is a listener that repaints. It must never be able to observe the new
        // colours beside the old flag — that intermediate state is the bug, so assert from INSIDE
        // the callback rather than after it.
        val observed = mutableListOf<Pair<Int?, Boolean?>>()
        val listener: () -> Unit = {
            observed.add(NativeThemeManager.getBgPrimary() to NativeThemeManager.getIsDark())
        }
        NativeThemeManager.addListener(listener)
        try {
            NativeThemeManager.update(bgPrimaryHex = "#2A2A3E", textPrimaryHex = "#FFFFFF", isDark = true)
        } finally {
            NativeThemeManager.removeListener(listener)
        }

        assertEquals(1, observed.size)
        assertEquals(
            "the listener saw the new colours with the wrong flag — that renders half light, half dark",
            android.graphics.Color.parseColor("#2A2A3E") to true,
            observed[0]
        )
    }
}
