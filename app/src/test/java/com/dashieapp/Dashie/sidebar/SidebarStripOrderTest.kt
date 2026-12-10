package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The sidebar's view buttons: D-pad order follows what the eye reads, and the Week "7" sits directly
 * BELOW Month (John, 2026-09-13, superseding his 2026-09-11 "Week above Month").
 *
 * Until now the rule "getVisibleButtons must match the XML order" lived only in two comments; getting it
 * wrong renders correctly and simply moves the focus ring in a different order than the buttons appear —
 * silent on the only devices (TVs) that navigate by D-pad. This pins it against the inflated layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SidebarStripOrderTest {

    private lateinit var parent: FrameLayout
    private lateinit var strip: SidebarStripView

    private val allViews =
        listOf("home", "calendar", "calendar-week", "chores", "rewards", "location", "sports", "weather", "smart-home")

    @Before fun setup() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        parent = FrameLayout(activity)
        LayoutInflater.from(activity).inflate(R.layout.sidebar_strip, parent, true)
        strip = SidebarStripView(parent)
    }

    private fun topMargin(id: Int) = (parent.findViewById<View>(id).layoutParams as ViewGroup.MarginLayoutParams).topMargin

    @Test
    fun `🔴 the D-pad focus order of the view buttons equals their order in sidebar_strip xml`() {
        strip.setEnabledViewButtons(allViews)
        val section = parent.findViewById<ViewGroup>(R.id.sidebarViewSwitcherSection)
        val layoutOrder = (0 until section.childCount).map { section.getChildAt(it) }
            .filter { it is FrameLayout && it.visibility == View.VISIBLE }
            .map { it.id }
        val focusOrder = strip.getVisibleButtons().filter { it.parent === section }.map { it.id }
        assertEquals("CONTROL: all nine view buttons must be visible", 9, layoutOrder.size)
        assertEquals("the focus ring would travel in a different order than the buttons appear", layoutOrder, focusOrder)
    }

    /**
     * Sports is a PEER of Calendar/Chores/Rewards/Location and sits SIXTH — before Home
     * Assistant, which `getVisibleButtons` documents as deliberately last. Pinned because the
     * position is a decision (John, 2026-09-20), and because getting it wrong is failure mode 2:
     * the focus ring travels in a different order than the eye reads, which review cannot see.
     */
    @Test
    fun `🔴 Sports sits after Location and BEFORE Home Assistant`() {
        strip.setEnabledViewButtons(allViews)
        val focus = strip.getVisibleButtons().map { it.id }
        val location = focus.indexOf(R.id.sidebarBtnViewLocation)
        val sports = focus.indexOf(R.id.sidebarBtnViewSports)
        val ha = focus.indexOf(R.id.sidebarBtnViewHomeAssistant)
        assertTrue("Sports must be in the focus chain at all — absent means d-pad skips it " +
            "while touch still works", sports >= 0)
        assertTrue("Sports must follow Location", sports > location)
        assertTrue("Home Assistant must stay the LAST view button", ha > sports)
    }

    /**
     * 🔴 The eighth list, and the one that is not keyed by view id.
     *
     * `applyTheme()` paints every ImageView in `allIcons` with a PorterDuff SRC_IN filter —
     * white in dark mode — and that is the ONLY thing making Sports visible, because Y's mark is
     * authored as black strokes for the phone, where CSS inverts it. Omit the Sports icon from
     * `allIcons` and it is the single glyph that never gets recoloured: invisible on the dark
     * strip, while touch, d-pad, click and the active indicator all keep passing.
     *
     * Asserting the RENDERED tint rather than the list membership: a leg that read the list would
     * pass on a build where `applyTheme` had stopped being called at all.
     */
    @Test
    fun `🔴 the Sports icon is themed with the other icons, not left black`() {
        strip.setEnabledViewButtons(allViews)
        strip.applyTheme(true)
        val sportsIcon = parent.findViewById<android.widget.ImageView>(R.id.sidebarIconViewSports)
        val locationIcon = parent.findViewById<android.widget.ImageView>(R.id.sidebarIconViewLocation)
        assertNotNull("the Sports icon was never given the theme filter — it is missing from " +
            "SidebarStripView.allIcons and will render black on the dark strip", sportsIcon.colorFilter)
        assertEquals("Sports must be tinted exactly like its siblings",
            locationIcon.colorFilter, sportsIcon.colorFilter)
    }

    /** Smart Home (HC 10-14): after Sports, before Home Assistant (which stays last), and themed like its siblings. */
    @Test
    fun `🔴 Smart Home sits after Sports, BEFORE Home Assistant, and is themed`() {
        strip.setEnabledViewButtons(allViews)
        strip.applyTheme(true)
        val focus = strip.getVisibleButtons().map { it.id }
        val sports = focus.indexOf(R.id.sidebarBtnViewSports)
        val smart = focus.indexOf(R.id.sidebarBtnViewSmartHome)
        val ha = focus.indexOf(R.id.sidebarBtnViewHomeAssistant)
        assertTrue("Smart Home must be in the focus chain at all", smart >= 0)
        assertTrue("Smart Home must follow Sports", smart > sports)
        assertTrue("Home Assistant must stay the LAST view button", ha > smart)
        val icon = parent.findViewById<android.widget.ImageView>(R.id.sidebarIconViewSmartHome)
        val locationIcon = parent.findViewById<android.widget.ImageView>(R.id.sidebarIconViewLocation)
        assertNotNull("the Smart Home icon is missing from SidebarStripView.allIcons", icon.colorFilter)
        assertEquals(locationIcon.colorFilter, icon.colorFilter)
    }

    /** Weather (WE 10-20, John: "weather icon in sidebar"): after Sports, BEFORE Smart Home, and themed like its siblings. */
    @Test
    fun `🔴 Weather sits after Sports, BEFORE Smart Home, and is themed`() {
        strip.setEnabledViewButtons(allViews)
        strip.applyTheme(true)
        val focus = strip.getVisibleButtons().map { it.id }
        val sports = focus.indexOf(R.id.sidebarBtnViewSports)
        val weather = focus.indexOf(R.id.sidebarBtnViewWeather)
        val smart = focus.indexOf(R.id.sidebarBtnViewSmartHome)
        assertTrue("Weather must be in the focus chain at all", weather >= 0)
        assertTrue("Weather must follow Sports", weather > sports)
        assertTrue("Weather must come before Smart Home", smart > weather)
        val icon = parent.findViewById<android.widget.ImageView>(R.id.sidebarIconViewWeather)
        val locationIcon = parent.findViewById<android.widget.ImageView>(R.id.sidebarIconViewLocation)
        assertNotNull("the Weather icon is missing from SidebarStripView.allIcons", icon.colorFilter)
        assertEquals(locationIcon.colorFilter, icon.colorFilter)
    }

    @Test
    fun `🔴 Week sits directly BELOW Month`() {
        strip.setEnabledViewButtons(listOf("calendar", "calendar-week"))
        val focus = strip.getVisibleButtons().map { it.id }
        val month = focus.indexOf(R.id.sidebarBtnViewCalendar)
        assertTrue("CONTROL: Month must be visible", month >= 0)
        assertEquals(R.id.sidebarBtnViewCalendarWeek, focus.getOrNull(month + 1))
    }

    @Test
    fun `🔴 the zero top margin goes to the top-most button in the LAYOUT, whatever order JS lists the ids in`() {
        // An older web bundle lists Week first; the new one lists Month first. Both must space the same.
        listOf(listOf("calendar-week", "calendar", "chores"), listOf("calendar", "calendar-week", "chores")).forEach { ids ->
            strip.setEnabledViewButtons(ids)
            assertEquals("Month is top-most in the layout for $ids", 0, topMargin(R.id.sidebarBtnViewCalendar))
            assertTrue("Week is not top-most for $ids", topMargin(R.id.sidebarBtnViewCalendarWeek) > 0)
        }
    }
}
