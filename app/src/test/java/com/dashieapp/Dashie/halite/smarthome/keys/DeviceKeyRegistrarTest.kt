package com.dashieapp.Dashie.halite.smarthome.keys

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.security.KeyPairGenerator

/** Smart Home P2 registrar: registers once per sign-in, fails closed, and every refusal is loud. The server is stubbed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceKeyRegistrarTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val calls = mutableListOf<Pair<String, JSONObject>>()
    private val original = DeviceKeyRegistrar.call

    @Before fun up() {
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        ShadowLog.clear(); calls.clear()
    }
    @After fun down() { DeviceKeyRegistrar.call = original }

    private fun server(respond: (String) -> JSONObject?) {
        DeviceKeyRegistrar.call = { _, op, data, _ -> calls += op to data; respond(op) }
    }

    @Test fun registers_the_public_key_once_then_uses_the_marker() {
        server { JSONObject().put("success", true) }
        assertTrue(DeviceKeyRegistrar.ensureRegistered(ctx) { kp })
        assertTrue(DeviceKeyRegistrar.ensureRegistered(ctx) { kp })
        assertEquals("one server call", 1, calls.size)
        val (op, data) = calls.single()
        assertEquals("register_device_key", op)
        assertEquals("RSA_OAEP_2048", data.getString("alg"))
        assertEquals(android.util.Base64.encodeToString(kp.public.encoded, android.util.Base64.NO_WRAP), data.getString("public_key"))
        assertFalse("never the private key", data.toString().contains(android.util.Base64.encodeToString(kp.private.encoded, android.util.Base64.NO_WRAP)))
    }

    @Test fun a_server_refusal_is_loud_and_leaves_it_unregistered() {
        server { throw IllegalStateException("register_device_key HTTP 409: device registered to another account") }
        assertFalse(DeviceKeyRegistrar.ensureRegistered(ctx) { kp })
        assertTrue(ShadowLog.getLogs().any { it.msg.startsWith("DROP: SMARTHOME_KEY_REGISTER refused") })
        server { JSONObject().put("success", true) }
        assertTrue(DeviceKeyRegistrar.ensureRegistered(ctx) { kp })
        assertEquals("no marker was written on the refusal, so it called the server again", 2, calls.size)
    }

    @Test fun no_key_means_no_call() {
        server { JSONObject().put("success", true) }
        assertFalse(DeviceKeyRegistrar.ensureRegistered(ctx) { null })
        assertTrue(calls.isEmpty())
    }

    @Test fun no_account_means_not_registered_and_no_marker() {
        server { null }
        assertFalse(DeviceKeyRegistrar.ensureRegistered(ctx) { kp })
        server { JSONObject().put("success", true) }
        assertTrue(DeviceKeyRegistrar.ensureRegistered(ctx) { kp })
        assertEquals(2, calls.size)
    }

    @Test fun sign_out_clears_the_marker_so_the_next_sign_in_registers_again() {
        server { JSONObject().put("success", true) }
        DeviceKeyRegistrar.ensureRegistered(ctx) { kp }
        com.dashieapp.Dashie.halite.preferences.scope.SignOutSweeper.sweep(ctx, "test")
        DeviceKeyRegistrar.ensureRegistered(ctx) { kp }
        assertEquals(2, calls.count { it.first == "register_device_key" })
    }
}
