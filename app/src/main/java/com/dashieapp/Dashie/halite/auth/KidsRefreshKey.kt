package com.dashieapp.Dashie.halite.auth

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The Dashie Kids refresh credential's OWN AndroidKeyStore key (KS 11-09). Deliberately NOT smarthome's
 * DeviceKeyPair: that key is the Smart Home device identity registered in household_device_keys, and a Kids tablet
 * need not have Smart Home. Sharing it would couple sign-out, rotation and re-registration across two features.
 * AES-256-GCM, encrypt/decrypt only, never exported. Fails closed: any Keystore error returns null, which the store
 * reads as "no credential" (today's 72h behaviour).
 */
object KidsRefreshKey {
    private const val TAG = "KidsRefresh"
    private const val KEYSTORE = "AndroidKeyStore"
    const val ALIAS = "dashie_kids_refresh_v1"

    fun getOrCreate(): SecretKey? = try {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            .apply { init(spec(ALIAS)) }.generateKey()
            .also { Log.i(TAG, "REFRESHTOKEN: keystore key created alias=$ALIAS") }
    } catch (e: Exception) {
        Log.w(TAG, "DROP: REFRESHTOKEN keystore key unavailable (${e.javaClass.simpleName}) - 72h session only")
        null
    }

    /** An invalidated key cannot be repaired: delete it so the next sign-in creates a fresh one. */
    fun delete() {
        try { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(ALIAS) }
        catch (e: Exception) { Log.w(TAG, "DROP: REFRESHTOKEN keystore key delete failed (${e.javaClass.simpleName})") }
    }

    /** Defined once (the DeviceKeyPair.spec rule). */
    internal fun spec(alias: String): KeyGenParameterSpec =
        KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
}
