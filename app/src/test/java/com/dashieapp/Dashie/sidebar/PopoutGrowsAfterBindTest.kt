package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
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
 * A popout whose rows are added AFTER `togglePopout` measures it is placed for its EMPTY height.
 *
 * ## What happened (A s196, Samsung `R9JT10FWLQE`, 2026-09-13)
 *
 * The Event Theme chooser opened (`EVENTTHEME: chooser opened with 2 teams`) and drew **177 px**:
 * the title and one team. The second team and "No theme today" were below the screen edge, so the
 * household could neither switch team nor turn the theme off — the control's entire purpose.
 * Log: `togglePopout(eventTheme) popupH=165px … yPos=1023`, then `reposition popupH=177 … yPos=1011`.
 * Evidence: `.reference/threads/evidence-A-s196-eventtheme-chooser-*`.
 *
 * ## Why every existing test was green
 *
 * `PopoutAlignmentBottomTest.openOn` measures the popout ITSELF with an unbounded height after binding,
 * which is exactly the constraint the device's parent frame does NOT apply. A fixture that measures
 * the content freely cannot see content that was capped. So these legs never measure for the
 * manager: they read the `topMargin` it CHOSE and compare it with the content's natural height.
 *
 * Robolectric only for real inflation; no device geometry is modelled here beyond a strip that fits.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp")
class PopoutGrowsAfterBindTest {

    private lateinit var activity: Activity
    private lateinit var decor: ViewGroup
    private lateinit var anchor: View
    private lateinit var strip: View
    private lateinit var manager: SidebarPopoutManager

    private val stripBottom = 611

    private val giants = EventThemeState.Choice("new-york-giants", "New York Giants", "#0b2265", "8:20 PM")
    private val bucs = EventThemeState.Choice("tampa-bay-buccaneers", "Tampa Bay Buccaneers", "#d50a0a", "1:00 PM")
    private val twoTeams = EventThemeState(current = giants, choices = listOf(giants, bucs))
    private val popout = EventThemePopout { null }

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        decor = activity.window.decorView as ViewGroup
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, 1280, 800)
        anchor = View(activity).also {
            decor.addView(it, FrameLayout.LayoutParams(78, 14))
            it.layout(0, 590, 78, 604)
        }
        strip = View(activity).also {
            decor.addView(it, FrameLayout.LayoutParams(78, 600))
            it.layout(0, 11, 78, stripBottom)
        }
        manager = SidebarPopoutManager(activity)
    }

    /** The height the popout needs to show every row, at its declared width. */
    private fun naturalHeight(content: View): Int {
        val lp = content.layoutParams as FrameLayout.LayoutParams
        content.measure(
            View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return content.measuredHeight
    }

    private fun chosenTop(content: View): Int = (content.layoutParams as FrameLayout.LayoutParams).topMargin

    @Test fun `🔴 rows bound BEFORE measure are counted - the whole chooser fits above the strip bottom`() {
        val content = manager.togglePopout(
            R.layout.popout_event_theme, anchor, strip, "eventTheme",
            SidebarPopoutManager.Alignment.BOTTOM,
            beforeMeasure = { popout.bindChooser(it, twoTeams) {} }
        )!!
        assertEquals("both team rows must be in the popout",
            2, content.findViewById<LinearLayout>(R.id.popoutEventThemeChoices).childCount)
        assertEquals(
            "the popout must be placed for its FULL height, so its last row ends at the strip " +
                "bottom ($stripBottom) — anything greater is the 177-px clip from the Samsung",
            stripBottom, chosenTop(content) + naturalHeight(content)
        )
    }

    // ── The hamburger (plan 214ff3a13 A6/A7: "Control Center starts off the bottom") ─────────────────

    /**
     * ⚠️ A state in which [HamburgerPopout.bind] makes the menu GROW. Plain test prefs HIDE Pin, Lock and
     * Connect to Mobile (all inflate visible), a net SHRINK, and the 🔴 leg below would then compare a
     * popout that has room to spare: green whichever order the bind runs in. So Pin/Lock stay (advanced
     * controls), Connect to Mobile stays (linked), and Edit Layout appears (debug build + canvas). The
     * growth deliberately never came from the Event Theme row, which has since been removed.
     */
    private fun growingHamburgerPrefs() {
        com.dashieapp.Dashie.halite.preferences.ConnectionPreferences(activity).advancedTabletControlsEnabled = true
        com.dashieapp.Dashie.halite.preferences.AccountPreferences(activity).isLinked = true
    }

    private fun hamburgerHeight(bound: Boolean): Int {
        val content = android.view.LayoutInflater.from(activity).inflate(R.layout.popout_hamburger, FrameLayout(activity), false)
        if (bound) HamburgerPopout {}.bind(content, isLocked = false, isPinned = true, layoutMode = "canvas")
        content.measure(
            View.MeasureSpec.makeMeasureSpec(content.layoutParams.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return content.measuredHeight
    }

    @Test fun `PRECONDITION - bind GROWS the hamburger in this fixture, or the hamburger leg proves nothing`() {
        growingHamburgerPrefs()
        val unbound = hamburgerHeight(bound = false)
        val bound = hamburgerHeight(bound = true)
        assertTrue("bound height ($bound) must exceed the inflated height ($unbound)", bound > unbound)
    }

    @Test fun `🔴 hamburger - show() counts the rows bind reveals, so Control Center ends at the strip bottom`() {
        growingHamburgerPrefs()
        val content = HamburgerPopout {}.show(
            manager, anchor, strip, SidebarPopoutManager.Alignment.BOTTOM,
            isLocked = false, isPinned = true, layoutMode = "canvas"
        )!!
        assertEquals("Edit Layout must be showing, the row that grows the menu",
            View.VISIBLE, content.findViewById<View>(R.id.popoutItemEditLayout).visibility)
        assertEquals(
            "the menu must be placed for its FULL height so Control Center (the last row) ends at the strip " +
                "bottom ($stripBottom) — anything greater is A7, Control Center off the bottom",
            stripBottom, chosenTop(content) + naturalHeight(content)
        )
    }

    @Test fun `CONTROL - rows added AFTER attach overrun the strip bottom, the Samsung's defect`() {
        // The shape the chooser shipped with. If this leg ever goes green the fixture has stopped
        // reproducing the defect, and the leg above proves nothing.
        val content = manager.togglePopout(
            R.layout.popout_event_theme, anchor, strip, "eventTheme",
            SidebarPopoutManager.Alignment.BOTTOM
        )!!
        popout.bindChooser(content, twoTeams) {}
        assertTrue(
            "placed for its EMPTY height, the full chooser must end below the strip bottom " +
                "(top ${chosenTop(content)} + natural ${naturalHeight(content)} vs $stripBottom)",
            chosenTop(content) + naturalHeight(content) > stripBottom
        )
    }
}
