package com.dashieapp.Dashie.halite.darkschedule

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.DarkModeSchedulePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Light/Dark Mode, applied (A, John 11-16). 🔴 The hold leg is the one John asked for: a sun-icon tap after the dark
 * time must survive a resume until the NEXT switch. Mutants: drop the `since > handledAt` check (always apply) → the
 * hold leg reds; ignore `force` → the settings leg reds; record handledAt before a failed apply → the retry leg reds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DarkModeScheduleControllerTest {

    private val zone = ZoneId.of("America/New_York")
    private var clock = ZonedDateTime.of(2026, 11, 16, 20, 0, 0, 0, zone)
    private var dark = false
    private var handlerReady = true
    private val applied = mutableListOf<String>()
    private val armed = mutableListOf<ZonedDateTime?>()
    private lateinit var prefs: DarkModeSchedulePreferences

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(DarkModeSchedulePreferences.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = DarkModeSchedulePreferences(ctx)
        ShadowLog.clear()
    }

    private fun bind(enabled: Boolean = true) {
        prefs.enabled = enabled
        prefs.darkAt = "19:00"
        prefs.lightAt = "07:00"
        DarkModeScheduleController.bind(
            prefs = prefs,
            isDark = { dark },
            apply = { d, source -> if (!handlerReady) false else { dark = d; applied += source; true } },
            alarm = { armed += it },
            now = { clock },
        )
    }

    private fun logged(text: String) = ShadowLog.getLogs().any { text in it.msg }

    @Test fun `boot inside the dark window turns the tablet dark and arms the light time`() {
        bind()
        assertEquals(listOf("schedule:dark"), applied)
        assertEquals(ZonedDateTime.of(2026, 11, 17, 7, 0, 0, 0, zone), armed.last())
        assertTrue(logged("DARKSCHED: dark via=boot"))
    }

    @Test fun `HOLD - a sun-icon flip to light after the dark time survives a resume until the next switch`() {
        bind()
        dark = false                                   // the parent taps the sun icon at 20:00
        clock = clock.plusHours(1)
        DarkModeScheduleController.recompute("resume")
        assertEquals(listOf("schedule:dark"), applied) // not re-darkened
        clock = ZonedDateTime.of(2026, 11, 17, 7, 0, 0, 0, zone)
        DarkModeScheduleController.recompute("alarm")
        assertEquals(false, dark)                      // light time: already light, so nothing to do...
        assertTrue(logged("DARKSCHED: already light via=alarm"))
        clock = ZonedDateTime.of(2026, 11, 17, 19, 0, 0, 0, zone)
        DarkModeScheduleController.recompute("alarm")
        assertEquals(listOf("schedule:dark", "schedule:dark"), applied) // ...and the next dark time applies again
    }

    @Test fun `a settings change applies at once, even over a held manual flip`() {
        bind()
        dark = false
        DarkModeScheduleController.recompute("settings")
        assertEquals(listOf("schedule:dark", "schedule:dark"), applied)
    }

    @Test fun `already in the target mode - no flip, a marker, and the boundary is spent`() {
        dark = true
        bind()
        assertEquals(emptyList<String>(), applied)
        assertTrue(logged("DARKSCHED: already dark via=boot"))
        dark = false
        DarkModeScheduleController.recompute("resume")
        assertEquals(emptyList<String>(), applied)     // spent: a later manual light holds
    }

    @Test fun `no dark-mode handler yet - DROP, and the next recompute retries the same boundary`() {
        handlerReady = false
        bind()
        assertTrue(logged("DROP: DARKSCHED dark via=boot not applied"))
        handlerReady = true
        DarkModeScheduleController.recompute("resume")
        assertEquals(listOf("schedule:dark"), applied)
    }

    @Test fun `off - nothing applied and the alarm is cancelled`() {
        bind(enabled = false)
        assertEquals(emptyList<String>(), applied)
        assertNull(armed.last())
    }

    @Test fun `an unreadable schedule is a DROP that leaves the mode alone`() {
        prefs.enabled = true
        prefs.darkAt = "nope"
        DarkModeScheduleController.bind(prefs, { dark }, { _, s -> applied += s; true }, { armed += it }, { clock })
        assertEquals(emptyList<String>(), applied)
        assertNull(armed.last())
        assertTrue(logged("DROP: DARKSCHED unreadable schedule"))
    }

    /**
     * 🔴 The kitchen Kingtop (11-19): the first activity was recreated by crash recovery, and the switch after it went
     * to the dead one. Mutant: make attach() a no-op → the first activity's sink still takes the 07:00 switch and this
     * leg reds (newActivity stays empty).
     */
    @Test fun `after the activity is recreated the next switch goes to the NEW activity, not the first`() {
        val firstActivity = mutableListOf<String>()
        var firstAlive = true
        prefs.enabled = true; prefs.darkAt = "19:00"; prefs.lightAt = "07:00"
        DarkModeScheduleController.bind(
            prefs = prefs, isDark = { dark },
            apply = { d, source -> if (!firstAlive) false else { dark = d; firstActivity += source; true } },
            alarm = { armed += it }, now = { clock },
        )
        assertEquals(listOf("schedule:dark"), firstActivity)

        firstAlive = false   // crash recovery: activity recreated
        val newActivity = mutableListOf<String>()
        DarkModeScheduleController.attach({ d, source -> dark = d; newActivity += source; true }, { armed += it }, "MainActivity@new")

        clock = ZonedDateTime.of(2026, 11, 17, 7, 0, 30, 0, zone)
        DarkModeScheduleController.recompute("alarm")
        assertEquals(listOf("schedule:light"), newActivity)
        assertEquals(listOf("schedule:dark"), firstActivity)
        assertTrue(logged("DARKSCHED: attached to MainActivity@new"))
    }
}

