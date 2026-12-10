package com.dashieapp.Dashie.halite.orientation

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.sidebar.NativeSidebarController
import com.dashieapp.Dashie.sidebar.SidebarStripView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/**
 * The portrait bottom bar's page buttons come from the strip's own list (A, John 11-16: on a portrait Kingtop the bar
 * showed Calendar, Tasks and Rewards only - it kept a hand list of 5, and Sports, Smart Home and Weather were never in
 * it). Driven through the REAL strip: NativeSidebarController.setEnabledViews, the path JS uses, then the bar's sync.
 *
 * What a green does NOT prove: the bar FITS a portrait screen (measured on a device), or that a tablet's layout
 * manager calls syncFromSidebar after a view change (the device proof's job).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BottomBarViewButtonsTest {

    private lateinit var activity: Activity
    private lateinit var sidebar: NativeSidebarController
    private lateinit var bar: BottomBarController
    private val switched = mutableListOf<String>()

    private fun callbacks(): NativeSidebarController.Callbacks =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(NativeSidebarController.Callbacks::class.java)) { _, m, args ->
            if (m.name == "switchDashboardView") switched += args!![0] as String
            when (m.name) {
                "isDashBarPinned", "isSidebarEnabled" -> true
                else -> when (m.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    String::class.java -> ""
                    List::class.java -> emptyList<Any>()
                    else -> null
                }
            }
        } as NativeSidebarController.Callbacks

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val content = FrameLayout(activity)
        LayoutInflater.from(activity).inflate(R.layout.sidebar_strip, content, true)
        LayoutInflater.from(activity).inflate(R.layout.bottom_bar, content, true)
        activity.setContentView(content)
        sidebar = NativeSidebarController(activity, callbacks(), showsDashboard = { true }, homeShowsSmartHome = { false })
        sidebar.initialize()
        bar = BottomBarController(activity)
        bar.initialize()
    }

    private val pageContainer get() = activity.findViewById<android.view.ViewGroup>(R.id.bottomBarViewButtons)
    private fun pageButtons(): List<FrameLayout> = (0 until pageContainer.childCount).map { pageContainer.getChildAt(it) as FrameLayout }
    private fun shownPages(): List<String> = pageButtons().filter { it.visibility == View.VISIBLE }
        .map { it.findViewById<ImageView>(R.id.bottomBarPageIcon).contentDescription.toString() }
    private fun stripShown(): List<String> = SidebarStripView.PAGE_VIEWS
        .filter { activity.findViewById<View>(it.button).visibility == View.VISIBLE }
        .map { activity.findViewById<ImageView>(it.icon).contentDescription.toString() }

    @Test fun `every strip page has a portrait button, in the strip's order`() {
        assertEquals(SidebarStripView.PAGE_VIEWS.size, pageButtons().size)
        pageButtons().zip(SidebarStripView.PAGE_VIEWS).forEach { (btn, pv) ->
            assertEquals(activity.findViewById<ImageView>(pv.icon).contentDescription,
                btn.findViewById<ImageView>(R.id.bottomBarPageIcon).contentDescription)
        }
    }

    // The bug: on the device these three were never in the bar. Reds on the pre-fix controller (no Sports/Weather).
    @Test fun `the pages the strip shows are the pages the bar shows - Sports and Weather included`() {
        sidebar.setEnabledViews(listOf("calendar", "chores", "sports", "weather", "home"))
        bar.syncFromSidebar()
        val strip = stripShown()
        assertTrue("control: the strip itself must show Sports and Weather, or this leg tests nothing: $strip",
            strip.containsAll(listOf("Sports", "Weather")))
        assertEquals(strip, shownPages())
    }

    // Device proof 11-16: with the bar already showing (portrait), JS enabled more pages and the strip took them but the
    // bar kept its old set - it synced only when portrait was applied. Wired here as MainActivity wires it; NO manual sync.
    @Test fun `a page enabled while portrait reaches the bar with no orientation change`() {
        sidebar.onEnabledViewsChanged = { bar.syncFromSidebar() }
        sidebar.setEnabledViews(listOf("calendar", "weather"))
        assertEquals(listOf("Calendar", "Weather"), shownPages())
        sidebar.setEnabledViews(listOf("calendar", "sports", "weather"))
        assertEquals(listOf("Calendar", "Sports", "Weather"), shownPages())
    }

    @Test fun `a page the strip hides is hidden in the bar too`() {
        sidebar.setEnabledViews(listOf("calendar", "sports"))
        bar.syncFromSidebar()
        assertEquals(listOf("Calendar", "Sports"), shownPages())
    }

    @Test fun `a tap on a portrait page switches the dashboard exactly as the strip's own button does`() {
        sidebar.setEnabledViews(listOf("calendar", "weather"))
        bar.syncFromSidebar()
        val weather = pageButtons()[SidebarStripView.PAGE_VIEWS.indexOfFirst { it.id == "weather" }]
        weather.performClick()
        assertEquals(listOf("weather"), switched)
    }

    @Test fun `the active indicator follows the live view`() {
        sidebar.setEnabledViews(listOf("calendar", "sports"))
        bar.syncFromSidebar()
        bar.setActiveView("sports")
        val shown = pageButtons().filter { it.findViewById<View>(R.id.bottomBarPageIndicator).visibility == View.VISIBLE }
        assertEquals(listOf("Sports"), shown.map { it.findViewById<ImageView>(R.id.bottomBarPageIcon).contentDescription.toString() })
    }

    @Test fun `the Home Assistant sign-in badge is mirrored, and only on the home page`() {
        sidebar.setEnabledViews(listOf("calendar", "home"))
        activity.findViewById<View>(R.id.sidebarBadgeHaWarning).visibility = View.VISIBLE
        bar.syncFromSidebar()
        val badged = pageButtons().filter { it.findViewById<View>(R.id.bottomBarPageBadge).visibility == View.VISIBLE }
        assertEquals(listOf("home"), badged.map { b -> SidebarStripView.PAGE_VIEWS[pageButtons().indexOf(b)].id })
        assertNotNull(activity.findViewById<View>(R.id.bottomBarViewButtons))
    }
}
