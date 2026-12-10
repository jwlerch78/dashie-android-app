package com.dashieapp.Dashie.halite.lock

import android.app.ActivityManager
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * The dashboard Lock's one predicate and its report (KS 2026-10-09; O rulings 2 and 3).
 *
 * Pinned:
 *  - the engine is called only when the DERIVED value changes (a settings re-push of the same value
 *    must not re-apply — that would undo a lock set from the Lock App dialog);
 *  - a lock or unlock on the tablet becomes the synced intent on a dashboard, never on a kid tablet;
 *  - the report names the intent it was made for, and the five states match the server's whitelist.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceLockPolicyTest {

    private lateinit var prefs: HalitePreferences
    private val engineCalls = mutableListOf<Boolean>()
    private var kid = false

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = HalitePreferences(ctx)
        engineCalls.clear()
        kid = false
        DeviceLockPolicy.bind(prefs, isKidTablet = { kid }, engine = { engineCalls += it })
    }

    private fun drain() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun phoneLock_appliesOnce_andARepushIsANoOp() {
        DeviceLockPolicy.setDashboardLockedFromCloud(true); drain()
        DeviceLockPolicy.setDashboardLockedFromCloud(true); drain()
        DeviceLockPolicy.recompute("settings re-push"); drain()
        assertEquals(listOf(true), engineCalls)
        assertTrue(prefs.lock.dashboardLocked)
        DeviceLockPolicy.setDashboardLockedFromCloud(false); drain()
        assertEquals(listOf(true, false), engineCalls)
    }

    @Test
    fun aDialogLock_isNotUndoneByTheNextSettingsPush() {
        // The dialog applied the lock itself; a later push of the (unchanged) synced value must not unlock.
        DeviceLockPolicy.localLockChanged(true, "Lock App dialog", alreadyApplied = true); drain()
        DeviceLockPolicy.setDashboardLockedFromCloud(true); drain()
        DeviceLockPolicy.recompute("settings re-push"); drain()
        assertEquals(emptyList<Boolean>(), engineCalls)
        assertTrue("a dashboard's local lock becomes the synced intent", prefs.lock.dashboardLocked)
        assertTrue(DeviceLockPolicy.appliedIntent())
    }

    @Test
    fun aKidTabletUnlock_neverClearsTheDashboardIntent() {
        kid = true
        prefs.lock.dashboardLocked = true
        DeviceLockPolicy.localLockChanged(false, "Lock App dialog", alreadyApplied = true); drain()
        assertTrue("kid unlocks belong to kidUnlockedUntil (B2), not dashboardLocked", prefs.lock.dashboardLocked)
    }

    // Mutation: restore the interim "kid tablet's local lock applied as asked" branch => red (the :2323 unlock unpins).
    @Test
    fun onAKidTablet_theKioskApiCannotUnlockOverTheKidLock() {
        kid = true
        DeviceLockPolicy.bind(prefs, isKidTablet = { kid }, engine = { engineCalls += it }, kidLockActive = { true })
        DeviceLockPolicy.recompute("kid lock"); drain()
        DeviceLockPolicy.localLockChanged(false, ":2323 kiosk API", alreadyApplied = false); drain()
        assertEquals("the kid lock decides; the kiosk API's unlock is logged and dropped", listOf(true), engineCalls)
    }

    @Test
    fun theKioskApi_goesThroughThePolicy() {
        DeviceLockPolicy.localLockChanged(true, ":2323 kiosk API", alreadyApplied = false); drain()
        assertEquals(listOf(true), engineCalls)
        assertTrue(prefs.lock.dashboardLocked)
    }

    @Test
    fun report_namesTheAppliedIntent_andDedupes() {
        DeviceLockPolicy.setDashboardLockedFromCloud(true); drain()
        val sent = mutableListOf<String>()
        LockEngagedReporter.sink = { sent += it }
        LockEngagedReporter.report("immersive", "test")
        LockEngagedReporter.report("immersive", "test again")
        LockEngagedReporter.report("bogus", "test")
        assertEquals(1, sent.size)
        val le = JSONObject(sent[0]).getJSONObject("lockEngaged")
        assertEquals("immersive", le.getString("state"))
        assertTrue(le.getBoolean("forLocked"))
        assertEquals(sent[0], LockEngagedReporter.latest())
        LockEngagedReporter.sink = null
    }

    @Test
    fun states_matchTheServerWhitelist_andLockTaskModesMap() {
        // supabase/functions/database-operations/handlers/device-state-report.ts LOCK_ENGAGED_STATES
        assertEquals(listOf("owner", "pinned", "awaiting", "immersive", "none"), LockEngagedReporter.STATES)
        assertEquals("owner", LockEngagedReporter.stateForLockTaskMode(ActivityManager.LOCK_TASK_MODE_LOCKED))
        assertEquals("pinned", LockEngagedReporter.stateForLockTaskMode(ActivityManager.LOCK_TASK_MODE_PINNED))
        assertEquals("immersive", LockEngagedReporter.stateForLockTaskMode(ActivityManager.LOCK_TASK_MODE_NONE))
        assertFalse(LockEngagedReporter.STATES.contains("locked"))
    }
}
