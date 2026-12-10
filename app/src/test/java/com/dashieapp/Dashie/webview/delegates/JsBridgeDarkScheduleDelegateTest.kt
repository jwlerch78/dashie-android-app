package com.dashieapp.Dashie.webview.delegates

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.DarkModeSchedulePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Light/Dark Mode's sync (A, John 11-18: "device scoped with a sync capability"): the bridge setters a cloud or desktop
 * edit arrives through, the readbacks, and the promotion of the times into the WATCHED dashie_lite_prefs (the file
 * SettingsSyncNotifier uploads from) with the boundary marker left behind in the unwatched file.
 *
 * What a green does NOT prove: that the notifier dispatches these keys (its PREF_KEY_TO_CATEGORY rows, held by
 * lint:settings), that the page's readback lists them, or a flip on a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JsBridgeDarkScheduleDelegateTest {

    private lateinit var ctx: Context
    private val recomputes = mutableListOf<String>()
    private fun lite() = ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE)
    private fun v1() = ctx.getSharedPreferences("dashie_dark_schedule_prefs", Context.MODE_PRIVATE)
    private fun delegate() = JsBridgeDarkScheduleDelegate(ctx, DarkModeSchedulePreferences(ctx)) { recomputes += it }

    @Before fun setup() {
        ctx = ApplicationProvider.getApplicationContext()
        lite().edit().clear().commit(); v1().edit().clear().commit(); recomputes.clear()
    }

    @Test fun `a cloud edit is stored in the WATCHED file and re-applies the schedule at once`() {
        val d = delegate()
        d.setEnabled(true); d.setDarkAt("20:30"); d.setLightAt("6:15")
        assertEquals(true, lite().getBoolean("dark_schedule_enabled", false))
        assertEquals("20:30", lite().getString("dark_schedule_dark_at", null))
        assertEquals("06:15", lite().getString("dark_schedule_light_at", null))   // a one-digit hour is stored canonical
        assertEquals(listOf("settings:bridge", "settings:bridge", "settings:bridge"), recomputes)
        assertEquals(Triple(true, "20:30", "06:15"), Triple(d.getEnabled(), d.getDarkAt(), d.getLightAt()))
    }

    // The equality-skip's other half: a boot push equal to the stored value must not force a recompute (a forced one
    // would override a sun-icon hold on every page load).
    @Test fun `an unchanged value writes nothing and does not recompute`() {
        val d = delegate()
        d.setDarkAt("19:00")   // the default
        d.setEnabled(false)    // the default
        assertTrue(recomputes.isEmpty())
        assertFalse(lite().contains("dark_schedule_dark_at"))
    }

    @Test fun `an unreadable time is refused and the working schedule stays`() {
        val d = delegate()
        d.setDarkAt("21:00")
        d.setDarkAt("25:99"); d.setLightAt("")
        assertEquals("21:00", d.getDarkAt())
        assertEquals("07:00", d.getLightAt())
        assertEquals(listOf("settings:bridge"), recomputes)
    }

    @Test fun `the boundary marker stays LOCAL - never in the watched file`() {
        val p = DarkModeSchedulePreferences(ctx)
        p.handledAt = 1234L
        assertEquals(1234L, v1().getLong("dark_schedule_handled_at", 0))
        assertFalse(lite().contains("dark_schedule_handled_at"))
    }

    @Test fun `a v1 tablet's schedule moves into the synced file once, and leaves the old file`() {
        v1().edit().putBoolean("dark_schedule_enabled", true).putString("dark_schedule_dark_at", "18:00")
            .putLong("dark_schedule_handled_at", 99L).commit()
        val p = DarkModeSchedulePreferences(ctx)
        assertEquals(Triple(true, "18:00", "07:00"), Triple(p.enabled, p.darkAt, p.lightAt))
        assertTrue(lite().getBoolean("dark_schedule_enabled", false))
        assertFalse("the v1 copy must be removed, or it shadows nothing and lingers", v1().contains("dark_schedule_dark_at"))
        assertEquals("the marker is not a setting and stays put", 99L, p.handledAt)
    }

    @Test fun `a synced schedule already present wins over a stale v1 copy`() {
        lite().edit().putString("dark_schedule_dark_at", "22:00").commit()
        v1().edit().putString("dark_schedule_dark_at", "18:00").commit()
        assertEquals("22:00", DarkModeSchedulePreferences(ctx).darkAt)
        assertFalse(v1().contains("dark_schedule_dark_at"))
    }
}
