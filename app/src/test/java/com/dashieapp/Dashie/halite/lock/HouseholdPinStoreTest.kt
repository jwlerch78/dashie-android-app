package com.dashieapp.Dashie.halite.lock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The household PIN on the tablet (KS B1, contracts row 194). The hash vector is READ from the JS test
 * (dashieapp_staging js/data/settings/household-pin.test.js), which computed it outside both codebases, so the two
 * sides cannot drift apart silently: change the format on either side and one of the two tests goes red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HouseholdPinStoreTest {

    private lateinit var store: HouseholdPinStore
    private val salt = "00112233445566778899aabbccddeeff"

    /** The vector as the JS test pins it; falls back to the literal when the staging clone is not beside this repo. */
    private val vector: String by lazy {
        val js = listOf("../dashieapp_staging", "../../projects/dashieapp_staging", System.getProperty("user.home") + "/projects/dashieapp_staging")
            .map { File(it, "js/data/settings/household-pin.test.js") }.firstOrNull { it.exists() }
        js?.readText()?.let { Regex("const VECTOR = '([0-9a-f]{64})'").find(it)?.groupValues?.get(1) }
            ?: "f377124b2c2ffeb096001d94cb0e3df86fbe20ad9981335bc624b960d4d80924"
    }
    private fun record(hash: String = vector) = """{"hash":"$hash","salt":"$salt","length":4,"updatedAt":"x"}"""

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        store = HouseholdPinStore(ctx)
    }

    @Test
    fun `hash format matches the JS side's externally computed vector`() {
        assertEquals(vector, HouseholdPinStore.hash("1234", salt))
    }

    @Test
    fun `the right PIN matches, a wrong one, a bad PIN and a malformed record do not`() {
        assertTrue(HouseholdPinStore.verify("1234", record()))
        assertTrue(HouseholdPinStore.verify("1234", record(vector.uppercase())))
        assertFalse(HouseholdPinStore.verify("1235", record()))
        assertFalse(HouseholdPinStore.verify("12a4", record()))
        assertFalse(HouseholdPinStore.verify("1234", """{"salt":"$salt"}"""))
        assertFalse(HouseholdPinStore.verify("1234", "not json"))
        assertFalse(HouseholdPinStore.verify("1234", ""))
    }

    @Test
    fun `a pushed record is held, and Turn off PIN clears it`() {
        assertFalse(store.hasPin)
        store.set(record())
        assertTrue(store.hasPin)
        assertEquals(4, store.length)
        assertTrue(store.verify("1234"))
        store.set("")
        assertFalse(store.hasPin)
        assertFalse(store.verify("1234"))
    }

    @Test
    fun `an unreadable push counts as no PIN rather than keeping the old one`() {
        store.set(record())
        store.set("{garbage")
        assertFalse(store.hasPin)
    }

    // D-307: three states. The second leg is RED on the pre-10-18 store (set("") onto an absent key wrote nothing).
    @Test
    fun `never told is NOT_RECEIVED, not no PIN`() {
        assertEquals(PinState.NOT_RECEIVED, store.state())
        assertFalse(store.hasPin)
    }

    @Test
    fun `a cloud no-PIN onto a fresh install is written - NOT_RECEIVED becomes NONE`() {
        store.set("")
        assertEquals(PinState.NONE, store.state())
        assertFalse(store.hasPin)
    }

    @Test
    fun `a record is SET, Turn off is NONE, sign-out removal is NOT_RECEIVED again`() {
        store.set(record())
        assertEquals(PinState.SET, store.state())
        store.set("")
        assertEquals(PinState.NONE, store.state())
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE).edit().remove(HouseholdPinStore.KEY).commit()
        assertEquals(PinState.NOT_RECEIVED, store.state())
    }

    @Test
    fun `an unreadable record is NONE, never NOT_RECEIVED`() {
        store.set("{garbage")
        assertEquals(PinState.NONE, store.state())
    }

    @Test
    fun `the wire words are the ones both platforms log`() {
        assertEquals(listOf("notReceived", "none", "set"), PinState.values().map { it.wire })
    }
}
