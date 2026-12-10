package com.dashieapp.Dashie.halite.preferences

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.webview.delegates.JsBridgeKidLockDelegate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The kid lock's settings on the tablet (B2 step 1, KS): the phone's display.kidLock* pushed through the bridge
 * setters land in KidLockPreferences with the wire shapes of contracts row 194, and a repeat push is a no-op.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidLockPreferencesTest {

    private lateinit var prefs: HalitePreferences
    private lateinit var bridge: JsBridgeKidLockDelegate
    private val changes = mutableListOf<String>()

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = HalitePreferences(ctx)
        bridge = JsBridgeKidLockDelegate { prefs }
        JsBridgeKidLockDelegate.onChanged = { changes += it }
    }

    @After
    fun tearDown() { JsBridgeKidLockDelegate.onChanged = null }

    @Test
    fun `defaults - never locked, every day, take back on, no unlock`() {
        val k = prefs.kidLock
        assertEquals(listOf("never", null, true, ""), listOf(k.mode, k.days, k.takeBack, k.unlockedUntil))
    }

    @Test
    fun `a phone schedule arrives in the row-194 shapes`() {
        bridge.setMode("scheduled")
        bridge.setLockAt("19:30")
        bridge.setUnlockAt("07:00")
        bridge.setDays("""["sun","mon","tue","wed","thu"]""") // nativeJson: the JSON text of the array
        bridge.setTakeBack(false)
        bridge.setUnlockedUntil("\"2026-10-10T00:15:00.000Z\"")  // nativeJson: a JSON string
        val k = prefs.kidLock
        assertEquals("scheduled", k.mode)
        assertEquals(listOf("sun", "mon", "tue", "wed", "thu"), k.days)
        assertEquals("2026-10-10T00:15:00.000Z", k.unlockedUntil)
        assertEquals("mode=scheduled 19:30-07:00 days=sun,mon,tue,wed,thu takeBack=false until=2026-10-10T00:15:00.000Z", k.describe())
        assertEquals(6, changes.size)
    }

    // Mutation: drop the "changed?" check in a setter => red (a boot push of the same value would re-fire the
    // controller every launch: the 8x-alarm-reschedule class lint:settings I2 names).
    @Test
    fun `the same value pushed again changes nothing`() {
        bridge.setMode("always"); bridge.setDays("[]"); bridge.setUnlockedUntil("")
        changes.clear()
        bridge.setMode("always"); bridge.setDays("[]"); bridge.setUnlockedUntil("")
        assertEquals(emptyList<String>(), changes)
    }

    @Test
    fun `Lock again now - a null until clears it, and an empty days array is no days, not every day`() {
        bridge.setUnlockedUntil("\"2026-10-10T00:15:00.000Z\"")
        bridge.setUnlockedUntil("")
        assertEquals("", prefs.kidLock.unlockedUntil)
        bridge.setDays("[]")
        assertEquals(emptyList<String>(), prefs.kidLock.days)
        bridge.setDays("")
        assertNull(prefs.kidLock.days)
    }

    @Test
    fun `garbage is refused to a safe reading, never stored as given`() {
        bridge.setMode("sometimes")
        assertEquals("never", prefs.kidLock.mode)
        bridge.setDays("""{"not":"a list"}""")
        assertNull(prefs.kidLock.days)
    }
}
