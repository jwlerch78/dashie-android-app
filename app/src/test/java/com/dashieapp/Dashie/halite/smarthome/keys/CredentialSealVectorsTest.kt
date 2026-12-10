package com.dashieapp.Dashie.halite.smarthome.keys

import android.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
 * The tablet's sealers against an INDEPENDENT implementation (Python cryptography): dashieapp_staging
 * tools/smart-home-fixtures/credential-seal-vectors.json, byte-identical here and sha-pinned. Each blob must OPEN with
 * its recipient key and AAD, and must FAIL with the wrong key or the wrong AAD (negatives that would pass if unseal
 * accepted anything are paired with the open, which would fail if unseal rejected everything).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CredentialSealVectorsTest {
    private val sha = "53444331afd95e73dea1f415ccac66df68059cb97b8f748f6162f9f7fb13a892"
    private val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/credential-seal-vectors.json")!!.readBytes()
    private val v = JSONObject(String(bytes))
    private val pt = v.getString("plaintext_utf8").toByteArray()
    private val aad = v.getString("aad_utf8").toByteArray()
    private val wrongAad = v.getString("wrong_aad_utf8").toByteArray()
    private fun priv(alg: String, b64: String): PrivateKey = KeyFactory.getInstance(alg).generatePrivate(PKCS8EncodedKeySpec(Base64.decode(b64, Base64.NO_WRAP)))

    @Test fun the_vectors_are_the_shipped_file() {
        val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("credential-seal-vectors.json differs from dashieapp_staging's copy", sha, got)
    }

    @Test fun rsa_phone_to_tablet_opens_and_refuses() {
        val r = v.getJSONObject("rsa_phone_to_tablet"); val blob = r.getJSONObject("blob").toString()
        val key = priv("RSA", r.getString("recipient_private_pkcs8"))
        assertArrayEquals(pt, CredentialSealer.unseal(blob, key, aad))
        assertTrue("wrong key", runCatching { CredentialSealer.unseal(blob, priv("RSA", r.getString("wrong_private_pkcs8")), aad) }.isFailure)
        assertTrue("wrong aad", runCatching { CredentialSealer.unseal(blob, key, wrongAad) }.isFailure)
    }

    @Test fun p256_tablet_to_phone_opens_and_refuses() {
        val p = v.getJSONObject("p256_tablet_to_phone"); val blob = p.getJSONObject("blob").toString()
        val key = priv("EC", p.getString("recipient_private_pkcs8"))
        assertArrayEquals(pt, EcdhSealer.unseal(blob, key, aad))
        assertTrue("wrong key", runCatching { EcdhSealer.unseal(blob, priv("EC", p.getString("wrong_private_pkcs8")), aad) }.isFailure)
        assertTrue("wrong aad", runCatching { EcdhSealer.unseal(blob, key, wrongAad) }.isFailure)
    }

    @Test fun the_tablet_seals_to_a_phone_key_the_phone_can_open() {
        val p = v.getJSONObject("p256_tablet_to_phone")
        val blob = EcdhSealer.seal(pt, EcdhSealer.publicKey(p.getString("recipient_public_spki")), aad)
        assertArrayEquals(pt, EcdhSealer.unseal(blob, priv("EC", p.getString("recipient_private_pkcs8")), aad))
        assertEquals("P256_ECDH_HKDF_SHA256+A256GCM", JSONObject(blob).getString("alg"))
    }
}
