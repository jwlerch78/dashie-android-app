package com.dashieapp.Dashie.sidebar

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Event Theme chooser opened under the header banner (John via Y, 2026-09-13): below the banner, inside
 * the screen, at any scale. Geometry is the 15" Mio landscape in px (1920×1080) with the header banner from
 * its vc232 screenshot; scales cover the TV boost (0.75) and the Samsung/Mio boost (1.2). Robolectric only
 * for a real `Rect`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PopoutBelowRectTest {

    private val screenW = 1920
    private val screenH = 1080
    private val gap = 8
    private val safe = 16
    private val banner = Rect(90, 8, 1378, 100)   // header slot under the strip, left column
    private val chooserW = 286
    private val chooserH = 260

    private fun place(anchor: Rect = banner, w: Int = chooserW, h: Int = chooserH, scale: Float = 1f) =
        PopoutBelowRect.compute(anchor, w, h, scale, screenW, screenH, gap, safe)

    @Test
    fun `🔴 the chooser opens BELOW the banner, centred on it`() {
        val r = place()
        assertEquals("top must be the banner's bottom plus the gap, never over the banner", banner.bottom + gap, r.top)
        assertEquals(banner.centerX(), r.left + chooserW / 2)
        assertNull("a short chooser keeps wrap-content height", r.layoutHeight)
    }

    @Test
    fun `🔴 at every scale the top stays under the banner and the visual box stays on screen`() {
        listOf(0.75f, 1f, 1.2f, 2.4f).forEach { scale ->
            val r = place(scale = scale)
            assertEquals("scale $scale moved the top", banner.bottom + gap, r.top)
            val centre = r.left + chooserW / 2f
            val visualLeft = centre - chooserW * scale / 2f
            val visualRight = centre + chooserW * scale / 2f
            assertTrue("scale $scale spills off the left ($visualLeft)", visualLeft >= safe - 1)
            assertTrue("scale $scale spills off the right ($visualRight)", visualRight <= screenW - safe + 1)
        }
    }

    @Test
    fun `a banner near the right edge clamps the chooser inside the screen`() {
        val r = place(anchor = Rect(1800, 8, 1910, 100), scale = 1.2f)
        val visualRight = r.left + chooserW / 2f + chooserW * 1.2f / 2f
        assertTrue("clamped chooser still spills off the right ($visualRight)", visualRight <= screenW - safe + 1)
    }

    @Test
    fun `a chooser taller than the space below is capped, so its visual bottom stays on screen`() {
        val r = place(h = 2000, scale = 1.2f)
        val cap = r.layoutHeight
        assertTrue("an over-tall chooser must be capped", cap != null)
        val visualBottom = r.top + cap!! * 1.2f
        assertTrue("capped chooser still runs off the bottom ($visualBottom)", visualBottom <= screenH - safe + 1)
    }
}
