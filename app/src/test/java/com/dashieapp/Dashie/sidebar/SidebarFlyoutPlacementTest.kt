package com.dashieapp.Dashie.sidebar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [SidebarFlyout.place] — where a flyout goes beside its parent popout, and when it gives up.
 *
 * John, 2026-10-20: *"to the right or replace like today if no room"*. Giving up (null) is what makes the caller
 * replace, so the null legs are the fallback's contract, each paired with a CONTROL that differs only in the one
 * input under test — otherwise a `place` that returned null for everything would pass them.
 * The LEFT legs exist because the strip is `Gravity.START` under `supportsRtl="true"` (see the class KDoc): on an
 * RTL locale the parent sits at the right edge, and "right only" would mean the flyout never opens there.
 */
class SidebarFlyoutPlacementTest {

    private val screen = 1280
    private val gap = 8
    private val safe = 16
    private val top = 8

    /** A 286-wide parent at the left edge, like the hamburger beside a 78-px strip, bottom at 611. */
    private fun leftParent(rowTop: Int = 300, width: Int = 286, height: Int = 200) = SidebarFlyout.place(
        parentLeft = 86, parentRight = 372, parentBottom = 611, rowTop = rowTop,
        width = width, height = height, screenWidth = screen, gap = gap, safeMargin = safe, topMargin = top,
    )

    @Test fun `opens to the RIGHT of the parent, top aligned with the row`() {
        val p = leftParent()!!
        assertEquals("right", p.side)
        assertEquals(372 + gap, p.x)
        assertEquals(300, p.y)
        assertEquals(SidebarFlyout.WRAP, p.height)
    }

    @Test fun `MIRRORS to the LEFT when the parent is at the right edge - the RTL case`() {
        val p = SidebarFlyout.place(
            parentLeft = 908, parentRight = 1194, parentBottom = 611, rowTop = 300,
            width = 286, height = 200, screenWidth = screen, gap = gap, safeMargin = safe, topMargin = top,
        )!!
        assertEquals("left", p.side)
        assertEquals(908 - gap - 286, p.x)
    }

    @Test fun `no room on EITHER side gives up so the caller replaces - with a control`() {
        // A parent filling the middle of a narrow screen: 286 fits on neither side.
        fun narrow(width: Int) = SidebarFlyout.place(
            parentLeft = 200, parentRight = 500, parentBottom = 611, rowTop = 300,
            width = width, height = 200, screenWidth = 700, gap = gap, safeMargin = safe, topMargin = top,
        )
        assertNull("286 px fits neither side of a 700-px screen", narrow(286))
        assertNotNull("CONTROL: a 150-px flyout fits on the same screen, so the null is about width", narrow(150))
    }

    @Test fun `a row near the parent's bottom pulls the flyout UP so it never hangs below the parent`() {
        val p = leftParent(rowTop = 560, height = 200)!!
        assertEquals("bottom must line up with the parent's bottom (611)", 611 - 200, p.y)
    }

    @Test fun `a row above the top margin is clamped to the margin`() {
        assertEquals(top, leftParent(rowTop = 0)!!.y)
    }

    @Test fun `a flyout taller than the room beside the parent is capped to that room`() {
        val p = leftParent(height = 900)!!
        assertEquals(top, p.y)
        assertEquals(611 - top, p.height)
    }

    @Test fun `a flyout with no measured size is refused rather than drawn invisibly`() {
        assertNull(leftParent(width = 0))
        assertNull(leftParent(height = 0))
    }
}
