package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * The parent/child rules of [SidebarFlyout] through the REAL hamburger and the REAL chooser layout.
 *
 * John, 2026-10-20: the chooser opens *"as a separate menu to the right instead of using that submenu space again"*,
 * and after a pick *"everything should close"*. So: the parent stays open while the flyout is up, the parent never
 * closes without it, and Left/Back under a remote closes only the flyout. Geometry is [SidebarFlyoutPlacementTest]'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp")
class SidebarFlyoutLifecycleTest {

    private lateinit var activity: Activity
    private lateinit var manager: SidebarPopoutManager
    private lateinit var anchor: View
    private lateinit var strip: View

    private val giants = EventThemeState.Choice("new-york-giants", "New York Giants", "#0b2265", "8:20 PM")
    private val bucs = EventThemeState.Choice("tampa-bay-buccaneers", "Tampa Bay Buccaneers", "#d50a0a", "1:00 PM")
    private val twoTeams = EventThemeState(current = giants, choices = listOf(giants, bucs))
    private val popout = EventThemePopout { null }

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val decor = activity.window.decorView as ViewGroup
        anchor = View(activity).also { decor.addView(it, FrameLayout.LayoutParams(78, 14)) }
        strip = View(activity).also { decor.addView(it, FrameLayout.LayoutParams(78, 600)) }
        manager = SidebarPopoutManager(activity)
    }

    /** Opens the hamburger and runs a layout pass: without one it has no size, and a flyout sees no room beside it. */
    private fun openHamburger(): View = HamburgerPopout {}.show(
        manager, anchor, strip, SidebarPopoutManager.Alignment.BOTTOM,
        isLocked = false, isPinned = true, layoutMode = "canvas"
    )!!.also {
        val decor = activity.window.decorView
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, 1280, 800)
    }

    private fun themeRow(parent: View): View = parent.findViewById(R.id.popoutItemTheme)

    private fun openChooserFlyout(row: View) =
        manager.openFlyout(R.layout.popout_event_theme, row, ThemeRowOpener.FLYOUT_ID) { popout.bindChooser(it, twoTeams) {} }

    @Test fun `the chooser opens BESIDE the hamburger and the hamburger STAYS open`() {
        val parent = openHamburger()
        val r = openChooserFlyout(themeRow(parent))
        assertTrue("expected Opened, got $r", r is SidebarFlyout.Result.Opened)
        assertTrue("the flyout is up", manager.flyout.isOpen)
        assertTrue("and the parent is STILL up - the whole point of the change", manager.isPopoutVisible)
        assertEquals(HamburgerPopout.POPOUT_ID, manager.currentPopoutId)
        assertTrue("both team rows bound before measure",
            (r as SidebarFlyout.Result.Opened).view.findViewById<ViewGroup>(R.id.popoutEventThemeChoices).childCount == 2)
    }

    @Test fun `activating the Theme row again closes only the flyout`() {
        val parent = openHamburger()
        openChooserFlyout(themeRow(parent))
        assertEquals(SidebarFlyout.Result.Closed, openChooserFlyout(themeRow(parent)))
        assertFalse(manager.flyout.isOpen)
        assertTrue("the parent survives its flyout closing", manager.isPopoutVisible)
    }

    @Test fun `🔴 closing the parent ALWAYS closes the flyout - "everything should close"`() {
        val parent = openHamburger()
        val flyoutView = (openChooserFlyout(themeRow(parent)) as SidebarFlyout.Result.Opened).view
        manager.dismissPopout()
        assertFalse(manager.flyout.isOpen)
        assertNull("the flyout's view must be OFF the screen, not merely forgotten", flyoutView.parent)
    }

    @Test fun `opening a different popout closes the flyout too`() {
        val parent = openHamburger()
        openChooserFlyout(themeRow(parent))
        manager.togglePopout(R.layout.popout_event_theme, anchor, strip, "volume")
        assertFalse(manager.flyout.isOpen)
    }

    @Test fun `no parent popout - refused LOUDLY so the caller falls back`() {
        ShadowLog.clear()
        assertEquals(SidebarFlyout.Result.NoRoom, manager.openFlyout(R.layout.popout_event_theme, anchor, "x"))
        assertTrue(ShadowLog.getLogs().any { "DROP: FLYOUT x" in it.msg })
    }

    @Test fun `remote - the first Down enters the flyout, Back closes ONLY the flyout`() {
        val parent = openHamburger()
        val flyoutView = (openChooserFlyout(themeRow(parent)) as SidebarFlyout.Result.Opened).view
        val rows = mutableListOf<View>().also { collectPopoutFocusables(flyoutView, it) }
        assertTrue("CONTROL: the chooser has rows a remote can land on", rows.isNotEmpty())

        assertTrue(manager.flyout.handleKey(KeyEvent.KEYCODE_DPAD_DOWN))
        assertTrue("the first Down lands on the flyout's first row", rows.first().isFocused)

        assertTrue(manager.flyout.handleKey(KeyEvent.KEYCODE_BACK))
        assertFalse("Back closed the flyout", manager.flyout.isOpen)
        assertTrue("and left the hamburger open for the next choice", manager.isPopoutVisible)
    }

    @Test fun `🔴 a SCALED parent - the flyout starts beyond its DRAWN right edge, not its layout width`() {
        // The Samsung, 2026-10-20: applyPopoutScale draws popouts ~1.19x from the bottom-left, and placing
        // from the unscaled width put the flyout ~70 px inside the hamburger.
        val parent = openHamburger()
        parent.pivotX = 0f
        parent.pivotY = parent.height.toFloat()
        parent.scaleX = 1.2f
        parent.scaleY = 1.2f
        val loc = IntArray(2).also { parent.getLocationInWindow(it) }
        val drawnRight = loc[0] + (parent.width * 1.2f).toInt()
        val unscaledRight = loc[0] + parent.width
        assertTrue("CONTROL: the fixture really scaled the parent ($drawnRight vs $unscaledRight)", drawnRight > unscaledRight)

        val flyout = (openChooserFlyout(themeRow(parent)) as SidebarFlyout.Result.Opened).view
        val left = (flyout.layoutParams as FrameLayout.LayoutParams).leftMargin
        assertTrue("flyout left ($left) must be beyond the DRAWN right edge ($drawnRight)", left >= drawnRight)
    }

    @Test fun `only THEME keeps the hamburger open when tapped - every other row still closes it`() {
        // ⚠️ Floor: this pins the DATA the controller reads (handleHamburgerAction), not the controller's
        // use of it - every leg above opened the flyout directly, which is how the 10-20 defect stayed green.
        assertEquals(
            listOf(HamburgerPopout.HamburgerAction.THEME),
            HamburgerPopout.HamburgerAction.values().filter { it.opensFlyout }
        )
    }

    @Test fun `remote keys are not claimed when no flyout is open`() {
        assertFalse(manager.flyout.handleKey(KeyEvent.KEYCODE_DPAD_DOWN))
    }
}
