package com.dashieapp.Dashie.halite.widgets

import android.widget.FrameLayout
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences
import com.dashieapp.Dashie.halite.theming.NativeThemeManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Backlog 185 (John 10-07): every "Reload Dashboard" left the previous MainActivity and its WebView
 * alive — 4 reloads, 5 Activities, surviving GC. The photo and weather controllers each add a listener
 * to NativeThemeManager, a process-wide object, capturing their Activity context and its view tree, and
 * nothing removed it. Each leg: construction registers ONE listener, destroy() returns the count to
 * where it started. Mutation: drop removeListener from either destroy() ⇒ that leg is red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetThemeListenerLeakTest {

    private val ctx = RuntimeEnvironment.getApplication()
    private val root = FrameLayout(ctx)
    private val screensaver = ScreensaverPreferences(ctx)
    private val prefs = HalitePreferences(ctx)

    @Test fun weatherControllerReleasesItsThemeListener() {
        val before = NativeThemeManager.listenerCount()
        val c = WeatherWidgetController(ctx, root, screensaver, prefs, { null })
        assertEquals("control: construction registers one listener", before + 1, NativeThemeManager.listenerCount())
        c.destroy()
        assertEquals("destroy() must release it, or the Activity it captured is retained", before, NativeThemeManager.listenerCount())
    }

    @Test fun photoControllerReleasesItsThemeListener() {
        val before = NativeThemeManager.listenerCount()
        val c = PhotoWidgetController(ctx, root, screensaver, prefs, { null })
        assertEquals("control: construction registers one listener", before + 1, NativeThemeManager.listenerCount())
        c.destroy()
        assertEquals("destroy() must release it, or the Activity it captured is retained", before, NativeThemeManager.listenerCount())
    }

    /** The accumulation T measured: N relaunches must not leave N sets behind. */
    @Test fun relaunchesDoNotAccumulate() {
        val before = NativeThemeManager.listenerCount()
        repeat(4) {
            listOf(
                PhotoWidgetController(ctx, root, screensaver, prefs, { null }),
                WeatherWidgetController(ctx, root, screensaver, prefs, { null }, mode = "daily"),
                WeatherWidgetController(ctx, root, screensaver, prefs, { null }, mode = "hourly")
            ).forEach { if (it is PhotoWidgetController) it.destroy() else (it as WeatherWidgetController).destroy() }
        }
        assertEquals(before, NativeThemeManager.listenerCount())
    }
}
