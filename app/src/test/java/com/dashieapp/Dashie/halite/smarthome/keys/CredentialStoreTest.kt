package com.dashieapp.Dashie.halite.smarthome.keys

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.preferences.scope.SignOutSweeper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.security.KeyPair
import java.security.KeyPairGenerator

/**
 * Smart Home P2: the sealer and the sealed credential store. Robolectric has no AndroidKeyStore, so a software RSA
 * pair stands in for the device key; the Keystore path is device-proven (structure §1).
 * The refusals are tested as REFUSALS (O 10-13: with every confirm step gone, the gates are the safety).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CredentialStoreTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val secret = "tapo-cam-passw0rd!".toByteArray()

    private fun rsa(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val mine = rsa()
    private val theirs = rsa()
    private fun raw() = ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE)

    @Before fun clean() { raw().edit().clear().commit(); ShadowLog.clear() }

    /** The plaintext scan: no stored string contains the secret, raw or base64-free. Shared by the control. */
    private fun storeHoldsPlaintext(): Boolean = raw().all.values.any { String(secret) in it.toString() }

    // ── sealer ──
    @Test fun seal_then_unseal_round_trips() {
        val blob = CredentialSealer.seal(secret, mine.public, "cam:1".toByteArray())
        assertArrayEquals(secret, CredentialSealer.unseal(blob, mine.private, "cam:1".toByteArray()))
    }

    @Test fun the_wrong_key_is_refused() {
        val blob = CredentialSealer.seal(secret, mine.public, "cam:1".toByteArray())
        assertTrue(runCatching { CredentialSealer.unseal(blob, theirs.private, "cam:1".toByteArray()) }.isFailure)
    }

    @Test fun a_tampered_blob_is_refused() {
        val blob = org.json.JSONObject(CredentialSealer.seal(secret, mine.public, "cam:1".toByteArray()))
        val ct = android.util.Base64.decode(blob.getString("ct"), android.util.Base64.NO_WRAP).also { it[0] = (it[0].toInt() xor 1).toByte() }
        blob.put("ct", android.util.Base64.encodeToString(ct, android.util.Base64.NO_WRAP))
        assertTrue(runCatching { CredentialSealer.unseal(blob.toString(), mine.private, "cam:1".toByteArray()) }.isFailure)
    }

    @Test fun a_blob_moved_to_another_ref_is_refused() {
        val blob = CredentialSealer.seal(secret, mine.public, "cam:1".toByteArray())
        assertTrue(runCatching { CredentialSealer.unseal(blob, mine.private, "cam:2".toByteArray()) }.isFailure)
    }

    // ── store ──
    @Test fun the_store_round_trips_and_never_holds_plaintext() {
        val store = CredentialStore(ctx) { mine }
        assertTrue(store.put("cam:front", "Tapo", "CAMERA", secret))
        assertFalse("the stored value contains the secret in the clear", storeHoldsPlaintext())
        assertArrayEquals(secret, store.get("cam:front"))
        assertEquals(listOf(CredentialStore.Meta("cam:front", "Tapo", "CAMERA", "account")), store.list().map { it.copy(updatedAt = null) })
        assertTrue("put stamps updated_at (the /feeds rev reads it)", (store.list().single().updatedAt ?: 0L) > 0L)
    }

    @Test fun CONTROL_the_plaintext_scan_catches_an_unsealed_write() {
        raw().edit().putString("cred:cam:front", """{"brand":"Tapo","secret":"${String(secret)}"}""").commit()
        assertTrue("the scan must be able to fail", storeHoldsPlaintext())
    }

    @Test fun no_device_key_stores_nothing() {
        val store = CredentialStore(ctx) { null }
        assertFalse(store.put("cam:front", "Tapo", "CAMERA", secret))
        assertTrue(raw().all.isEmpty())
        assertTrue(ShadowLog.getLogs().any { it.msg.startsWith("DROP: SMARTHOME_CRED_PUT no device key") })
    }

    @Test fun an_unopenable_login_reads_as_absent_loudly() {
        CredentialStore(ctx) { mine }.put("cam:front", "Tapo", "CAMERA", secret)
        assertNull(CredentialStore(ctx) { theirs }.get("cam:front"))
        assertTrue(ShadowLog.getLogs().any { it.msg.startsWith("DROP: SMARTHOME_CRED_UNSEAL failed ref=cam:front") })
    }

    @Test fun a_malformed_ref_is_refused() {
        assertFalse(CredentialStore(ctx) { mine }.put("../../etc", "Tapo", "CAMERA", secret))
        assertTrue(raw().all.isEmpty())
    }

    // ── sign-out (plan P2: clears the store; the house's Smart Home prefs stay) ──
    @Test fun sign_out_clears_the_logins_and_keeps_the_smart_home_switch() {
        CredentialStore(ctx) { mine }.put("cam:front", "Tapo", "CAMERA", secret)
        SmartHomePreferences(ctx).enabled = true
        SignOutSweeper.sweep(ctx, "test")
        assertTrue("logins cleared", raw().all.isEmpty())
        assertTrue("Smart Home switch kept", SmartHomePreferences(ctx).enabled)
    }
}
