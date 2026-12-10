package com.dashieapp.Dashie.halite.lock

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The kid lock applied (B2 step 3, KS), against DeviceLockPolicy with a recording engine and an alarm that RECORDS
 * what it is armed with but NEVER fires. O's conditions 1 and 5 are pinned here:
 *  - the alarm never fires, and a resume alone produces the right lock;
 *  - after a zone change the re-armed instant is the wall-clock boundary in the NEW zone (19:30 LA), not the old
 *    instant (16:30 LA) - the two outcomes are the two hypotheses, so this can fail informatively.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidLockControllerTest {

    private lateinit var prefs: HalitePreferences
    private val engine = mutableListOf<Boolean>()
    private val armed = mutableListOf<ZonedDateTime?>()
    private var clock: ZonedDateTime = ZonedDateTime.of(LocalDate.parse("2026-10-09"), LocalTime.NOON, ZoneId.of("America/New_York"))
    private var kid = true
    private var offered = true

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = HalitePreferences(ctx)
        DeviceLockPolicy.bind(prefs, isKidTablet = { kid }, engine = { engine += it }, kidLockActive = { KidLockController.isLocked() })
    }

    private val takeBacks = mutableListOf<String>()
    private fun bind() { KidLockController.bind(prefs, { kid }, { offered }, { armed += it }, now = { clock }, takeBack = { takeBacks += it }); idle() }
    private fun idle() = Shadows.shadowOf(Looper.getMainLooper()).idle()
    private fun schedule() { prefs.kidLock.mode = "scheduled"; prefs.kidLock.lockAt = "19:30"; prefs.kidLock.unlockAt = "07:00" }
    private fun nyAt(t: String) = ZonedDateTime.of(LocalDate.parse("2026-10-09"), LocalTime.parse(t), ZoneId.of("America/New_York"))

    // Mutation: drop the recompute from resume (or make it depend on the alarm) => red.
    @Test
    fun `the alarm NEVER fires, and a resume alone locks the tablet inside the window`() {
        schedule()
        bind()
        assertEquals(listOf<Boolean>(), engine)          // noon: outside, nothing applied
        assertEquals(nyAt("19:30"), armed.last())         // armed, and the stub never calls back
        clock = nyAt("20:05")
        KidLockController.recompute("resume"); idle()
        assertEquals(listOf(true), engine)
    }

    @Test
    fun `a reboot inside the window locks at bind (boot) with no alarm at all`() {
        schedule()
        clock = nyAt("21:00")
        bind()
        assertEquals(listOf(true), engine)
    }

    @Test
    fun `after a time-zone change the re-armed boundary is 19 30 in the NEW zone, not the old instant`() {
        schedule()
        bind()
        assertEquals(nyAt("19:30").toInstant(), armed.last()!!.toInstant())
        clock = clock.withZoneSameInstant(ZoneId.of("America/Los_Angeles"))     // 09:00 LA, same instant
        KidLockController.recompute("timezone"); idle()
        val la = ZonedDateTime.of(LocalDate.parse("2026-10-09"), LocalTime.parse("19:30"), ZoneId.of("America/Los_Angeles"))
        assertEquals(la.toInstant(), armed.last()!!.toInstant())               // 16:30 LA would mean the stale instant
    }

    @Test
    fun `Unlock for unpins, its expiry pins again`() {
        prefs.kidLock.mode = "always"
        bind()
        assertEquals(listOf(true), engine)
        prefs.kidLock.unlockedUntil = clock.plusMinutes(15).toInstant().toString()
        KidLockController.recompute("settings:unlockedUntil"); idle()
        assertEquals(listOf(true, false), engine)
        assertEquals(clock.plusMinutes(15).toInstant(), armed.last()!!.toInstant())
        clock = clock.plusMinutes(16)
        KidLockController.recompute("alarm"); idle()
        assertEquals(listOf(true, false, true), engine)
    }

    @Test
    fun `not a kid tablet - the kid lock never touches the engine (the dashboard lock is untouched)`() {
        kid = false
        prefs.kidLock.mode = "always"
        bind()
        assertEquals(listOf<Boolean>(), engine)
    }

    @Test
    fun `Exit once drops the lock, and the next resume brings it back`() {
        prefs.kidLock.mode = "always"
        bind()
        KidLockController.exitOnce(); idle()
        KidLockController.recompute("resume"); idle()
        assertEquals(listOf(true, false, true), engine)
    }

    // Mutation: take back on every recompute that is locked (or never) => red.
    @Test
    fun `the screen is taken back when the lock turns ON while running - not at boot, not on resume`() {
        schedule()
        clock = nyAt("21:00")
        bind()                                              // boot inside the window: no take-back
        KidLockController.recompute("resume"); idle()       // still locked: no take-back
        assertEquals(listOf<String>(), takeBacks)
        clock = nyAt("12:00"); KidLockController.recompute("time"); idle()   // unlocked
        clock = nyAt("19:30"); KidLockController.recompute("alarm"); idle()  // turns ON while running
        assertEquals(listOf("alarm"), takeBacks)
        clock = nyAt("12:00"); KidLockController.recompute("time"); idle()
        clock = nyAt("19:31"); KidLockController.recompute("resume"); idle() // turned on, but Dashie is in front
        assertEquals(listOf("alarm"), takeBacks)
    }

    // ── A fresh start (recents swipe-away, reboot, update) - Fire 10-10: ~10 s UNLOCKED before the page's push ──────
    private fun bindWithGate(gate: com.dashieapp.Dashie.halite.widgets.KidTabletDeviceGate, persisted: Boolean) {
        gate.addListener { KidLockController.recompute("kid-tablet-bit") }   // as DialogHostWiring does
        KidLockController.bind(prefs, { KidLockController.kidTabletNow(gate.answered, gate.isKidTablet, persisted) },
            { offered }, { armed += it }, now = { clock })
        idle()
    }

    // Mutation: read only the page's answer (drop the persisted fallback) => red (unlocked at boot, the 10 s gap).
    @Test
    fun `a fresh start on a kid tablet is locked at boot, before the page answers - and the page's answer then wins`() {
        prefs.kidLock.mode = "always"
        val gate = com.dashieapp.Dashie.halite.widgets.KidTabletDeviceGate(kidsApp = false /* the FAMILY app; Dashie Kids is a kid tablet by build */)
        bindWithGate(gate, persisted = true)
        assertEquals("locked at boot from the persisted bit", listOf(true), engine)
        gate.set(false); idle()                    // the page says: not a kid tablet (kid mode turned off)
        assertEquals("the page's answer wins, even though the gate itself did not change", listOf(true, false), engine)
    }

    @Test
    fun `control - no persisted bit, a fresh start stays unlocked until the page says kid tablet`() {
        prefs.kidLock.mode = "always"
        val gate = com.dashieapp.Dashie.halite.widgets.KidTabletDeviceGate(kidsApp = false /* the FAMILY app; Dashie Kids is a kid tablet by build */)
        bindWithGate(gate, persisted = false)
        assertEquals(listOf<Boolean>(), engine)
        gate.set(true); idle()
        assertEquals(listOf(true), engine)
    }

    // ── The cohort gate (AlphaSurfaces.kidLock, John 10-15: the lock is a beta-account feature) ──────────────────────
    // Mutation: drop `if (!offered)` from KidLockState.evaluate (or pass `true` from the controller) => red.
    @Test
    fun `without beta access a set lock is treated as OFF, and gaining access re-decides it without a resume`() {
        schedule()
        clock = nyAt("21:00")
        offered = false
        bind()
        assertEquals(listOf<Boolean>(), engine)                                  // inside the window, but not offered
        assertEquals(KidLockState.NO_ACCESS, KidLockController.verdict()?.reason)
        assertEquals("", org.json.JSONObject(KidLockController.stateJson()).getString("chip"))   // no kid chip
        offered = true
        KidLockController.recompute("access-level"); idle()                     // what syncFeatureVisibility calls
        assertEquals(listOf(true), engine)
    }
}
