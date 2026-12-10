package com.dashieapp.Dashie.halite.smarthome.keys

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey

/**
 * This tablet's Smart Home device key (plan P2, D4): one RSA-2048 pair in the AndroidKeyStore that never leaves the
 * hardware. The public half is registered in `household_device_keys` (alg `RSA_OAEP_2048`); the private half unseals
 * logins sent to this device and (P3) signs its requests.
 *
 * One key, two purposes (decrypt + sign), because the table holds ONE public key per device.
 * ⚠️ OAEP is SHA-256 with MGF1-SHA-1 ([CredentialSealer.TRANSFORM]): the Keystore accepts only MGF1-SHA-1 for OAEP
 * below API 34. A sender on another platform must seal with exactly those parameters.
 */
object DeviceKeyPair {
    private const val TAG = "SmartHomeKeys"
    private const val KEYSTORE = "AndroidKeyStore"
    const val ALIAS = "dashie_home_device_v1"
    const val ALG = "RSA_OAEP_2048"

    /** This device's key pair, created on first use. Null below API 23's Keystore features or on a Keystore failure (logged). */
    fun getOrCreate(): KeyPair? = try {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = ks.getKey(ALIAS, null) as? PrivateKey
        if (existing != null) {
            KeyPair(ks.getCertificate(ALIAS).publicKey, existing)
        } else {
            val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE)
            gen.initialize(spec(ALIAS))
            gen.generateKeyPair().also { Log.i(TAG, "SMARTHOME_KEY_CREATED alias=$ALIAS alg=$ALG sdk=${Build.VERSION.SDK_INT}") }
        }
    } catch (e: Exception) {
        // Fail closed: no key means no registration, and P3 sends nothing to this device.
        Log.w(TAG, "DROP: SMARTHOME_KEY unavailable: ${e.javaClass.simpleName}: ${e.message}")
        null
    }

    /**
     * The key's parameters, ONE definition: the real key and the Keystore PSS device probe (androidTest
     * KeystorePssProbeTest, under a throwaway alias) are built from this, so the probe measures the shipped spec, not a copy.
     */
    internal fun spec(alias: String): KeyGenParameterSpec =
        KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_DECRYPT or KeyProperties.PURPOSE_SIGN)
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PSS)
            .build()

    /** base64 SubjectPublicKeyInfo, the `public_key` column's format. */
    fun publicKeyBase64(kp: KeyPair): String = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
}
