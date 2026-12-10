package com.dashieapp.Dashie.halite.smarthome.share

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.tplink.TplinkKeyStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec

/**
 * `/tplink-keys` against INDEPENDENT bytes (Python `cryptography`, gen_tplink_keys_vectors.py), byte-identical here and
 * sha-pinned. Includes O condition 6: a camera-login signature over the SAME fields and blob is refused at this route.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TplinkKeysVectorsTest {
    private val sha = "f81ef8000b1088007bcd9eafca393c6cb10fc23226bc90a41ce216196c51db39"
    private val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/tplink-keys-vectors.json")!!.readBytes()
    private val v = JSONObject(String(bytes))
    private val bad = v.getJSONObject("must_fail")
    private fun msg(sealed: String) = RequestSignature.tplinkKeys(v.getString("device_id"), v.getString("nonce"), v.getLong("ts"), sealed)!!
    private fun priv(b64: String): PrivateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(b64, Base64.NO_WRAP)))
    private fun verifies(k: String, sig: String, m: ByteArray) = v.getJSONObject(k).let { RequestSignature.verify(it.getString("alg"), it.getString("public_spki"), m, sig) }

    @Test fun the_vectors_are_the_shipped_file() {
        assertEquals("tplink-keys-vectors.json differs from dashieapp_staging's copy", sha,
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
    }

    @Test fun the_signed_bytes_are_the_contract_string() {
        assertEquals(v.getString("message_utf8"), String(msg(v.getString("sealed")), Charsets.UTF_8))
        assertEquals(v.getString("route"), RequestSignature.TPLINK_KEYS)
    }

    @Test fun both_algs_verify_and_refuse_a_tampered_blob() {
        for (k in listOf("p256_ecdsa", "rsa_pss")) {
            val sig = v.getJSONObject(k).getString("sig")
            assertTrue("$k must verify", verifies(k, sig, msg(v.getString("sealed"))))
            assertFalse("$k must NOT verify over a tampered blob", verifies(k, sig, msg(bad.getJSONObject("tampered_blob").getString("sealed"))))
        }
    }

    @Test fun a_camera_login_signature_is_refused_here_and_verifies_at_camera_login() {
        val s = bad.getJSONObject("camera_login_signature").getString("p256_ecdsa_sig")
        assertFalse("O condition 6", verifies("p256_ecdsa", s, msg(v.getString("sealed"))))
        assertTrue("control", verifies("p256_ecdsa", s, RequestSignature.cameraLogin(v.getString("device_id"), v.getString("nonce"), v.getLong("ts"), v.getString("sealed"))!!))
    }

    @Test fun the_tablet_opens_the_keys_and_nothing_else_does() {
        val t = v.getJSONObject("tablet"); val aad = v.getString("aad_utf8").toByteArray()
        assertEquals(v.getString("plaintext_utf8"), String(CredentialSealer.unseal(v.getString("sealed"), priv(t.getString("private_pkcs8")), aad), Charsets.UTF_8))
        assertFalse(runCatching { CredentialSealer.unseal(v.getString("sealed"), priv(t.getString("other_tablet_private_pkcs8")), aad) }.isSuccess)
        assertFalse(runCatching { CredentialSealer.unseal(bad.getJSONObject("camera_login_aad").getString("sealed"), priv(t.getString("private_pkcs8")), aad) }.isSuccess)
        assertTrue("the tampered blob OPENS: only the signature stops it",
            runCatching { CredentialSealer.unseal(bad.getJSONObject("tampered_blob").getString("sealed"), priv(t.getString("private_pkcs8")), aad) }.isSuccess)
    }

    /** The generator's own request body through the REAL handler: stored, and the stored keys are the plaintext's. */
    @Test fun the_vectors_request_body_is_stored_by_the_real_handler() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val sk = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val store = TplinkKeyStore(CredentialStore(ctx) { sk })
        val p256 = v.getJSONObject("p256_ecdsa")
        val h = TplinkKeysHandler(
            keys = { listOf(HouseholdKeyList.Key(v.getString("device_id"), "iPhone", p256.getString("public_spki"), p256.getString("alg"), "auto", null, "parent")) },
            firstUse = { true }, myKey = { priv(v.getJSONObject("tablet").getString("private_pkcs8")) }, store = store,
            subnets = { listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.7"), 24)) }, now = { v.getLong("ts") })
        val r = h.handle(InetAddress.getByName("192.168.86.50"), v.getString("request_body"))
        assertEquals(r.body.toString(), 200, r.status)
        assertEquals(TplinkKeyStore.REF, r.body.getString("stored"))
        val want = JSONObject(v.getString("plaintext_utf8")); val got = store.get()!!
        assertEquals(want.getString("klap1"), got.klap1.joinToString("") { "%02x".format(it) })
        assertEquals(want.getString("klap2"), got.klap2.joinToString("") { "%02x".format(it) })
    }

    private val iosBytes = javaClass.classLoader!!.getResourceAsStream("smart-home/tplink-keys-ios-vectors.json")!!.readBytes()
    private val ios = JSONObject(String(iosBytes))
    private val iosBody = ios.getString("request_body_utf8")
    private val iosReq = JSONObject(iosBody)

    @Test fun the_ios_vectors_are_the_shipped_file() {
        assertEquals("tplink-keys-ios-vectors.json differs from dashieapp_staging's copy", "f49b73ad852dad2d342502988a521e99faa44f971a8df4ec5e61ae9a2679a382",
            MessageDigest.getInstance("SHA-256").digest(iosBytes).joinToString("") { "%02x".format(it) })
    }

    /** The iPhone's sig is over the /tplink-keys line; the SAME fields under the /camera-login line must not verify (control first). */
    @Test fun the_iphones_signature_binds_the_tplink_route() {
        val alg = ios.getString("phone_alg"); val spki = ios.getString("phone_public_spki"); val sig = iosReq.getString("sig")
        val f = listOf(iosReq.getString("device_id"), iosReq.getString("nonce"), iosReq.getString("sealed"))
        assertTrue("control", RequestSignature.verify(alg, spki, RequestSignature.tplinkKeys(f[0], f[1], iosReq.getLong("ts"), f[2])!!, sig))
        assertFalse("route line /camera-login", RequestSignature.verify(alg, spki, RequestSignature.cameraLogin(f[0], f[1], iosReq.getLong("ts"), f[2])!!, sig))
    }

    /** U's iOS-SEALED, iOS-SIGNED body (TplinkKeysEnvelope, U 11-11, 257417f0b) through the REAL handler, byte for byte. */
    @Test fun the_iphones_own_body_is_stored_by_the_real_handler() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val sk = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val store = TplinkKeyStore(CredentialStore(ctx) { sk })
        val phone = HouseholdKeyList.Key(iosReq.getString("device_id"), "iPhone", ios.getString("phone_public_spki"), ios.getString("phone_alg"), "auto", null, "owner")
        val tablet = { priv(v.getJSONObject("tablet").getString("private_pkcs8")) }
        val lan = { listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.7"), 24)) }
        val r = TplinkKeysHandler(keys = { listOf(phone) }, firstUse = { true }, myKey = tablet, store = store, subnets = lan, now = { iosReq.getLong("ts") })
            .handle(InetAddress.getByName("192.168.86.50"), iosBody)
        assertEquals(r.body.toString(), 200, r.status)
        assertEquals(TplinkKeyStore.REF, r.body.getString("stored"))
        val want = ios.getJSONObject("expected_plaintext"); val got = store.get()!!
        assertEquals(want.getString("klap1"), got.klap1.joinToString("") { "%02x".format(it) })
        assertEquals(want.getString("klap2"), got.klap2.joinToString("") { "%02x".format(it) })
    }

    /** The same iPhone body posted to /camera-login is refused on its signature and stores nothing. */
    @Test fun the_iphones_tplink_body_is_refused_at_camera_login() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val sk = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cs = CredentialStore(ctx) { sk }
        val phone = HouseholdKeyList.Key(iosReq.getString("device_id"), "iPhone", ios.getString("phone_public_spki"), ios.getString("phone_alg"), "auto", null, "owner")
        val r = CameraLoginHandler(keys = { listOf(phone) }, firstUse = { true }, myKey = { priv(v.getJSONObject("tablet").getString("private_pkcs8")) },
            rules = { setOf("garage") }, pull = { false }, store = cs, lock = Any(),
            subnets = { listOf(SubnetCheck.Subnet(InetAddress.getByName("192.168.86.7"), 24)) }, now = { iosReq.getLong("ts") })
            .handle(InetAddress.getByName("192.168.86.50"), iosBody)
        assertEquals(r.body.toString(), 403, r.status)
        assertEquals(ShareRequestVerifier.Reason.BAD_SIGNATURE.wire, r.body.getString("refused"))
        assertEquals(null, TplinkKeyStore(cs).get())
    }
}
