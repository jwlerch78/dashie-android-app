package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Base64
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.security.spec.X509EncodedKeySpec

/**
 * The signed bytes of a login request (plan P3) and how each platform's device key signs them.
 *
 * 🔴 CROSS-PLATFORM CONTRACT (iOS signs the same bytes): UTF-8 of
 *   `dashie-home-v1\nPOST <route>\n<device_id>\n<nonce>\n<ts>`   (ts = epoch milliseconds, decimal, no padding)
 *   `<route>` is `/logins` or `/feeds` (HC + U 10-15). The route is SIGNED, so a signature made for one route cannot be
 *   presented at the other: the holder builds the message from the route it is SERVING, never from the request.
 * - `RSA_OAEP_2048` (Android, Keystore): RSASSA-PSS, SHA-256, MGF1-SHA-256, salt 32. The Keystore's PSS uses the
 *   content digest for MGF1, so this is the only parameter set an Android requester can produce.
 * - `P256_ECDH_ECDSA` (iOS, P-256): ECDSA SHA-256, signature DER-encoded (CryptoKit `derRepresentation`, NOT `rawRepresentation`).
 * Public keys are base64 SubjectPublicKeyInfo, the `household_device_keys.public_key` format.
 */
object RequestSignature {
    const val DOMAIN = "dashie-home-v1"
    const val LOGINS = "/logins"
    const val FEEDS = "/feeds"
    const val CAMERA_LOGIN = "/camera-login"
    const val TPLINK_KEYS = "/tplink-keys"
    val ROUTES = setOf(LOGINS, FEEDS)

    /**
     * `POST /camera-login` (camera plan B1, HC 10-24, O ruling 4; vectors camera-login-vectors.json): [message]'s five lines
     * plus `sha256hex(UTF-8 of the sealed string AS RECEIVED)`. The body is signed because it carries a login: the tablet's
     * key is public, so without line 6 a LAN attacker could seal their own login under a captured signature. Deliberately
     * NOT in [ROUTES], so a camera login can never be checked against the bodiless shape. Null when a field can't be a line.
     */
    fun cameraLogin(deviceId: String, nonce: String, ts: Long, sealed: String): ByteArray? =
        listOf(DOMAIN, "POST $CAMERA_LOGIN", deviceId, nonce, ts.toString(), com.dashieapp.Dashie.halite.smarthome.relay.RelaySignature.sha256Hex(sealed))
            .takeIf { f -> sealed.isNotEmpty() && f.none { it.isEmpty() || it.contains('\n') || it.contains('\r') } }
            ?.joinToString("\n")?.toByteArray(Charsets.UTF_8)

    /**
     * `POST /tplink-keys` (tablet TP-Link control, HC 10-26): [cameraLogin]'s shape with its OWN route line, so a camera-login
     * signature over the same fields never verifies here (tplink-keys-vectors.json `must_fail.camera_login_signature`).
     * NOT in [ROUTES]. Null when a field can't be a line.
     */
    fun tplinkKeys(deviceId: String, nonce: String, ts: Long, sealed: String): ByteArray? =
        listOf(DOMAIN, "POST $TPLINK_KEYS", deviceId, nonce, ts.toString(), com.dashieapp.Dashie.halite.smarthome.relay.RelaySignature.sha256Hex(sealed))
            .takeIf { f -> sealed.isNotEmpty() && f.none { it.isEmpty() || it.contains('\n') || it.contains('\r') } }
            ?.joinToString("\n")?.toByteArray(Charsets.UTF_8)

    /** No default for [route]: a caller that forgot it must not silently sign or check another route's bytes. */
    fun message(route: String, deviceId: String, nonce: String, ts: Long): ByteArray {
        require(route in ROUTES) { "unknown route" }
        return "$DOMAIN\nPOST $route\n$deviceId\n$nonce\n$ts".toByteArray(Charsets.UTF_8)
    }

    /** True only when [sigB64] is [alg]'s signature over [message] by [publicKeyB64]. Any decode failure is false. */
    fun verify(alg: String, publicKeyB64: String, message: ByteArray, sigB64: String): Boolean = try {
        val sig = Base64.decode(sigB64, Base64.NO_WRAP)
        val spki = X509EncodedKeySpec(Base64.decode(publicKeyB64, Base64.NO_WRAP))
        when (alg) {
            "RSA_OAEP_2048" -> pss().run { initVerify(KeyFactory.getInstance("RSA").generatePublic(spki)); update(message); verify(sig) }
            "P256_ECDH_ECDSA" -> Signature.getInstance("SHA256withECDSA").run {
                initVerify(KeyFactory.getInstance("EC").generatePublic(spki)); update(message); verify(sig)
            }
            else -> false
        }
    } catch (e: Exception) {
        false
    }

    /** Signs with this device's key ([alg] `RSA_OAEP_2048`); the requester half (LoginShareClient). */
    fun signRsa(key: PrivateKey, message: ByteArray): String =
        Base64.encodeToString(pss().run { initSign(key); update(message); sign() }, Base64.NO_WRAP)

    /**
     * Android names it `SHA256withRSA/PSS` (Conscrypt); a plain JVM names it `RSASSA-PSS` and needs the parameters set.
     * 🔴 The salt here is DECORATIVE ON A DEVICE (measured 10-15, Fire, KeystorePssProbeTest): Conscrypt IGNORES a
     * PSSParameterSpec salt both ways and is fixed at 32, so row 210's salt 32 holds because Conscrypt hardcodes it, not
     * because this line asks. Changing the 32 below changes only the JVM (Robolectric) path. The salt is pinned by the
     * VECTORS (ShareRequestVectorsTest, RelaySignatureVectorsTest) and the device probe, never by this object; if a future
     * Android honours the spec, a changed value here would silently diverge from iOS (which signs salt 32).
     */
    private fun pss(): Signature = try {
        Signature.getInstance("SHA256withRSA/PSS")
    } catch (e: Exception) {
        Signature.getInstance("RSASSA-PSS").apply {
            setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1))
        }
    }
}
