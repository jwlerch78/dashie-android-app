package com.dashieapp.Dashie.halite.smarthome.keys

import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dashieapp.Dashie.halite.smarthome.relay.RelaySignature
import com.dashieapp.Dashie.halite.smarthome.share.RequestSignature
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigInteger
import java.security.KeyPair
import java.security.MessageDigest
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec

/**
 * ON-DEVICE: does the AndroidKeyStore's RSA-PSS use the row-210 parameters (MGF1-SHA-256, salt 32)? Relay structure §3's
 * owed device leg (O 10-15): every RSA-PSS check before this ran in Robolectric with a software key, so it was REASONED.
 * Must pass before the tablet signs relay answers.
 *
 * The key is built from [DeviceKeyPair.spec], the SHIPPED parameters, under a THROWAWAY alias: the real smart-home key
 * ([DeviceKeyPair.ALIAS]) is never touched. The alias is deleted after the test and its absence asserted and logged
 * (a Keystore entry is device state and outlives the test APK).
 * 🔴 MEASURED 10-15 on the Fire GN43T4035025014Q: Conscrypt's `SHA256withRSA/PSS` IGNORES a PSSParameterSpec salt, both
 * signing (an asked-for 20 comes out as 32) and verifying (asking for 20 still accepts a salt-32 signature). It is FIXED
 * at 32, not lenient: a genuine salt-20 signature is REJECTED. So the controls are signed BY HAND (EMSA-PSS + raw RSA)
 * and the Keystore's salt is DECODED, not inferred from verify(): a salt-20 control must decode as 20 and be rejected,
 * a salt-32 one must decode as 32, so a decoder that always said 32 (or a verifier that took anything) fails here. An offline Python decode
 * of the exported Keystore signature agreed (salt 32, MGF1-SHA-256; MGF1-SHA-1 did not decode).
 * Marker: `SMARTHOME_PSS_PROBE …` (logcat tag SmartHomeKeys).
 */
@RunWith(AndroidJUnit4::class)
class KeystorePssProbeTest {
    private val alias = "hc_pss_probe_v1"
    private val msg = RelaySignature.answer("probe-tablet", "probe-nonce-0123456789", 1_800_000_000_420L,
        "v=0\r\na=fingerprint:sha-256 AB\r\n", "v=0\r\na=fingerprint:sha-256 EF\r\n", "cam:probe")!!

