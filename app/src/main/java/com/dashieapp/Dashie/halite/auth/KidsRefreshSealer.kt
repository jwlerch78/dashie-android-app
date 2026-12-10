package com.dashieapp.Dashie.halite.auth

import android.util.Base64
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals the Dashie Kids refresh credential under ONE AES-256-GCM key (U 11-09; the shape of
 * smarthome/keys/CredentialSealer, KS's ruling). [aad] binds the blob to its slot, so a blob copied to another slot
 * does not open. The IV comes from the cipher, not from us: an AndroidKeyStore key with randomized encryption refuses
 * a caller-chosen IV, and a software key used by the JVM tests accepts either.
 *
 * Blob (JSON, versioned): `{"v":1,"alg":"A256GCM","iv":…,"ct":…}`, base64 fields. Pure apart from the key handed in.
 */
object KidsRefreshSealer {
    const val VERSION = 1
    const val ALG = "A256GCM"
    private const val GCM_TAG_BITS = 128
    private fun enc(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun dec(s: String) = Base64.decode(s, Base64.NO_WRAP)

    fun seal(plain: ByteArray, key: SecretKey, aad: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key); updateAAD(aad) }
        val ct = cipher.doFinal(plain)
        return JSONObject().put("v", VERSION).put("alg", ALG).put("iv", enc(cipher.iv)).put("ct", enc(ct)).toString()
    }

    /** @throws Exception on any failure: wrong or invalidated key, tampered blob or tag, wrong [aad], unknown version. */
    fun unseal(blob: String, key: SecretKey, aad: ByteArray): ByteArray {
        val o = JSONObject(blob)
        require(o.getInt("v") == VERSION && o.getString("alg") == ALG) { "unsupported sealed blob v=${o.opt("v")} alg=${o.opt("alg")}" }
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, dec(o.getString("iv"))))
            updateAAD(aad); doFinal(dec(o.getString("ct")))
        }
    }
}
