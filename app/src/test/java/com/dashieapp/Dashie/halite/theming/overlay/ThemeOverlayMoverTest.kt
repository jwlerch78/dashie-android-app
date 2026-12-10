package com.dashieapp.Dashie.halite.theming.overlay

import android.graphics.drawable.ShapeDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The view a show attaches. 🔴 Written after vc328–vc330 on the Fire TV: every show fired its marker and
 * drew NOTHING, because `ImageView(...).apply { setImageDrawable(drawable) }` bound the ImageView's own
 * (null) `drawable` instead of the GIF. The marker, the layout and the sequence were all right; only the
 * attached view was empty — so this leg asserts the attached view HOLDS the GIF, which nothing else did.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeOverlayMoverTest {

    private val payload = ThemeOverlayPayload.parse(
        javaClass.classLoader!!.getResource("theme-overlay/halloween.json")!!.readText()
    )!!
    private val layer = FrameLayout(ApplicationProvider.getApplicationContext())
    private val geometry = OverlayGeometry(viewportW = 1920, viewportH = 1080, boxW = 1817, boxH = 1080, density = 2f)

    /** A 600 x 600 stand-in for ghosts-circle.gif (its real intrinsic size on the Fire TV). */
    private val gif = ShapeDrawable().apply { intrinsicWidth = 600; intrinsicHeight = 600 }

    @Test fun theAttachedViewHoldsTheGif() {
        ThemeOverlayMover(layer, payload.elements.getValue("ghosts-circle"), gif, geometry).show()
        val iv = layer.getChildAt(0) as ImageView
        assertSame("the shown view must draw THIS gif, not a null", gif, iv.drawable)
    }

    /** ghosts-circle: 14.32 vh wide at 80% / 70% of the box, square because the GIF is square. */
    @Test fun sizeAndPositionMatchTheCss() {
        val (x, y) = ThemeOverlayMover(layer, payload.elements.getValue("ghosts-circle"), gif, geometry).show()
        val lp = layer.getChildAt(0).layoutParams as FrameLayout.LayoutParams
        assertEquals(1453 to 756, x to y)
        assertEquals(1453 to 756, lp.leftMargin to lp.topMargin)
        assertEquals(154 to 154, lp.width to lp.height)
    }

    /** CONTROL: hide(immediate) removes the view, so the layer (an AutoHideFrameLayout in the app) can go GONE. */
    @Test fun hideRemovesTheView() {
        val mover = ThemeOverlayMover(layer, payload.elements.getValue("ghosts-circle"), gif, geometry)
        mover.show()
        assertEquals(1, layer.childCount)
        mover.hide(immediate = true)
        assertEquals(0, layer.childCount)
    }
}
