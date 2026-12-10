package com.dashieapp.Dashie.halite.smarthome.keys

import android.util.Base64
import org.json.JSONObject
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Seals a login to ONE recipient's public key (plan P2, O ⑥): a fresh AES-256-GCM data key encrypts the secret, and
 * the data key is RSA-OAEP-wrapped to the recipient. [aad] binds the blob to its slot (the credential ref), so a
 * sealed blob moved to another ref does not open.
 *
 * Blob (JSON, versioned): `{"v":1,"alg":"RSA_OAEP_SHA256_MGF1SHA1+A256GCM","k":…,"iv":…,"ct":…}`, base64 fields.
 * Pure apart from the keys handed in, so JVM tests use a software RSA pair; the Keystore path is device-proven.
 */
object CredentialSealer {
    const val VERSION = 1
    const val ALG = "RSA_OAEP_SHA256_MGF1SHA1+A256GCM"
    const val TRANSFORM = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
    private val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
    private const val GCM_TAG_BITS = 128
    private val rng = SecureRandom()
    private fun enc(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun dec(s: String) = Base64.decode(s, Base64.NO_WRAP)

    fun seal(secret: ByteArray, recipient: PublicKey, aad: ByteArray): String {
        val dataKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val ct = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, dataKey, GCMParameterSpec(GCM_TAG_BITS, iv)); updateAAD(aad); doFinal(secret)
        }
        val wrapped = Cipher.getInstance(TRANSFORM).run { init(Cipher.ENCRYPT_MODE, recipient, OAEP); doFinal(dataKey.encoded) }
        return JSONObject().put("v", VERSION).put("alg", ALG)
            .put("k", enc(wrapped)).put("iv", enc(iv)).put("ct", enc(ct))
            .toString()
    }

    /** @throws Exception on any failure: wrong key, tampered blob or tag, wrong [aad], unknown version. Never returns partial data. */
    fun unseal(blob: String, key: PrivateKey, aad: ByteArray): ByteArray {
        val o = JSONObject(blob)
        require(o.getInt("v") == VERSION && o.getString("alg") == ALG) { "unsupported sealed blob v=${o.opt("v")} alg=${o.opt("alg")}" }
        val dataKey = Cipher.getInstance(TRANSFORM).run { init(Cipher.DECRYPT_MODE, key, OAEP); doFinal(dec(o.getString("k"))) }
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(dataKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, dec(o.getString("iv"))))
            updateAAD(aad); doFinal(dec(o.getString("ct")))
        }
    }
}
