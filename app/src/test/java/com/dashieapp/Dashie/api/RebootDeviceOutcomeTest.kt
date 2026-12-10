package com.dashieapp.Dashie.api

import com.dashieapp.Dashie.api.handlers.ScreenNavApiHandler
import fi.iki.elonen.NanoHTTPD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * GitHub issue **#6** (stranger-filed off the Reddit post, 2026-09-06):
 * `?cmd=rebootDevice` answered `{"status":"OK"}` on every device, including ones that cannot
 * reboot at all.
 *
 * ## Why it could never have answered anything else
 *
 * `MainLifecycleHandler.performRebootDevice()` posts its work to the UI thread, so this handler's
 * `try/catch` had already returned by the time anything was attempted — and the `SecurityException`
 * was caught down there and turned into a **Toast**. A Toast is not an answer to an HTTP request:
 * nobody is looking at the tablet.
 *
 * ⚠️ **This is not an API edge case.** The Dashie HA integration exposes a **Reboot Device button**
 * (`dashie-ha-integration button.py:135`), so the false OK reached every HACS user with that button
 * on a dashboard — they pressed it, Home Assistant said it worked, and the device sat there.
 *
 * ## What is asserted
 *
 * The handler's contract, at the seam where the lie was told: **a reason means an error response.**
 * The legs drive the production `handleRebootDevice()` with a fake callbacks object, because the
 * property is about what the HTTP layer does with the outcome — the reboot itself needs a device
 * and is covered by rule 3, not here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])   // for a real org.json — the response builders use JSONObject
class RebootDeviceOutcomeTest {

    /**
     * `DashieApiCallbacks` has 117 members, so the fake is a [java.lang.reflect.Proxy] over the
     * REAL interface rather than a hand-written stub: the handler under test is the production
     * one, only `onRebootDevice` is answered, and any other call fails loudly instead of
     * silently returning a default. A hand-rolled fake of 117 methods would also rot the first
     * time someone adds a callback.
     */
    private class FakeCallbacks(private val outcome: () -> String?) {
        var called = 0
        val proxy: DashieApiCallbacks = java.lang.reflect.Proxy.newProxyInstance(
            DashieApiCallbacks::class.java.classLoader,
            arrayOf(DashieApiCallbacks::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "onRebootDevice" -> { called++; outcome() }
                else -> throw AssertionError(
                    "handleRebootDevice must not touch any other callback — it called ${method.name}"
                )
            }
        } as DashieApiCallbacks
    }

    private fun body(r: NanoHTTPD.Response): String =
        r.data.readBytes().toString(Charsets.UTF_8)

    @Test fun `a reason produces an ERROR response, not OK`() {
        val cb = FakeCallbacks { "requires device owner setup or root" }
        val res = ScreenNavApiHandler(cb.proxy).handleRebootDevice()
        val text = body(res)

        assertEquals("the callback must actually be consulted", 1, cb.called)
        assertTrue(
            "THE DEFECT. A device that cannot reboot answered OK, so Home Assistant's Reboot " +
                "Device button reported success while nothing happened. Got: $text",
            !text.contains("\"status\":\"OK\"", ignoreCase = true)
        )
        assertTrue("and the response must carry the REASON, or the user learns nothing: $text",
            text.contains("requires device owner setup or root"))
    }

    @Test fun `an unwired chain is a failure, not a success`() {
        // The second half of #6: every hop was `?.invoke()` returning Unit, so a callback that was
        // never registered was indistinguishable from a reboot that worked.
        val cb = FakeCallbacks { "reboot is not wired on this device" }
        val text = body(ScreenNavApiHandler(cb.proxy).handleRebootDevice())

        assertTrue("an unwired reboot must not read as OK: $text",
            !text.contains("\"status\":\"OK\"", ignoreCase = true))
    }

    @Test fun `a reboot that WAS initiated still answers OK`() {
        // The negative control, and it is not a formality: the easy over-correction is to report
        // failure whenever the process is still alive a moment later — but a real reboot takes
        // time to land, and answering "failed" to a working device would be the same bug mirrored.
        val cb = FakeCallbacks { null }
        val text = body(ScreenNavApiHandler(cb.proxy).handleRebootDevice())

        assertTrue("null means initiated — this must stay a success: $text",
            text.contains("\"status\":\"OK\"", ignoreCase = true) ||
                text.contains("Rebooting device"))
    }
}
