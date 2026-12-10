package com.dashieapp.Dashie.halite.lock

import android.app.Activity
import android.content.Context
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.sidebar.dialogs.LockDialogs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast

/** The kid tablet's grown-up gate (KS B1; John's rulings 10-09). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KidPinGateTest {

    private lateinit var activity: Activity
    private lateinit var pins: HouseholdPinStore
    private lateinit var gate: KidPinGate
    private val answers = mutableListOf<Boolean>()
    private val salt = "00112233445566778899aabbccddeeff"

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(androidx.appcompat.R.style.Theme_AppCompat)
        activity.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        pins = HouseholdPinStore(activity)
        gate = gate(enforcing = false)
    }

    private fun gate(enforcing: Boolean) =
        KidPinGate(activity, pins, LockDialogs(activity, HalitePreferences(activity)), { enforcing }, { "test-runtime" })

    private fun setPin(pin: String) =
        pins.set("""{"hash":"${HouseholdPinStore.hash(pin, salt)}","salt":"$salt","length":${pin.length},"updatedAt":"x"}""")

    @Test
    fun `no household PIN - through as today, once, and it says how to set one`() {
        pins.set("")   // NONE: a cloud read said no PIN (D-307). Never-told is the NOT_RECEIVED legs below.
        gate.ask("grownup") { answers += it }
        assertEquals(listOf(true), answers)
        assertEquals(KidPinGate.NO_PIN_HINT, ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a PIN the 4-digit pad cannot take is refused, not waved through`() {
        setPin("123456")
        gate.ask("parents") { answers += it }
        assertEquals(listOf(false), answers)
    }

    @Test
    fun `with a PIN set the pad opens and nothing is answered until it is used`() {
        setPin("1234")
        gate.ask("grownup") { answers += it }
        assertNotNull(ShadowDialog.getLatestDialog())
        assertEquals(emptyList<Boolean>(), answers)
    }

    // D-307 matrix. Mutant "always enforce" reds the legacy leg (O's lockout of a parent on shipped full mode);
    // mutant "never enforce" reds the enforcing leg (the hole).
    @Test
    fun `never told, enforcing - denied with the not-received hint, a NONE household is still through`() {
        gate(enforcing = true).ask("grownup") { answers += it }
        assertEquals(listOf(false), answers)
        assertEquals(KidPinGate.NOT_RECEIVED_HINT, ShadowToast.getTextOfLatestToast())
        pins.set("")
        gate(enforcing = true).ask("grownup") { answers += it }
        assertEquals(listOf(false, true), answers)
    }

    @Test
    fun `never told, page has not announced - legacy through, as today`() {
        gate(enforcing = false).ask("grownup") { answers += it }
        assertEquals(listOf(true), answers)
        assertEquals(KidPinGate.NO_PIN_HINT, ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `never told with a PIN arriving later - the pad opens, nothing answered yet`() {
        setPin("1234")
        gate(enforcing = true).ask("parents") { answers += it }
        assertNotNull(ShadowDialog.getLatestDialog())
        assertEquals(emptyList<Boolean>(), answers)
    }

    @Test
    fun `Parents asks a PIN only when one is SET - the locked message never promises a pad that is not there`() {
        assertEquals(false, KidPinGate.asksPin(pins))          // NOT_RECEIVED
        pins.set("")
        assertEquals(false, KidPinGate.asksPin(pins))          // NONE
        setPin("1234")
        assertEquals(true, KidPinGate.asksPin(pins))           // SET
        assertEquals(LockedToast.KID, LockedToast.text(kidLocked = true, parentsAsksPin = false))
    }
}
