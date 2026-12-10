package com.dashieapp.Dashie.halite.settings

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import android.os.Handler
import android.os.Looper
import com.dashieapp.Dashie.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import org.robolectric.annotation.Config

/**
 * D-627: "Settings is not re-themed on a live dark flip". Drives SettingsLiveTheme on the REAL activity_settings layout:
 * a night change must rebuild the visible fragment's view and repaint the card; a rotation (same night) must touch
 * nothing. Robolectric resolves values-night under the "+night" qualifier, so the card colour is a real resource read.
 * (Mechanism pinned here; the user-visible proof is the device run.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsLiveThemeTest {
    class Host : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)
            super.onCreate(savedInstanceState)
            setContentView(R.layout.activity_settings)
            SettingsLiveTheme.remember(this)
            supportFragmentManager.beginTransaction().add(R.id.settingsFragmentContainer, Page(), "page").commitNow()
        }
    }

    class Page : Fragment() {
        var builds = 0
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
            builds++
            return TextView(inflater.context).apply { text = "row" }
        }
    }

    private fun host() = Robolectric.buildActivity(Host::class.java).setup().get()
    private fun page(a: Host) = a.supportFragmentManager.findFragmentByTag("page") as Page
    private fun card(a: Host) = a.findViewById<CardView>(R.id.settingsContainer).cardBackgroundColor.defaultColor

    @Test fun `a LIVE dark flip rebuilds the open page and repaints the card - the same fragment instance survives`() {
        val a = host()
        val p = page(a); val before = p.view
        assertEquals(1, p.builds)
        RuntimeEnvironment.setQualifiers("+night")
        assertTrue(SettingsLiveTheme.onConfigurationChanged(a, a.resources.configuration))
        assertSame("the fragment instance (and its lambdas) must survive", p, page(a))
        assertEquals("the page view was not rebuilt under the new theme", 2, p.builds)
        assertNotSame(before, p.view)
        assertEquals(ContextCompat.getColor(a, R.color.settings_container_bg), card(a))
    }

    @Test fun `and back to LIGHT the same way`() {
        RuntimeEnvironment.setQualifiers("+night")
        val a = host()
        RuntimeEnvironment.setQualifiers("+notnight")
        assertTrue(SettingsLiveTheme.onConfigurationChanged(a, a.resources.configuration))
        assertEquals(2, page(a).builds)
        assertEquals(ContextCompat.getColor(a, R.color.settings_container_bg), card(a))
    }

    @Test fun `a rotation (no night change) touches nothing`() {
        val a = host()
        val before = page(a).view
        val rotated = Configuration(a.resources.configuration).apply { orientation = Configuration.ORIENTATION_PORTRAIT }
        assertFalse(SettingsLiveTheme.onConfigurationChanged(a, rotated))
        assertEquals(1, page(a).builds)
        assertSame(before, page(a).view)
    }

    @Test fun `CONTROL - the two card colours really differ, so the repaint assertion can fail`() {
        val a = host()
        val light = ContextCompat.getColor(a, R.color.settings_container_bg)
        RuntimeEnvironment.setQualifiers("+night")
        val dark = ContextCompat.getColor(a.createConfigurationContext(a.resources.configuration), R.color.settings_container_bg)
        assertTrue("settings_container_bg has no night variant; the repaint leg proves nothing", light != dark)
    }

    // 🔴 THE PATH THE DEVICE ACTUALLY TAKES (Samsung vc496, 11-17): DarkModeManager.setDarkMode writes the pref and
    // updates Resources IN PLACE; onConfigurationChanged never fires. The pref listener must re-theme on its own.
    @Test fun `the DARK-MODE PREF changing re-themes the open sheet with no configuration callback at all`() {
        val a = host()
        val p = page(a)
        RuntimeEnvironment.setQualifiers("+night")   // what forceResourcesNightMode does to the shared resources
        a.getSharedPreferences("dashie_dark_mode_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("is_dark_mode", true).apply()
        ShadowLooper.idleMainLooper()
        assertEquals("the pref change did not rebuild the open page", 2, p.builds)
        assertEquals(ContextCompat.getColor(a, R.color.settings_container_bg), card(a))
    }

    @Test fun `an UNRELATED key in the dark-mode prefs file rebuilds nothing`() {
        val a = host()
        a.getSharedPreferences("dashie_dark_mode_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("is_dark_mode", true).apply()
        ShadowLooper.idleMainLooper()
        a.getSharedPreferences("dashie_dark_mode_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("is_dark_mode", false).putBoolean("has_user_set", true).apply()
        ShadowLooper.idleMainLooper()
        val builds = page(a).builds
        a.getSharedPreferences("dashie_dark_mode_prefs", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("has_user_set", true).apply()
        ShadowLooper.idleMainLooper()
        assertEquals("an unrelated key re-themed the sheet", builds, page(a).builds)
    }

    // ── D-637: the rebuild must not drop the open list back to the top ──────────────────────────────────────────────
    class Rows(private val n: Int) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var count = n
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = object : RecyclerView.ViewHolder(
            TextView(p.context).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 40) }) {}
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) { (h.itemView as TextView).text = "row $i" }
        override fun getItemCount() = count
    }

    /** A page that is a long list. [async] = rows arrive a moment after the view is built, like submitList. */
    class ListPage(private val async: Boolean = false) : Fragment() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
            val rows = Rows(200).apply { if (async) count = 0 }
            if (async) Handler(Looper.getMainLooper()).post { rows.count = 200; rows.notifyItemRangeInserted(0, 200) }
            return RecyclerView(inflater.context).apply {
                id = View.generateViewId(); layoutManager = LinearLayoutManager(inflater.context); adapter = rows
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 400)
            }
        }
    }

    private fun listHost(async: Boolean): Host {
        val a = Robolectric.buildActivity(Host::class.java).setup().get()
        a.supportFragmentManager.beginTransaction().replace(R.id.settingsFragmentContainer, ListPage(async), "list").commitNow()
        ShadowLooper.idleMainLooper()
        return a
    }
    private fun rv(a: Host) = a.supportFragmentManager.findFragmentByTag("list")!!.view as RecyclerView
    private fun layout(r: RecyclerView) { r.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)); r.layout(0, 0, 600, 400) }
    private fun first(r: RecyclerView) = (r.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()

    private fun scrolledThenFlipped(async: Boolean): Pair<Int, Int> {
        val a = listHost(async)
        val before = rv(a)
        layout(before); (before.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(120, 0); layout(before)
        val was = first(before)
        RuntimeEnvironment.setQualifiers("+night")
        assertTrue(SettingsLiveTheme.onConfigurationChanged(a, a.resources.configuration))
        ShadowLooper.idleMainLooper()
        val after = rv(a)
        assertNotSame("CONTROL: the list was not rebuilt, so this leg tests nothing", before, after)
        layout(after)
        return was to first(after)
    }

    @Test fun `D-637 a live dark flip keeps the open list where it was`() {
        val (was, now) = scrolledThenFlipped(async = false)
        assertEquals("CONTROL: the list never scrolled", 120, was)
        assertEquals("the re-theme dropped the list back to the top", 120, now)
    }

    @Test fun `D-637 the same when the rebuilt list gets its rows a moment later (submitList is async)`() {
        val (was, now) = scrolledThenFlipped(async = true)
        assertEquals(120, was)
        assertEquals("rows arriving after the restore lost the position", 120, now)
    }
}
