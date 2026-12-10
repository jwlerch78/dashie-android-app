package com.dashieapp.Dashie.sidebar

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * R5 (John 2026-10-11): the kid sidebar's clock + weather at the top, the avatar beside Menu.
 * Mutations: drop `kidClock.setOn(on)` from setKidTabletChrome => the clock leg is red; put the switcher back at the
 * front of getVisibleButtons => the order leg is red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidSidebarClockTest {
    private lateinit var parent: FrameLayout
    private lateinit var strip: SidebarStripView

    @After fun gate() = KidsSurfaceGate.resetForTest()

    @Before fun setup() {
        KidsSurfaceGate.enabled = { false }   // the family app's kid strip unless a leg says Dashie Kids
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        parent = FrameLayout(activity)
        LayoutInflater.from(activity).inflate(R.layout.sidebar_strip, parent, true)
        strip = SidebarStripView(parent)
    }

    @Test
    fun `weather parses temp + the web icon, rounds, and drops what it cannot read`() {
        val w = KidSidebarWeather.parse("""{"temp":60.6,"icon":"☁"}""")!!
        assertEquals("61°", w.tempText())
        assertEquals("☁", w.icon)
        assertEquals("", KidSidebarWeather.parse("""{"temp":61}""")!!.icon)
        assertNull(KidSidebarWeather.parse(""))
        assertNull(KidSidebarWeather.parse("""{"icon":"☁"}"""))
        assertNull(KidSidebarWeather.parse("not json"))
    }

    @Test
    fun `🔴 the clock shows only with the kid chrome, the weather only with a reading`() {
        val clock = parent.findViewById<View>(R.id.sidebarKidClock)
        val weather = parent.findViewById<android.widget.TextView>(R.id.sidebarKidWeather)
        assertEquals(View.GONE, clock.visibility)
        strip.setKidTabletChrome(true)
        assertEquals(View.VISIBLE, clock.visibility)
        assertEquals("no reading yet: no weather line", View.GONE, weather.visibility)
        val icon = parent.findViewById<android.widget.TextView>(R.id.sidebarKidWeatherIcon)
        strip.kidClock.setWeather(KidSidebarWeather(61, "☁"))
        assertEquals(View.VISIBLE, weather.visibility)
        assertEquals("61°", weather.text.toString())
        assertEquals("the emoji has its own line below", View.VISIBLE, icon.visibility)
        assertEquals("☁", icon.text.toString())
        strip.kidClock.setWeather(KidSidebarWeather(61, ""))
        assertEquals("no icon: no empty line", View.GONE, icon.visibility)
        strip.kidClock.setWeather(KidSidebarWeather(61, "☁"))
        strip.setKidTabletChrome(false)
        assertEquals(View.GONE, clock.visibility)
        assertEquals(View.GONE, weather.visibility)
        assertEquals(View.GONE, icon.visibility)
    }

    @Test
    fun `🔴 kid strip top to bottom = clock, weather, Menu, then the avatar LAST (John 10-20) - and d-pad follows it`() {
        strip.setKidTabletChrome(true)
        strip.kidClock.setWeather(KidSidebarWeather(61, "☁"))
        val y = { id: Int -> parent.findViewById<View>(id).let { v -> (v.parent as android.view.ViewGroup).indexOfChild(v) } }
        assertTrue(y(R.id.sidebarKidClock) < y(R.id.sidebarKidWeather))
        assertTrue(y(R.id.sidebarKidWeather) < y(R.id.sidebarStripTopSpacer))
        assertTrue(y(R.id.sidebarStripTopSpacer) < y(R.id.sidebarBtnKidMenu))
        assertTrue("the avatar is below Menu and both bottom spacers", y(R.id.sidebarStripKidBalance) < y(R.id.sidebarBtnKidSwitcher))
        assertEquals(y(R.id.sidebarBtnKidSwitcher) + 1, y(R.id.sidebarKidSwitcherName))
        assertEquals(listOf(R.id.sidebarBtnKidMenu, R.id.sidebarBtnKidSwitcher), strip.getVisibleButtons().map { it.id })
    }

    // John 10-20 (the kid home screen): in Dashie Kids, Home sits directly above Menu, and the d-pad follows. Mutations: drop
    // the KidsSurfaceGate check => the family CONTROL reds; put Home after Menu in getVisibleButtons => the order reds.
    @Test
    fun `🔴 Dashie Kids - Home above Menu on screen and in the d-pad order - and no Home in the family app`() {
        // Home is OFF for the first release (KidsFirstRelease.HOME_BUTTON, John 11-19). The layout is kept, so this leg
        // comes back on its own when the flag does; the first-release leg below holds today's behaviour. (KS 11-21: this
        // leg red on ks/kids-store-hardening from 43399d46d until this change.)
        org.junit.Assume.assumeTrue("Home is off for the first release", com.dashieapp.Dashie.halite.kidboot.KidsFirstRelease.HOME_BUTTON)
        KidsSurfaceGate.enabled = { true }
        strip.setKidTabletChrome(true)
        val y = { id: Int -> parent.findViewById<View>(id).let { v -> (v.parent as android.view.ViewGroup).indexOfChild(v) } }
        assertEquals(y(R.id.sidebarBtnKidHome) + 1, y(R.id.sidebarBtnKidMenu))
        assertEquals(listOf(R.id.sidebarBtnKidHome, R.id.sidebarBtnKidMenu, R.id.sidebarBtnKidSwitcher), strip.getVisibleButtons().map { it.id })
        KidsSurfaceGate.enabled = { false }
        strip.setKidTabletChrome(true)
        assertEquals("CONTROL: the family app's kid strip has no Home", View.GONE, parent.findViewById<View>(R.id.sidebarBtnKidHome).visibility)
        strip.setKidTabletChrome(false)
        assertEquals("CONTROL: no kid chrome, no Home", View.GONE, parent.findViewById<View>(R.id.sidebarBtnKidHome).visibility)
    }

    // John 10-15 (centred on the whole bar) + 10-20 ("vertically center the menu icon", avatar at the bottom).
    // Mutation: leave both balances at 0 (or GONE) => Menu sits off the middle by half the blocks' difference: red.
    @Test
    fun `🔴 Menu alone is centred on the WHOLE bar, with the clock above and the avatar at the bottom`() = centred(home = false)

    // Dashie Kids: Home + Menu centre as ONE group. Mutation: move Home above sidebarStripTopSpacer (out of the centred
    // group) => red (measured 10-20). NOT a mutation it can catch: counting Menu's top margin instead of Home's - both
    // are 8dp, so the two are equivalent today (measured: stays green).
    @Test
    fun `🔴 Dashie Kids - Home and Menu together are centred on the WHOLE bar`() {
        org.junit.Assume.assumeTrue("Home is off for the first release", com.dashieapp.Dashie.halite.kidboot.KidsFirstRelease.HOME_BUTTON)
        centred(home = true)
    }

    // The first release (John 11-19: "no Home"): Dashie Kids draws NO Home, and the d-pad order is Menu then the avatar.
    // Mutation: drop `&& KidsFirstRelease.HOME_BUTTON` from KidsSurfaceGate.kidHomeButton() => Home is VISIBLE => red.
    @Test
    fun `🔴 Dashie Kids first release - no Home on the strip or in the d-pad order`() {
        org.junit.Assume.assumeFalse("Home is on again - the two legs above hold it", com.dashieapp.Dashie.halite.kidboot.KidsFirstRelease.HOME_BUTTON)
        KidsSurfaceGate.enabled = { true }
        strip.setKidTabletChrome(true)
        assertEquals("no Home in Dashie Kids' first release", View.GONE, parent.findViewById<View>(R.id.sidebarBtnKidHome).visibility)
        assertEquals("CONTROL: Menu is drawn", View.VISIBLE, parent.findViewById<View>(R.id.sidebarBtnKidMenu).visibility)
        assertEquals(listOf(R.id.sidebarBtnKidMenu, R.id.sidebarBtnKidSwitcher), strip.getVisibleButtons().map { it.id })
    }

    private fun centred(home: Boolean) {
        KidsSurfaceGate.enabled = { home }
        strip.setKidTabletChrome(true)
        strip.kidClock.setWeather(KidSidebarWeather(61, "☁"))
        parent.findViewById<View>(R.id.sidebarStripRoot).visibility = View.VISIBLE   // inflated GONE
        val h = 1200
        fun pass() {
            parent.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            parent.layout(0, 0, 200, h)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        pass(); pass()
        val content = parent.findViewById<View>(R.id.sidebarStripScrollContent)
        val top = parent.findViewById<View>(if (home) R.id.sidebarBtnKidHome else R.id.sidebarBtnKidMenu).top
        val bottom = parent.findViewById<View>(R.id.sidebarBtnKidMenu).bottom
        if (home) assertEquals("CONTROL: Home is drawn", View.VISIBLE, parent.findViewById<View>(R.id.sidebarBtnKidHome).visibility)
        val avatar = parent.findViewById<View>(R.id.sidebarBtnKidSwitcher)
        assertTrue("the avatar is at the bottom of the bar", avatar.bottom > content.height * 3 / 4)
        val weather = parent.findViewById<View>(R.id.sidebarKidWeather).bottom
        assertTrue("the top block has height (control of the measure)", weather > 0)
        val mid = (top + bottom) / 2
        assertTrue("the group's middle $mid vs bar middle ${content.height / 2} (top block ends at $weather)",
            kotlin.math.abs(mid - content.height / 2) <= 3)
        assertEquals(0 to 0, kidBalances(80, 80))
        assertEquals(0 to 30, kidBalances(110, 80))   // heavier top: the bottom makes up the difference
        assertEquals(30 to 0, kidBalances(50, 80))    // heavier bottom (e.g. no weather line): the top does
    }
}
