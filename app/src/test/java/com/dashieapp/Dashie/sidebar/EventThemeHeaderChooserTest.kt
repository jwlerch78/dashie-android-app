package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.webview.DashieJSBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * [EventThemeHeaderChooser.open], the header entry's native half.
 *
 * Two things this pins:
 *  - OFF TODAY (John's 2026-09-14 re-entry bug, measured web-only by O): nothing painted but teams offered still
 *    opens the chooser, with "No theme today" checked.
 *  - NO TEAMS AT ALL (version 2, John via O -33: the header's theme entry is ALWAYS present): the chooser opens
 *    with ONLY "Change default theme" under the title "Theme", which opens Settings → Display → Theme.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp")
class EventThemeHeaderChooserTest {

    private lateinit var activity: Activity
    private lateinit var manager: SidebarPopoutManager
    private var state: EventThemeState? = null
    private var themeSettingsCalls = 0
    private var themeSettingsOpens = true

    private val giants = EventThemeState.Choice("new-york-giants", "New York Giants", "#0b2265", "Sun 8:20 PM")
    private val chiefs = EventThemeState.Choice("kansas-city-chiefs", "Kansas City Chiefs", "#e31837", "8:15 PM")
    private val anchor = """{"left":90,"top":8,"width":1288,"height":92,"dpr":1}"""

    @Before fun setup() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val decor = activity.window.decorView as ViewGroup
        activity.addContentView(View(activity).apply { id = R.id.dashboardWebView }, ViewGroup.LayoutParams(1280, 800))
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, 1280, 800)
        manager = SidebarPopoutManager(activity)
    }

    private fun chooser(alpha: Boolean = true) = EventThemeHeaderChooser(
        activity, { manager }, { state }, EventThemePopout { null }, {}, { manager.dismissPopout() },
        openThemeSettings = { themeSettingsCalls++; themeSettingsOpens },
        allowed = { alpha },
    )

    @Test fun `🔴 NOT ALPHA - a full two-team payload still does not open the chooser, and the refusal is a DROP`() {
        // Release gate (O -3d, 2026-09-14): old JS can still send a payload and call openEventThemeChooser.
        ShadowLog.clear()
        state = EventThemeState(current = chiefs, choices = listOf(chiefs, giants))
        chooser(alpha = false).open(anchor)
        assertFalse("a non-alpha account must never see the chooser", manager.isPopoutVisible)
        val drops = ShadowLog.getLogsForTag("EventThemeHeader").map { it.msg }.filter { it.startsWith("DROP") }
        assertTrue("the refusal must be loud: $drops", drops.any { it.contains("chooser refused") })
    }

    @Test fun `🔴 CLOSED BY DEFAULT - a chooser built without allowed refuses`() {
        state = EventThemeState(current = chiefs, choices = listOf(chiefs, giants))
        EventThemeHeaderChooser(activity, { manager }, { state }, EventThemePopout { null }, {}, { manager.dismissPopout() })
            .open(anchor)
        assertFalse("unknown ⇒ hidden", manager.isPopoutVisible)
    }

    private fun content() = manager.activeContentView!!
    private fun visible(id: Int) = content().findViewById<View>(id).visibility == View.VISIBLE
    private fun title() = content().findViewById<TextView>(R.id.popoutEventThemeTitle).text.toString()

    @Test fun `🔴 OFF TODAY - nothing painted but teams offered still opens the chooser, No theme today checked`() {
        state = EventThemeState(current = null, choices = listOf(chiefs, giants))
        chooser().open(anchor)
        assertTrue("the chooser must open when today is off, or the household can never switch back", manager.isPopoutVisible)
        assertEquals(2, content().findViewById<LinearLayout>(R.id.popoutEventThemeChoices).childCount)
        assertEquals("No theme today carries the check while nothing is painted",
            View.VISIBLE, content().findViewById<ImageView>(R.id.popoutEventThemeOffCheck).visibility)
        assertEquals("teams listed ⇒ the title stays Event Theme (John, 2026-09-14)", "Event Theme", title())
        assertTrue("Change default theme is ALWAYS present", visible(R.id.popoutEventThemeChangeTheme))
    }

    @Test fun `🔴 NO TEAMS - the chooser opens with ONLY Change default theme, under the title Theme`() {
        // FLIPPED from 40fbb641's "no state -> no chooser, the DROP names the 7-day window": John's always-present
        // header theme entry (O -33, 2026-09-14) needs open() to work with no teams at all.
        state = null
        chooser().open(anchor)
        assertTrue("with no teams the chooser still opens (version 2)", manager.isPopoutVisible)
        assertEquals(0, content().findViewById<LinearLayout>(R.id.popoutEventThemeChoices).childCount)
        assertFalse("No theme today means nothing without teams", visible(R.id.popoutEventThemeOff))
        assertFalse("its divider goes with it", visible(R.id.popoutEventThemeOffDivider))
        assertTrue(visible(R.id.popoutEventThemeChangeTheme))
        assertEquals("no teams ⇒ the title is Theme (John, 2026-09-14)", "Theme", title())
    }

    @Test fun `🔴 Change default theme opens Theme settings once and dismisses the chooser`() {
        state = null
        chooser().open(anchor)
        content().findViewById<View>(R.id.popoutEventThemeChangeTheme).performClick()
        assertEquals(1, themeSettingsCalls)
        assertFalse("the chooser must not linger over Settings", manager.isPopoutVisible)
    }

    @Test fun `🔴 a Settings open that fails is a DROP, not silence`() {
        ShadowLog.clear()
        themeSettingsOpens = false
        state = null
        chooser().open(anchor)
        content().findViewById<View>(R.id.popoutEventThemeChangeTheme).performClick()
        val drops = ShadowLog.getLogsForTag("EventThemeHeader").map { it.msg }.filter { it.startsWith("DROP") }
        assertTrue("a failed open must log a DROP: $drops", drops.any { it.contains("change default theme") })
    }

    @Test fun `🔴 capability - DashieNative declares getEventThemeChooserVersion, and this chooser is version 3`() {
        assertEquals("version 3 = opens for every household (John 11-18); 2 = open() accepts no state (contract row 133)",
            3, EventThemeHeaderChooser.VERSION)
        val getter = DashieJSBridge::class.java.methods.firstOrNull { it.name == "getEventThemeChooserVersion" }
        assertTrue("DashieJSBridge must expose getEventThemeChooserVersion as a @JavascriptInterface",
            getter != null && getter.isAnnotationPresent(JavascriptInterface::class.java))
    }
}
