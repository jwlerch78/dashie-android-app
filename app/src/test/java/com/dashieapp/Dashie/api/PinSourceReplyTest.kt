package com.dashieapp.Dashie.api

import com.dashieapp.Dashie.api.handlers.SettingsApiHandler
import fi.iki.elonen.NanoHTTPD
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * :2323 setPin/clearPin write the DEVICE PIN. On a signed-in tablet using the household PIN that is only the
 * fallback, so the reply must say so instead of a bare success (PIN unify A, O 2026-10-12).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PinSourceReplyTest {

    private fun callbacks(source: String): DashieApiCallbacks =
        java.lang.reflect.Proxy.newProxyInstance(
            DashieApiCallbacks::class.java.classLoader,
            arrayOf(DashieApiCallbacks::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "setPin" -> true
                "clearPin" -> Unit
                "hasPinSet" -> true
                "pinSource" -> source
                else -> throw AssertionError("unexpected callback ${method.name}")
            }
        } as DashieApiCallbacks

    private fun body(r: NanoHTTPD.Response) = r.data.readBytes().toString(Charsets.UTF_8)

    @Test fun `setPin on a household tablet says the device PIN is only the fallback`() {
        val text = body(SettingsApiHandler(callbacks("household")).handleSetPin(mapOf("pin" to "2468")))
        assertTrue(text, text.contains("household PIN"))
        assertTrue(text, text.contains("after sign-out"))
    }

    @Test fun `clearPin on a household tablet says the same`() {
        assertTrue(body(SettingsApiHandler(callbacks("household")).handleClearPin()).contains("household PIN"))
    }

    @Test fun `on a device-PIN tablet the reply is the plain success`() {
        val text = body(SettingsApiHandler(callbacks("device")).handleSetPin(mapOf("pin" to "2468")))
        assertTrue(text, text.contains("PIN set successfully"))
        assertFalse(text, text.contains("household"))
    }

    @Test fun `getPinStatus reports which PIN guards the lock`() {
        assertTrue(body(SettingsApiHandler(callbacks("household")).handleGetPinStatus()).contains("\"pinSource\":\"household\""))
    }
}
