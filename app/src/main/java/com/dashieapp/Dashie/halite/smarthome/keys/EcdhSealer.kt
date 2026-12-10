package com.dashieapp.Dashie.halite.smarthome.keys

import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Seals a login TO a phone's P-256 key (plan P3; U's iPhone key is a Secure Enclave P-256, `P256_ECDH_ECDSA`).
 * Software ECDH with a fresh ephemeral P-256 key, so it needs no Keystore EC support (absent below API 31).
 *
 * key = HKDF-SHA256(ikm = ECDH(ephemeral, recipient), salt = 32 zero bytes, info = "dashie-home-v1", 32 bytes);
 * AES-256-GCM, 12-byte IV, 128-bit tag, AAD = the credential ref.
 * Blob: `{"v":1,"alg":"P256_ECDH_HKDF_SHA256+A256GCM","epk":SPKI-DER,"iv":…,"ct":…}`, base64. Pinned against an
 * independent Python implementation: tools/smart-home-fixtures/credential-seal-vectors.json.
 */
object EcdhSealer {
    const val VERSION = 1
    const val ALG = "P256_ECDH_HKDF_SHA256+A256GCM"
    private val INFO = "dashie-home-v1".toByteArray()
    private val rng = SecureRandom()
    private fun enc(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun dec(s: String) = Base64.decode(s, Base64.NO_WRAP)

    /** A recipient's public key from the `public_key` column (base64 SubjectPublicKeyInfo). */
    fun publicKey(spkiBase64: String): PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(dec(spkiBase64)))

    fun seal(secret: ByteArray, recipient: PublicKey, aad: ByteArray): String {
        val eph = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), rng) }.generateKeyPair()
        val key = derive(eph.private, recipient)
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val ct = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); updateAAD(aad); doFinal(secret)
        }
        return JSONObject().put("v", VERSION).put("alg", ALG).put("epk", enc(eph.public.encoded))
            .put("iv", enc(iv)).put("ct", enc(ct)).toString()
    }

    /** The phone's side, here for the vectors and the tests. @throws on a wrong key, a wrong AAD, or a tampered blob. */
    fun unseal(blob: String, key: PrivateKey, aad: ByteArray): ByteArray {
        val o = JSONObject(blob)
        require(o.getInt("v") == VERSION && o.getString("alg") == ALG) { "unsupported sealed blob v=${o.opt("v")} alg=${o.opt("alg")}" }
        val aes = derive(key, publicKey(o.getString("epk")))
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, dec(o.getString("iv"))))
            updateAAD(aad); doFinal(dec(o.getString("ct")))
        }
    }

    private fun derive(mine: PrivateKey, theirs: PublicKey): ByteArray {
        val shared = KeyAgreement.getInstance("ECDH").run { init(mine); doPhase(theirs, true); generateSecret() }
        val prk = hmac(ByteArray(32), shared)              // HKDF-Extract, salt = 32 zero bytes
        return hmac(prk, INFO + byteArrayOf(1)).copyOf(32) // HKDF-Expand, one block = 32 bytes
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }
}