    private fun b64(k: PublicKey) = Base64.encodeToString(k.encoded, Base64.NO_WRAP)
    private fun pss(salt: Int) = Signature.getInstance("SHA256withRSA/PSS").apply {
        setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, salt, 1))
    }
    private fun verifyWith(salt: Int, pub: PublicKey, sig: ByteArray) =
        runCatching { pss(salt).run { initVerify(pub); update(msg); verify(sig) } }.getOrDefault(false)
    private fun softSign(key: PrivateKey, salt: Int) = pss(salt).run { initSign(key); update(msg); sign() }

    @Test fun the_keystore_signs_pss_with_mgf1_sha256_and_salt_32() {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse("throwaway alias must not exist before the probe", ks.containsAlias(alias))
        val kp = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").apply { initialize(DeviceKeyPair.spec(alias)) }.generateKeyPair()
        val sigB64 = RequestSignature.signRsa(kp.private, msg)   // the tablet's real signing path
        val sig = Base64.decode(sigB64, Base64.NO_WRAP)

        val byVerifier = RequestSignature.verify(DeviceKeyPair.ALG, b64(kp.public), msg, sigB64)
        val explicit32 = verifyWith(32, kp.public, sig)
        val explicit20 = verifyWith(20, kp.public, sig)

        // The salt is DECODED (raw RSA + EMSA-PSS, RFC 8017 §9.1.2), because on a Fire Conscrypt's PSS VERIFY accepts any
        // salt even with an explicit PSSParameterSpec (measured 10-15: salt 20 passed both ways), so verify() cannot answer.
        val soft: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val keystoreSalt = pssSaltLength(kp.public as RSAPublicKey, sig)
        // Controls are signed BY HAND (EMSA-PSS + raw RSA): measured 10-15, Conscrypt IGNORES a PSSParameterSpec salt when
        // SIGNING too (an asked-for salt 20 came out as 32), so a framework "salt-20 signature" is not one.
        val raw20 = rawPssSign(soft.private as RSAPrivateKey, 20)
        val soft20 = pssSaltLength(soft.public as RSAPublicKey, raw20)
        val soft32 = pssSaltLength(soft.public as RSAPublicKey, rawPssSign(soft.private as RSAPrivateKey, 32))
        val conscryptSigns32 = pssSaltLength(soft.public as RSAPublicKey, softSign(soft.private, 20))
        val lenient = RequestSignature.verify(DeviceKeyPair.ALG, b64(soft.public), msg, Base64.encodeToString(raw20, Base64.NO_WRAP))

        Log.i(TAG, "SMARTHOME_PSS_PROBE keystore_verifies=$byVerifier keystore_salt=$keystoreSalt mgf1=sha256 " +
            "control_raw20_decodes=$soft20 control_raw32_decodes=$soft32 conscrypt_signs_asked20_as=$conscryptSigns32 " +
            "verifier_accepts_true_salt20=$lenient explicit_salt20_accepts_salt32_sig=$explicit20")
        assertEquals("control: the decoder sees a software salt-20 signature as 20", 20, soft20)
        assertEquals("control: the decoder sees a software salt-32 signature as 32", 32, soft32)
        assertFalse("control (O): RequestSignature.verify REJECTS a genuine salt-20 signature", lenient)
        assertTrue("RequestSignature.verify accepts the Keystore signature", byVerifier && explicit32)
        assertEquals("the Keystore signs PSS with MGF1-SHA-256 and salt 32 (row 210)", 32, keystoreSalt)
    }

    /** EMSA-PSS encode with SHA-256 / MGF1-SHA-256 and [saltLen], then the raw RSA private operation (RFC 8017 §9.1.1). */
    private fun rawPssSign(priv: RSAPrivateKey, saltLen: Int): ByteArray {
        val bits = priv.modulus.bitLength(); val k = (bits + 7) / 8
        val salt = ByteArray(saltLen).also { java.security.SecureRandom().nextBytes(it) }
        val mHash = MessageDigest.getInstance("SHA-256").digest(msg)
        val h = MessageDigest.getInstance("SHA-256").digest(ByteArray(8) + mHash + salt)
        val db = ByteArray(k - 33 - saltLen - 1) + byteArrayOf(1) + salt
        val mask = mgf1(h, db.size)
        for (i in db.indices) db[i] = (db[i].toInt() xor mask[i].toInt()).toByte()
        db[0] = (db[0].toInt() and (0xff ushr (8 * k - (bits - 1)))).toByte()
        val s = BigInteger(1, db + h + byteArrayOf(0xbc.toByte())).modPow(priv.privateExponent, priv.modulus).toByteArray()
        return ByteArray(k).also { System.arraycopy(s, maxOf(0, s.size - k), it, maxOf(0, k - s.size), minOf(k, s.size)) }
    }

    /** EMSA-PSS decode with SHA-256 / MGF1-SHA-256: the salt length, or null when the encoding or hash does not match. */
    private fun pssSaltLength(pub: RSAPublicKey, sig: ByteArray): Int? {
        val k = (pub.modulus.bitLength() + 7) / 8
        val m = BigInteger(1, sig).modPow(pub.publicExponent, pub.modulus).toByteArray()
        val em = ByteArray(k).also { System.arraycopy(m, maxOf(0, m.size - k), it, maxOf(0, k - m.size), minOf(k, m.size)) }
        if (em.last() != 0xbc.toByte()) return null
        val h = em.copyOfRange(k - 33, k - 1)
        val db = em.copyOfRange(0, k - 33)
        val mask = mgf1(h, db.size)
        for (i in db.indices) db[i] = (db[i].toInt() xor mask[i].toInt()).toByte()
        db[0] = (db[0].toInt() and (0xff ushr (8 * k - (pub.modulus.bitLength() - 1)))).toByte()
        val one = db.indexOfFirst { it.toInt() != 0 }
        if (one < 0 || db[one].toInt() != 1) return null
        val salt = db.copyOfRange(one + 1, db.size)
        val mHash = MessageDigest.getInstance("SHA-256").digest(msg)
        val hPrime = MessageDigest.getInstance("SHA-256").digest(ByteArray(8) + mHash + salt)
        return if (hPrime.contentEquals(h)) salt.size else null
    }

    private fun mgf1(seed: ByteArray, len: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var c = 0
        while (out.size() < len) {
            out.write(MessageDigest.getInstance("SHA-256").digest(seed + byteArrayOf((c ushr 24).toByte(), (c ushr 16).toByte(), (c ushr 8).toByte(), c.toByte())))
            c++
        }
        return out.toByteArray().copyOf(len)
    }

    /** Close-out read, run ALONE in a fresh process after the probe: the throwaway alias is absent (creates nothing). */
    @Test fun closeout_the_throwaway_alias_is_absent() {
        val gone = !KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias)
        Log.i(TAG, "SMARTHOME_PSS_PROBE closeout alias_absent=$gone")
        assertTrue(gone)
    }

    @After fun deleteTheThrowawayKey() {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        val gone = !KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias)
        val real = ks.containsAlias(DeviceKeyPair.ALIAS)
        Log.i(TAG, "SMARTHOME_PSS_PROBE cleanup alias_gone=$gone real_key_present=$real")
        assertTrue("throwaway alias deleted", gone)
    }

    private companion object { const val TAG = "SmartHomeKeys" }
}
