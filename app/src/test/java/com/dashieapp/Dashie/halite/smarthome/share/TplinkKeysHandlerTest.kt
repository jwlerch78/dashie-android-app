package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeyStore
import com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeys
import com.dashieapp.Dashie.halite.videofeed.LogSecretScan
import org.json.JSONObject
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
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator

/**
 * `/tplink-keys`: every refusal is OBSERVED as a refusal with nothing stored, beside a control that stores; the keys never
 * reach the log. Refusals first. Robolectric has no AndroidKeyStore: software RSA pairs stand in for the device keys.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TplinkKeysHandlerTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun rsa(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val tablet = rsa(); private val phone = rsa(); private val storeKey = rsa()
    private var storeKeyAvailable = true
    private val store = TplinkKeyStore(CredentialStore(ctx) { storeKey.takeIf { storeKeyAvailable } })
    private val peer = InetAddress.getByName("192.168.86.50")
    private val lan = listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.7"), 24))
    private val now = 1_800_000_000_000L
    private val keys = TplinkKeys.derive("owner@example.com", "Fixture-NOT-REAL-1")
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private var role: String? = "owner"; private var access = "auto"; private var reason: String? = null
    private val seen = mutableSetOf<String>()

    private fun handler() = TplinkKeysHandler(
        keys = { listOf(HouseholdKeyList.Key("phone-01", "Phone", b64(phone.public.encoded), "RSA_OAEP_2048", access, reason, role)) },
        firstUse = { seen.add(it) }, myKey = { tablet.private }, store = store, subnets = { lan }, now = { now })

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun plain(k: TplinkKeys = keys) = JSONObject().put("v", 1).put("klap1", k.klap1.hex()).put("klap2", k.klap2.hex()).toString()
    private fun seal(nonce: String, aad: String = "tplink-keys|$nonce", text: String = plain()) =
        CredentialSealer.seal(text.toByteArray(), tablet.public, aad.toByteArray())
    private fun body(nonce: String = "nonce-tplinkkeys-00001", sealed: String = seal(nonce), ts: Long = now,
                     signer: (String, String, Long, String) -> ByteArray? = RequestSignature::tplinkKeys): String {
        val sig = RequestSignature.signRsa(phone.private, signer("phone-01", nonce, ts, sealed)!!)
        return JSONObject().put("v", 1).put("device_id", "phone-01").put("nonce", nonce).put("ts", ts).put("sig", sig).put("sealed", sealed).toString()
    }
    private fun refused(r: LoginShareHandler.Response) = r.body.optString("refused")

    @Before fun clean() {
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit(); ShadowLog.clear()
    }

    // ---- refusals first ----

    @Test fun a_camera_login_signature_over_the_same_fields_is_refused_bad_signature() {   // O condition 6
        assertEquals("bad_signature", refused(handler().handle(peer, body(signer = RequestSignature::cameraLogin))))
        assertNull(store.get())
    }

    @Test fun a_blob_sealed_for_camera_login_does_not_open_here() {
        val nonce = "nonce-tplinkkeys-camaad"
        assertEquals("unseal_failed", refused(handler().handle(peer, body(nonce, seal(nonce, aad = "camera-login|$nonce")))))
        assertNull(store.get())
    }

    @Test fun kids_guests_and_an_old_server_are_not_managers() {
        for ((i, r) in listOf("child", "guest", null).withIndex()) {
            role = r
            assertEquals("role=$r", "not_manager", refused(handler().handle(peer, body("nonce-tplinkkeys-role-$i"))))
            assertNull(store.get())
        }
    }

    @Test fun a_kid_whose_toggle_is_off_is_refused_by_access() {
        role = "child"; access = "refuse"; reason = "kid_off"
        assertEquals("kid_off", refused(handler().handle(peer, body()))); assertNull(store.get())
    }

    @Test fun off_subnet_stale_replay_and_unknown_device_are_refused() {
        assertEquals("off_subnet", refused(handler().handle(InetAddress.getByName("10.0.0.9"), body("nonce-tplinkkeys-offnet"))))
        assertEquals("stale", refused(handler().handle(peer, body("nonce-tplinkkeys-stale1", ts = now - 10 * 60_000))))
        val once = body("nonce-tplinkkeys-replay")
        assertEquals(200, handler().handle(peer, once).status)
        clean()
        assertEquals("replay", refused(handler().handle(peer, once)))
        assertNull(store.get())
        val stranger = JSONObject(body("nonce-tplinkkeys-strngr")).put("device_id", "phone-99").toString()
        assertEquals("unknown_device", refused(handler().handle(peer, stranger)))
    }

    @Test fun a_tampered_blob_under_a_valid_signature_is_refused() {
        val nonce = "nonce-tplinkkeys-tamper"
        val signed = JSONObject(body(nonce))
        signed.put("sealed", seal(nonce, text = plain(TplinkKeys.derive("attacker@example.com", "x"))))   // opens, but unsigned
        assertEquals("bad_signature", refused(handler().handle(peer, signed.toString())))
        assertNull(store.get())
    }

    @Test fun malformed_keys_are_400_and_nothing_is_stored() {
        val nonce = "nonce-tplinkkeys-malfrm"
        val r = handler().handle(peer, body(nonce, seal(nonce, text = """{"v":1,"klap1":"abc","klap2":"def"}""")))
        assertEquals(400, r.status); assertNull(store.get())
    }

    @Test fun no_store_key_is_store_failed_not_a_silent_200() {
        storeKeyAvailable = false
        assertEquals("store_failed", refused(handler().handle(peer, body())))
    }

    // ---- what works ----

    @Test fun control_an_owner_phone_stores_the_keys_exactly_and_never_logs_them() {
        val r = handler().handle(peer, body())
        assertEquals(200, r.status); assertEquals("tplink:account", r.body.getString("stored"))
        val got = store.get()!!
        assertEquals(keys.klap1.hex(), got.klap1.hex()); assertEquals(keys.klap2.hex(), got.klap2.hex())
        assertTrue(ShadowLog.getLogs().any { "SMARTHOME_TPLINK_KEYS stored tplink:account" in it.msg })
        assertFalse("a TP-Link key reached the log", LogSecretScan.found(keys.klap1.hex()) || LogSecretScan.found(keys.klap2.hex()))
    }

    @Test fun a_parent_phone_stores_too() {
        role = "parent"
        assertEquals(200, handler().handle(peer, body()).status)
    }
}
