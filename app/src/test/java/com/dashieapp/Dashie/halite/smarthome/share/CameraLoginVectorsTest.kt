package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Base64
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec

/**
 * `/camera-login` against an INDEPENDENT implementation (Python cryptography): dashieapp_staging
 * tools/smart-home-fixtures/camera-login-vectors.json, byte-identical here and sha-pinned (row 210). The bytes are rebuilt
 * HERE from the fields; each sig must verify, and each must_fail case must not (paired, so a verify that accepted or
 * refused everything reddens).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraLoginVectorsTest {
    private val sha = "99136c3093051834d333c6306b8f270b51ea40ef935fd908f2cdf659f9fd4fc5"
    private val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/camera-login-vectors.json")!!.readBytes()
    private val v = JSONObject(String(bytes))
    private val bad = v.getJSONObject("must_fail")
    private fun msg(sealed: String) = RequestSignature.cameraLogin(v.getString("device_id"), v.getString("nonce"), v.getLong("ts"), sealed)!!
    private fun priv(b64: String): PrivateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(b64, Base64.NO_WRAP)))
    private fun verifies(k: String, sig: String, m: ByteArray) = v.getJSONObject(k).let { RequestSignature.verify(it.getString("alg"), it.getString("public_spki"), m, sig) }

    @Test fun the_vectors_are_the_shipped_file() {
        assertEquals("camera-login-vectors.json differs from dashieapp_staging's copy", sha,
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
    }

    @Test fun the_signed_bytes_are_the_contract_string() {
        assertEquals(v.getString("message_utf8"), String(msg(v.getString("sealed")), Charsets.UTF_8))
        assertEquals(v.getString("route"), RequestSignature.CAMERA_LOGIN)
    }

    @Test fun both_algs_verify_and_refuse_a_tampered_or_reserialized_blob() {
        for (k in listOf("p256_ecdsa", "rsa_pss")) {
            val sig = v.getJSONObject(k).getString("sig")
            assertTrue("$k must verify", verifies(k, sig, msg(v.getString("sealed"))))
            assertFalse("$k must NOT verify over a tampered blob", verifies(k, sig, msg(bad.getJSONObject("tampered_blob").getString("sealed"))))
            assertFalse("$k must NOT verify over a re-serialized blob", verifies(k, sig, msg(bad.getJSONObject("reserialized_blob").getString("sealed"))))
        }
    }

    @Test fun a_logins_signature_is_refused_here_and_verifies_at_logins() {
        val s = bad.getJSONObject("logins_signature").getString("p256_ecdsa_sig")
        assertFalse(verifies("p256_ecdsa", s, msg(v.getString("sealed"))))
        assertTrue(verifies("p256_ecdsa", s, RequestSignature.message(RequestSignature.LOGINS, v.getString("device_id"), v.getString("nonce"), v.getLong("ts"))))
    }

    @Test fun the_tablet_opens_the_login_and_nothing_else_does() {
        val t = v.getJSONObject("tablet"); val aad = v.getString("aad_utf8").toByteArray()
        assertEquals(v.getString("plaintext_utf8"), String(CredentialSealer.unseal(v.getString("sealed"), priv(t.getString("private_pkcs8")), aad), Charsets.UTF_8))
        assertFalse(runCatching { CredentialSealer.unseal(v.getString("sealed"), priv(t.getString("other_tablet_private_pkcs8")), aad) }.isSuccess)
        assertFalse(runCatching { CredentialSealer.unseal(bad.getJSONObject("wrong_aad").getString("sealed"), priv(t.getString("private_pkcs8")), aad) }.isSuccess)
        // The tampered blob OPENS: only the signature stops it, which is why the body is signed.
        assertTrue(runCatching { CredentialSealer.unseal(bad.getJSONObject("tampered_blob").getString("sealed"), priv(t.getString("private_pkcs8")), aad) }.isSuccess)
    }

    /**
     * U's iOS-SEALED, iOS-SIGNED body (camera-login-ios-vectors.json, CameraLoginEnvelope.build, U 10-24) through the REAL
     * handler, byte for byte: Swift writes "/" as "\\/" inside `sealed`, and the hash must be over that string as received.
     */
    @Test fun the_iphones_own_body_is_stored_by_the_real_handler() {
        val iosBytes = javaClass.classLoader!!.getResourceAsStream("smart-home/camera-login-ios-vectors.json")!!.readBytes()
        assertEquals("camera-login-ios-vectors.json differs from dashieapp_staging's copy", "517d55ea6381f96b07af0eadcb9a385de7f7356151da8a8e1ee733e9652abb6e",
            MessageDigest.getInstance("SHA-256").digest(iosBytes).joinToString("") { "%02x".format(it) })
        val ios = JSONObject(String(iosBytes)); val body = ios.getString("request_body_utf8"); val req = JSONObject(body)
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.getSharedPreferences(CredentialStore.PREFS_NAME, android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val sk = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val store = CredentialStore(ctx) { sk }
        val h = CameraLoginHandler(
            keys = { listOf(HouseholdKeyList.Key(req.getString("device_id"), "iPhone", ios.getString("phone_public_spki"), ios.getString("phone_alg"), "auto", null, "owner")) },
            firstUse = { true }, myKey = { priv(v.getJSONObject("tablet").getString("private_pkcs8")) }, rules = { setOf("garage") }, pull = { false },
            store = store, lock = Any(), subnets = { listOf(SubnetCheck.Subnet(java.net.InetAddress.getByName("192.168.86.7"), 24)) }, now = { req.getLong("ts") })
        val r = h.handle(java.net.InetAddress.getByName("192.168.86.50"), body)
        assertEquals(r.body.toString(), 200, r.status)
        val want = ios.getJSONObject("expected_plaintext"); val got = JSONObject(String(store.get("cam:garage")!!))
        assertEquals(want.getString("user"), got.getString("user")); assertEquals(want.getString("pass"), got.getString("pass"))
    }
}
