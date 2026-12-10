package com.dashieapp.Dashie.halite.orientation

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.sidebar.KidSidebarPerson
import com.dashieapp.Dashie.sidebar.SidebarStripView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * S2 (KS-R10 device read 10-18, O approved 10-19 with two amendments): the portrait bottom bar showed a generic person
 * icon although `KIDSIDEBAR: person Peach` was pushed, because (a) the bar never mirrored the strip's initial and (b) the
 * bar only copied the strip at a layout apply. Each leg pairs with a control that would pass on the broken code.
 *
 * FLOOR: proves the bar mirrors the STRIP's views and that the push path is wired. It does NOT prove a device draws it:
 * the device proof is "portrait on a kid tablet ⇒ the bottom-right circle shows the acting kid's initial in their color,
 * and a kid switch updates it without rotating".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BottomBarKidChromeTest {

    private lateinit var activity: Activity
    private lateinit var strip: SidebarStripView
    private lateinit var bar: BottomBarController

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val root = LinearLayout(activity)
        val stripParent = FrameLayout(activity)
        LayoutInflater.from(activity).inflate(R.layout.sidebar_strip, stripParent, true)
        root.addView(stripParent)
        LayoutInflater.from(activity).inflate(R.layout.bottom_bar, root, true)
        activity.setContentView(root)
        strip = SidebarStripView(stripParent)
        bar = BottomBarController(activity)
    }

    private fun barInitial() = activity.findViewById<TextView>(R.id.bottomBarKidSwitcherInitial)
    private fun barIcon() = activity.findViewById<View>(R.id.bottomBarIconKidSwitcher)

    // Mutant: syncKidChrome without the initial copy ⇒ the bar keeps the generic icon ⇒ red.
    @Test
    fun `a known kid shows THEIR initial on the bar, mirrored from the strip`() {
        bar.syncKidChrome()
        assertEquals("CONTROL: before anyone is known, the generic icon", View.VISIBLE, barIcon().visibility)
        assertEquals("CONTROL: and no initial", View.GONE, barInitial().visibility)

        strip.setKidPerson(KidSidebarPerson("Peach", "P", 0xFFF8B739.toInt(), 0xFF000000.toInt()))
        bar.syncKidChrome()
        assertEquals("P", barInitial().text.toString())
        assertEquals(View.VISIBLE, barInitial().visibility)
        assertEquals(View.GONE, barIcon().visibility)
        assertEquals(0xFF000000.toInt(), barInitial().currentTextColor)

        strip.setKidPerson(null)
        bar.syncKidChrome()
        assertEquals("nobody acting again ⇒ back to the generic icon", View.VISIBLE, barIcon().visibility)
        assertEquals(View.GONE, barInitial().visibility)
    }

    @Test
    fun `syncFromSidebar still mirrors the kid chrome (the layout-apply path keeps working)`() {
        strip.setKidPerson(KidSidebarPerson("Sunny", "S", 0xFFF5D76E.toInt(), 0xFF000000.toInt()))
        bar.syncFromSidebar()
        assertEquals("S", barInitial().text.toString())
    }

    // Mutants: drop either invoke in NativeSidebarController, or the MainActivity wiring ⇒ red. Source-level because
    // NativeSidebarController (2,000+ lines, Activity-bound) is not constructible here; this pins the one seam.
    @Test
    fun `a person or weather push reaches the bar directly, not only at a layout apply`() {
        val sidebar = File("src/main/java/com/dashieapp/Dashie/sidebar/NativeSidebarController.kt").readText()
        assertTrue(Regex("""fun setKidPerson\(json: String\?\) \{[^}]*onKidChromeChanged\?\.invoke\(\)""").containsMatchIn(sidebar))
        assertTrue(Regex("""fun setKidWeather\(json: String\?\) \{[^}]*onKidChromeChanged\?\.invoke\(\)""").containsMatchIn(sidebar))
        val main = File("src/main/java/com/dashieapp/Dashie/MainActivity.kt").readText()
        assertTrue(main.contains("sidebar.onKidChromeChanged = { bottomBarController?.syncKidChrome() }"))
    }

    // O's amendment 2: the docstring that claimed a second caller is corrected, and stays corrected.
    @Test
    fun `syncFromSidebar's doc no longer claims it runs whenever the sidebar changes`() {
        val src = File("src/main/java/com/dashieapp/Dashie/halite/orientation/BottomBarController.kt").readText()
        assertTrue(!src.contains("and\n     * whenever the sidebar's state may have changed"))
        assertTrue(src.contains("ONE caller, PortraitLayoutManager's layout apply"))
    }

    // John 2026-10-20 (Kids on the Fire, item 10): "Portrait bottom bar: main menu on the LEFT, time to its right".
    // Mutation: put the clock group back as the panel's first child => red.
    @Test
    fun `the kid menu button sits LEFT of the kid clock, which is right after it`() {
        val menu = activity.findViewById<View>(R.id.bottomBarBtnKidMenu)
        val clock = activity.findViewById<View>(R.id.bottomBarKidClockGroup)
        val panel = menu.parent as android.view.ViewGroup
        assertTrue("clock and menu share one row", clock.parent === panel)
        assertEquals(panel.indexOfChild(menu) + 1, panel.indexOfChild(clock))
    }
}
