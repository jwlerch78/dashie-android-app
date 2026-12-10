package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The kid-tablet strip (John, 2026-09-28): no volume or brightness, and the person switcher at the TOP of
 * the strip in a circle. Each leg is paired with its off-state control, so a switch that does nothing fails.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidStripChromeTest {

    private lateinit var parent: FrameLayout
    private lateinit var strip: SidebarStripView

    @Before fun setup() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        parent = FrameLayout(activity)
        LayoutInflater.from(activity).inflate(R.layout.sidebar_strip, parent, true)
        strip = SidebarStripView(parent)
    }

    private fun vis(id: Int) = parent.findViewById<View>(id).visibility

    @Test
    fun `volume and brightness are hidden on a kid tablet and back when it is off`() {
        strip.setKidTabletChrome(true)
        assertEquals(View.GONE, vis(R.id.sidebarBtnVolume))
        assertEquals(View.GONE, vis(R.id.sidebarBtnBrightness))
        strip.setKidTabletChrome(false)
        assertEquals("CONTROL: a normal strip keeps volume", View.VISIBLE, vis(R.id.sidebarBtnVolume))
        assertEquals("CONTROL: a normal strip keeps brightness", View.VISIBLE, vis(R.id.sidebarBtnBrightness))
    }

    @Test
    // John 10-20: "put the winston/user avatar to the bottom left of the sidebar and vertically center the menu icon" -
    // the switcher is BELOW My stuff, last in the column and last in the D-pad order. (R5, 10-11, had it directly above;
    // before R5 it led the strip. Each move made this leg stale, D-260.)
    fun `the person switcher sits below My stuff, last on screen and last in the D-pad order`() {
        strip.setKidTabletChrome(true)
        val switcher = parent.findViewById<View>(R.id.sidebarBtnKidSwitcher)
        val myStuff = parent.findViewById<View>(R.id.sidebarBtnKidMenu)
        val column = switcher.parent as ViewGroup
        assertTrue("switcher and My stuff share a column", myStuff.parent === column)
        assertTrue("switcher must come after My stuff", column.indexOfChild(switcher) > column.indexOfChild(myStuff))
        val order = strip.getVisibleButtons().map { it.id }
        assertEquals("D-pad: the switcher is right after My stuff, last", order.indexOf(R.id.sidebarBtnKidMenu) + 1, order.indexOf(R.id.sidebarBtnKidSwitcher))
        assertEquals("D-pad: the switcher is last", order.size - 1, order.indexOf(R.id.sidebarBtnKidSwitcher))
        assertTrue("CONTROL: the switcher is in the order at all", order.contains(R.id.sidebarBtnKidSwitcher))
        strip.setKidTabletChrome(false)
        assertTrue("CONTROL: off, the switcher is not in the focus order", strip.getVisibleButtons().none { it.id == R.id.sidebarBtnKidSwitcher })
    }

    @Test
    fun `the switcher stays a circle after the kid scale and spacing are applied`() {
        strip.setKidTabletChrome(true)
        strip.applyButtonSpacing(1.2f)
        strip.applyIconSize(1.2f)
        val lp = parent.findViewById<View>(R.id.sidebarBtnKidSwitcher).layoutParams
        assertEquals("width and height must match or it draws an oval", lp.width, lp.height)
        assertTrue("CONTROL: it is a fixed size, not wrap/match", lp.height > 0)
    }
}
