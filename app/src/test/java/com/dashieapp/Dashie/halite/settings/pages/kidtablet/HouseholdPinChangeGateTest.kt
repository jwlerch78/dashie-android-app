package com.dashieapp.Dashie.halite.settings.pages.kidtablet

import android.app.Activity
import android.content.Context
import android.widget.TextView
import com.dashieapp.Dashie.R
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.lock.HouseholdPinStore
import com.dashieapp.Dashie.halite.lock.KidPinGate
import com.dashieapp.Dashie.halite.lock.PinState
import com.dashieapp.Dashie.halite.settings.pages.kidtablet.HouseholdPinChange.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowToast

/**
 * D-545: "Household PIN · Change" asks the CURRENT PIN before a new one, and the row still SETS a PIN where none exists.
 *
 * 🔴 The first leg is red-first: on c5dd71d0a a tap with a PIN set opened "New household PIN" straight away (the page
 * being open was taken as proof of a grown-up). Mutants: "VERIFY -> SET" reds legs 1-2; "NOT_RECEIVED -> SET" (the
 * D-307 collapse) reds the refuse leg; "always VERIFY" (the obvious fix) reds the NONE leg.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HouseholdPinChangeGateTest {

    private lateinit var activity: Activity
    private lateinit var prefs: HalitePreferences
    private lateinit var pins: HouseholdPinStore
    private val salt = "00112233445566778899aabbccddeeff"
    private var asks = 0

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(androidx.appcompat.R.style.Theme_AppCompat)
        activity.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = HalitePreferences(activity)
        pins = HouseholdPinStore(activity)
        ShadowLog.clear()
        asks = 0
    }

    private fun setPin(pin: String) =
        pins.set("""{"hash":"${HouseholdPinStore.hash(pin, salt)}","salt":"$salt","length":${pin.length},"updatedAt":"x"}""")

    private fun latestTitle(): String? =
        ShadowDialog.getLatestDialog()?.findViewById<TextView>(R.id.dialogTitle)?.text?.toString()

    private fun dropped(why: String) =
        ShadowLog.getLogs().any { "DROP: KIDPIN change not saved ($why)" in it.msg }

    /** start() with the current-PIN ask answered by [outcome] (counted, so a leg can prove it was or was not asked). */
    private fun startAnswering(outcome: KidPinGate.Outcome) =
        HouseholdPinChange.start(activity, prefs, pins, askCurrent = { asks++; it(outcome) }, onDone = {})

    @Test
    fun `RED-FIRST - with a PIN set, the real gate's pad opens first, not the new-PIN prompt`() {
        setPin("1234")
        HouseholdPinChange.start(activity, prefs, onDone = {})
        assertEquals("Grown-ups only", latestTitle())
    }

    @Test
    fun `a wrong or cancelled current PIN saves nothing and never reaches the new-PIN prompt`() {
        setPin("1234")
        startAnswering(KidPinGate.Outcome.DENIED)
        assertEquals(1, asks)
        assertNull(latestTitle())
        assertTrue(dropped("current PIN not verified: denied"))
    }

    @Test
    fun `a verified current PIN goes on to the new PIN`() {
        setPin("1234")
        startAnswering(KidPinGate.Outcome.VERIFIED)
        assertEquals(1, asks)
        assertEquals(HouseholdPinChange.NEW_TITLE, latestTitle())
    }

    @Test
    fun `NO_PIN from the gate where a PIN was SET is refused - it verified nothing`() {
        setPin("1234")
        startAnswering(KidPinGate.Outcome.NO_PIN)
        assertNull(latestTitle())
        assertTrue(dropped("current PIN not verified: no_pin"))
    }

    @Test
    fun `NONE - a household with no PIN can still SET one, unasked`() {
        pins.set("")
        assertEquals(PinState.NONE, pins.state())
        startAnswering(KidPinGate.Outcome.DENIED)   // must not be consulted
        assertEquals(0, asks)
        assertEquals(HouseholdPinChange.NEW_TITLE, latestTitle())
    }

    @Test
    fun `NOT_RECEIVED - refused, fail closed, with the not-received hint, never the NONE branch`() {
        assertEquals(PinState.NOT_RECEIVED, pins.state())
        startAnswering(KidPinGate.Outcome.VERIFIED)  // must not be consulted
        assertEquals(0, asks)
        assertNull(latestTitle())
        assertTrue(dropped("household PIN not received yet"))
        assertEquals(KidPinGate.NOT_RECEIVED_HINT, ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `firstStep - the three states, one answer each`() {
        assertEquals(Step.SET, HouseholdPinChange.firstStep(PinState.NONE))
        assertEquals(Step.VERIFY, HouseholdPinChange.firstStep(PinState.SET))
        assertEquals(Step.REFUSE, HouseholdPinChange.firstStep(PinState.NOT_RECEIVED))
    }
}
