package com.dashieapp.Dashie.halite.lock

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.LockGate
import com.dashieapp.Dashie.halite.lock.KidsParentsEntry.Decision
import com.dashieapp.Dashie.halite.preferences.LockPreferences
import com.dashieapp.Dashie.halite.sidebar.dialogs.LockDialogs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * D-530: the Dashie Kids parent area's entry asks the household PIN, whatever the family kiosk lock says.
 *
 * 🔴 IR's acceptance leg is the first: lock_settings ABSENT - the shipped state, not `false`, which is only what you get
 * after someone sets it. On the decision this replaced (`consumeOneSettingsEntry() || LockGate.isAllowedNow`) that
 * state ENTERS, so the leg reds on it (mutant: remove the Kids branch from decide()).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidsParentsEntryTest {

    private lateinit var activity: Activity
    private lateinit var lockPrefs: SharedPreferences

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(androidx.appcompat.R.style.Theme_AppCompat)
        lockPrefs = activity.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE)
        lockPrefs.edit().clear().commit()
        LockGate.clearGrace()
        KidsParentsEntry.kidsApp = { true }
    }

    @After
    fun tearDown() {
        KidsParentsEntry.kidsApp = { com.dashieapp.Dashie.BuildConfig.KIDS_APP }
        LockGate.clearGrace()
    }

    private fun kids(on: Boolean) { KidsParentsEntry.kidsApp = { on } }

    @Test
    fun `KIDS lock_settings ABSENT - the shipped state - asks the household PIN, on a restore too`() {
        assertFalse("precondition: lock_settings must be ABSENT, not false", lockPrefs.contains("lock_settings"))
        assertFalse("precondition: no legacy kiosk lock either", lockPrefs.contains("kiosk_locked"))
        assertEquals(Decision.ASK_KID_PIN, KidsParentsEntry.decide(activity, restored = true))
        assertEquals(Decision.ASK_KID_PIN, KidsParentsEntry.decide(activity, restored = false))
    }

    @Test
    fun `KIDS lock_settings false asks`() {
        LockPreferences(activity).lockSettings = false
        assertEquals(Decision.ASK_KID_PIN, KidsParentsEntry.decide(activity, restored = true))
    }

    @Test
    fun `KIDS lock_settings true with mechanism anyone asks - the family lock's own passes do not leak into Kids`() {
        val lock = LockPreferences(activity)
        lock.lockSettings = true
        lock.unlockMechanism = LockPreferences.UNLOCK_MECHANISM_ANYONE
        assertEquals(Decision.ASK_KID_PIN, KidsParentsEntry.decide(activity, restored = true))
    }

    @Test
    fun `KIDS never reads the kiosk lock - a legacy kiosk_locked is NOT migrated by the decision`() {
        lockPrefs.edit().putBoolean("kiosk_locked", true).commit()
        val before = lockPrefs.all.toMap()
        assertEquals(Decision.ASK_KID_PIN, KidsParentsEntry.decide(activity, restored = true))
        assertEquals(before, lockPrefs.all.toMap())
        assertFalse(lockPrefs.contains("lock_settings"))
        // Positive control: the snapshot CAN see the migrating getter's write (else the equality above proves nothing).
        LockPreferences(activity).lockSettings
        assertNotEquals(before, lockPrefs.all.toMap())
    }

    @Test
    fun `KIDS a fresh one-entry pass enters once, and the next entry asks again`() {
        LockGate.grantOneSettingsEntry("test")
        assertEquals(Decision.ENTER, KidsParentsEntry.decide(activity, restored = false))
        assertEquals(Decision.ASK_KID_PIN, KidsParentsEntry.decide(activity, restored = false))
    }

    @Test
    fun `FAMILY control - unchanged - kiosk lock absent enters, locked with a device PIN asks the LOCK pin`() {
        kids(false)
        assertFalse(lockPrefs.contains("lock_settings"))
        assertEquals(Decision.ENTER, KidsParentsEntry.decide(activity, restored = false))
        val lock = LockPreferences(activity)
        lock.lockSettings = true
        lock.unlockMechanism = LockPreferences.UNLOCK_MECHANISM_PIN
        lock.lockPin = "1234"
        assertEquals(Decision.ASK_LOCK_PIN, KidsParentsEntry.decide(activity, restored = false))
        LockGate.grantOneSettingsEntry("test")
        assertEquals(Decision.ENTER, KidsParentsEntry.decide(activity, restored = false))
    }

    @Test
    fun `NO household PIN - the tile lets the parent in (10-09) but mints NO entry pass`() {
        val pins = HouseholdPinStore(activity).also { it.set("") }   // NONE
        val outcomes = mutableListOf<KidPinGate.Outcome>()
        KidPinGate(activity, pins, LockDialogs(activity, HalitePreferences(activity)), { true }, { "test" })
            .askFor("parents") { outcomes += it }
        assertEquals(listOf(KidPinGate.Outcome.NO_PIN), outcomes)
        assertFalse(KidsParentsEntry.tilePaysForEntry(KidPinGate.Outcome.NO_PIN, householdIsDevicePin = true, kids = true))
        assertFalse(KidsParentsEntry.tilePaysForEntry(KidPinGate.Outcome.NO_PIN, householdIsDevicePin = true, kids = false))
    }

    @Test
    fun `a VERIFIED PIN pays for entry in Kids whatever the device PIN source - the family keeps its condition`() {
        assertTrue(KidsParentsEntry.tilePaysForEntry(KidPinGate.Outcome.VERIFIED, householdIsDevicePin = false, kids = true))
        assertTrue(KidsParentsEntry.tilePaysForEntry(KidPinGate.Outcome.VERIFIED, householdIsDevicePin = true, kids = false))
        assertFalse(KidsParentsEntry.tilePaysForEntry(KidPinGate.Outcome.VERIFIED, householdIsDevicePin = false, kids = false))
        assertFalse(KidsParentsEntry.tilePaysForEntry(KidPinGate.Outcome.DENIED, householdIsDevicePin = true, kids = true))
    }

    @Test
    fun `SOURCE PIN (not run) - SettingsActivity and the Parents tile go through this decision`() {
        val activitySrc = File("src/main/java/com/dashieapp/Dashie/halite/settings/SettingsActivity.kt").readText()
        val onCreate = activitySrc.substringAfter("override fun onCreate(").substringBefore("override fun onNewIntent(")
        val decideAt = onCreate.indexOf("KidsParentsEntry.decide(this, restored = savedInstanceState != null)")
        assertTrue("onCreate must ask KidsParentsEntry", decideAt >= 0)
        assertTrue("the decision must precede the restore-skipped navigate_to block",
            decideAt < onCreate.indexOf("val navigateTo = intent?.getStringExtra(\"navigate_to\")"))
        assertFalse("the old predicate must not survive beside it", onCreate.contains("LockGate.isAllowedNow(this)"))
        val tileSrc = File("src/main/java/com/dashieapp/Dashie/webview/callbacks/JsBridgeNavigationCallbacks.kt").readText()
        assertTrue(tileSrc.contains("KidsParentsEntry.tilePaysForEntry(outcome, householdIsDevicePin)"))
        assertFalse("the grant must not rest on a PIN merely EXISTING", tileSrc.contains("pins.hasPin"))
    }
}
