package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Base64
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.keys.EcdhSealer
import java.security.KeyFactory
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec

/**
 * Seal bytes to a household device's REGISTERED key, picking the format by its `alg`: ONE place, shared by `/logins`
 * (LoginShareHandler) and the relay's sealed answer (RelayEnvelope), so the two can't drift on which format a key gets.
 * `RSA_OAEP_2048` → [CredentialSealer] (RSA-OAEP SHA-256/MGF1-SHA1 + A256GCM); `P256_ECDH_ECDSA` → [EcdhSealer].
 * An unknown alg throws: the caller fails closed and logs its own DROP.
 */
object SealTo {
    fun publicKey(k: HouseholdKeyList.Key): PublicKey = when (k.alg) {
        "P256_ECDH_ECDSA" -> EcdhSealer.publicKey(k.publicKey)
        "RSA_OAEP_2048" -> KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.decode(k.publicKey, Base64.NO_WRAP)))
        else -> throw IllegalArgumentException("alg ${k.alg}")
    }

    /** The sealed blob (a JSON string) for [k]; [recipient] is [publicKey] of [k], passed in so a loop parses it once. */
    fun seal(k: HouseholdKeyList.Key, recipient: PublicKey, secret: ByteArray, aad: ByteArray): String =
        if (k.alg == "P256_ECDH_ECDSA") EcdhSealer.seal(secret, recipient, aad) else CredentialSealer.seal(secret, recipient, aad)
}
