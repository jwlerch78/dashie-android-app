package com.dashieapp.Dashie.halite.settings.permissions

import android.Manifest
import android.app.Activity
import com.dashieapp.Dashie.halite.settings.permissions.LocationDisclosure.Purpose
import com.dashieapp.Dashie.halite.settings.schema.wiring.BluetoothHaSettingsWiring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Play prominent disclosure before EVERY location prompt (KS 10-19, O approved): Bluetooth for HA (page-open, the
 * switch, after-restart) and Smart Home's Bluetooth scan.
 *
 * FLOOR: proves the gate's order, that the only launch sites go through it, and the wording rules. It does NOT prove a
 * device shows it: the device proof is "fresh install, switch on ⇒ the dialog ⇒ Continue ⇒ Android's Nearby devices +
 * Location prompts; deny, reopen the page ⇒ no bare prompt", with `BLELOC: disclosure shown` in the log.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocationDisclosureTest {

    private val scan = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION)
    private val events = mutableListOf<String>()
    private fun disclose(answer: Boolean): (Purpose, (Boolean) -> Unit) -> Unit = { p, done -> events += "disclose:$p"; done(answer) }

    // Mutant: ask() before disclose() ⇒ the order is ask,disclose ⇒ red.
    @Test fun `a location request shows the disclosure FIRST and asks only on Continue`() {
        LocationDisclosure.thenAsk(scan, Purpose.HA_SENSORS, disclose(true), ask = { events += "ask" })
        assertEquals(listOf("disclose:HA_SENSORS", "ask"), events)
    }

    @Test fun `Not now never prompts`() {
        var declined = false
        LocationDisclosure.thenAsk(scan, Purpose.HA_SENSORS, disclose(false), ask = { events += "ask" }, declined = { declined = true })
        assertEquals(listOf("disclose:HA_SENSORS"), events)
        assertTrue(declined)
    }

    // O's corrected proposal, nailed down: a once-ever flag (show the first time, then ask bare) ⇒ the second request has
    // no disclosure before its ask ⇒ red. The disclosure belongs to the REQUEST, not the install.
    @Test fun `EVERY location request is disclosed, not only the first`() {
        repeat(2) { LocationDisclosure.thenAsk(scan, Purpose.HA_SENSORS, disclose(true), ask = { events += "ask" }) }
        assertEquals(listOf("disclose:HA_SENSORS", "ask", "disclose:HA_SENSORS", "ask"), events)
    }

    @Test fun `CONTROL - a request with no location permission asks without the disclosure`() {
        LocationDisclosure.thenAsk(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), Purpose.HA_SENSORS, disclose(true), ask = { events += "ask" })
        assertEquals(listOf("ask"), events)
        assertTrue(LocationDisclosure.needed(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)))
    }

    // L3 (the one O protects): after "Not now" the page stops asking BY ITSELF, while the switch still discloses and asks.
    // Mutant: autoAskOnOpen ignores `declined` ⇒ the reopen nags ⇒ red; the switch consulting it ⇒ the source leg reds.
    @Test fun `after Not now the page-open auto-ask stops, but the switch still asks`() {
        assertTrue(BluetoothHaSettingsWiring.autoAskOnOpen(enabled = true, hasPermission = false, blocked = false, declined = false))
        assertFalse(BluetoothHaSettingsWiring.autoAskOnOpen(enabled = true, hasPermission = false, blocked = false, declined = true))
        val src = File(WIRING).readText()
        val toggle = src.substringAfter("register(\"bleHaEnabledChanged\")").substringBefore("registry.register").substringBefore("    private fun")
        assertFalse("the switch must not consult the page-open rule", toggle.contains("autoAskOnOpen") || toggle.contains("!declinedDisclosure"))
        assertTrue("the switch re-arms the ask", toggle.contains("declinedDisclosure = false"))
    }

    // L4: the gate is the ONLY way to Android. A second `.launch(` in either file is a bare prompt.
    @Test fun `every location launch goes through the gate`() {
        val wiring = File(WIRING).readText()
        assertEquals(1, Regex("""\.launch\(""").findAll(wiring).count())
        assertTrue(wiring.contains("ask = { launcher?.launch(permissions) }"))
        val smart = File(SMART_HOME).readText()
        assertEquals(1, Regex("""permissionLauncher\.launch\(""").findAll(smart).count())
        assertTrue(smart.contains("ask = { permissionLauncher.launch(perms) }"))
    }

    // L5: the words go to Google. The HA and Smart Home texts may NEVER claim restart/reboot: for the foreground service
    // that is the one path where location is DROPPED (android 3f6c9266d). HA_AFTER_RESTART is exempt ON PURPOSE - that
    // ask IS "Allow it to work after a restart" (sideload/staging only) - so do not "fix" the exemption away.
    @Test fun `the wording is true - never, and no restart claim outside the after-restart ask`() {
        for (p in Purpose.values()) assertTrue("$p must say it never reads, records or shares location",
            p.body.contains("never reads, records or shares your location"))
        for (p in listOf(Purpose.HA_SENSORS, Purpose.SMART_HOME)) {
            val text = (p.title + " " + p.body).lowercase()
            for (word in listOf("reboot", "restart", "resume")) assertFalse("$p must not say '$word'", text.contains(word))
        }
        assertTrue("HA_SENSORS must justify the screen-off use", Purpose.HA_SENSORS.body.contains("while the screen is off"))
    }

    @Test fun `no settings screen to show it on - no disclosure, no prompt`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var answer: Boolean? = null
        LocationDisclosure.dialog(activity)(Purpose.HA_SENSORS) { answer = it }
        assertEquals(false, answer)
    }

    private companion object {
        const val WIRING = "src/main/java/com/dashieapp/Dashie/halite/settings/schema/wiring/BluetoothHaSettingsWiring.kt"
        const val SMART_HOME = "src/main/java/com/dashieapp/Dashie/halite/settings/fragments/SmartHomeCategoryFragment.kt"
    }
}
