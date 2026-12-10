package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The one copy of the `timer-command` message, shared by the local intercept and the brain.
 *
 * 🔴 **The receiver is JS that ships inside the APK**, not native code: the `dashie-parent` /
 * `timer-command` listener in `kiosk-services.bundle.js`. So the field NAMES here are a wire
 * contract with a bundle, and renaming one breaks timers on kiosk with nothing failing in Kotlin.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TimerOverlayCommandTest {

    // ── The wire shape the bundle destructures ───────────────────────────────────────────────

    @Test
    fun `the message carries the fields the overlay listener reads`() {
        val p = TimerOverlayCommand.buildPayload("start_timer", mapOf("durationSeconds" to 120L))!!
        assertEquals("dashie-parent", p.getString("source"))
        assertEquals("timer-command", p.getString("type"))
        assertEquals("create", p.getString("command"))
        assertEquals(120L, p.getLong("durationSeconds"))
    }

    /**
     * Both dialects map onto the overlay's names: the local intercept speaks KotlinIntentPatterns
     * (`start_timer`), the brain speaks the prompt's, and the overlay only knows `create`.
     */
    @Test
    fun `both callers' command names reach the same overlay command`() {
        assertEquals("create", TimerOverlayCommand.buildPayload("start_timer", mapOf("durationSeconds" to 60))!!.getString("command"))
        assertEquals("create", TimerOverlayCommand.buildPayload("create", mapOf("durationSeconds" to 60))!!.getString("command"))
        assertEquals("pause", TimerOverlayCommand.buildPayload("pause_timer", emptyMap())!!.getString("command"))
        assertEquals("cancel", TimerOverlayCommand.buildPayload("cancel_timer", emptyMap())!!.getString("command"))
        // stop_alarm cancels the ringing timer — an alias, not a command of its own.
        assertEquals("cancel", TimerOverlayCommand.buildPayload("stop_alarm", emptyMap())!!.getString("command"))
    }

    // ── Refusals, which must be loud and must send nothing ───────────────────────────────────

    @Test
    fun `an unknown command sends nothing`() {
        assertNull(TimerOverlayCommand.buildPayload("explode", emptyMap()))
    }

    @Test
    fun `a duration-taking command with no duration sends nothing`() {
        assertNull(TimerOverlayCommand.buildPayload("create", emptyMap()))
        assertNull(TimerOverlayCommand.buildPayload("add_time", emptyMap()))
        assertNull(TimerOverlayCommand.buildPayload("subtract_time", emptyMap()))
    }

    // ── The escaping the hand-rolled version got wrong ───────────────────────────────────────

    /**
     * 🔴 The version this replaced built the payload by string concatenation and escaped `'` only.
     * A timer named with a backslash or a newline emitted BROKEN JavaScript, so the command
     * vanished with no error in Kotlin and no error in JS. JSON quoting is why that cannot recur.
     */
    @Test
    fun `a hostile timer name stays inside one JSON string`() {
        val nasty = "it's a \\ \"quote\" \n and a newline"
        val p = TimerOverlayCommand.buildPayload("create", mapOf(
            "durationSeconds" to 60, "timerName" to nasty))!!
        assertEquals(nasty, p.getString("timerName"))
        // Round-trips as valid JSON — which is what makes it valid JS in the postMessage call.
        assertEquals(nasty, org.json.JSONObject(p.toString()).getString("timerName"))
    }

    @Test
    fun `optional fields are omitted rather than sent empty`() {
        val p = TimerOverlayCommand.buildPayload("create", mapOf(
            "durationSeconds" to 60, "description" to "", "timerName" to ""))!!
        assertTrue(!p.has("description") && !p.has("timerName"))
    }

    // ── Delivery: the half that had no test, and therefore the half that broke ───────────────

    /**
     * 🔴 The two targets are COMPLEMENTARY, not a preference and a spare — measured 2026-09-24:
     * full mode has `window.dashieTimerCommand` and NO `#dashie-overlay`; kiosk has the iframe and
     * `dashieTimerCommand` reads 0 in both bundles. The first cut of this file delivered only to
     * the iframe, so brain-started timers would have stopped working in full mode.
     */
    @Test
    fun `delivery tries the bridge before the iframe`() {
        val js = TimerOverlayCommand.deliveryScript(
            TimerOverlayCommand.buildPayload("create", mapOf("durationSeconds" to 120))!!)
        val bridge = js.indexOf("window.dashieTimerCommand")
        val iframe = js.indexOf("dashie-overlay")
        assertTrue("the bridge limb is missing", bridge >= 0)
        assertTrue("the iframe limb is missing", iframe >= 0)
        assertTrue("the iframe must not be tried first — full mode has no such element", bridge < iframe)
    }

    /** Every branch reports which one ran, so the Kotlin log can state what the page did. */
    @Test
    fun `delivery reports its outcome, including having nowhere to deliver`() {
        val js = TimerOverlayCommand.deliveryScript(
            TimerOverlayCommand.buildPayload("create", mapOf("durationSeconds" to 60))!!)
        assertTrue(js.contains("return 'bridge';"))
        assertTrue(js.contains("return 'iframe';"))
        assertTrue("a no-target run must be distinguishable from a delivery", js.contains("return 'none';"))
    }

    /** The bridge takes (command, data) — the envelope fields would be noise in `data`. */
    @Test
    fun `the envelope is stripped before the bridge call`() {
        val js = TimerOverlayCommand.deliveryScript(
            TimerOverlayCommand.buildPayload("create", mapOf("durationSeconds" to 60))!!)
        assertTrue(js.contains("delete p.source; delete p.type; delete p.command;"))
        assertTrue(js.contains("window.dashieTimerCommand(msg.command, p)"))
    }
}
