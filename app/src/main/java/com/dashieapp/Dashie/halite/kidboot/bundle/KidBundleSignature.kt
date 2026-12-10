package com.dashieapp.Dashie.halite.kidboot.bundle

import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Verifies a kid-bundle manifest envelope: `{"payload": base64(manifest JSON bytes), "signature": base64(DER)}`,
 * ECDSA P-256 / SHA-256 (plan §2). `java.security` has done this since long before minSdk 23; Ed25519 would need
 * API 33 or a library.
 *
 * 🔑 The public key is chosen by the device's OWN dashboard origin. An origin with no pinned key (prod today,
 * local, anything else) has no bundle at all: the layer takes the network path. The signed payload also names
 * its origin, so a manifest from another environment fails here even if someone serves it.
 *
 * The private key never enters either repo: it lives on the deploy machine (John, 2026-09-29).
 */
class KidBundleSignature(private val pinnedKeys: Map<String, String> = PINNED) {

    sealed class Verified {
        data class Ok(val manifest: KidBundleManifest) : Verified()
        data class Rejected(val reason: String) : Verified()
    }

    fun hasKeyFor(origin: String): Boolean = pinnedKeys.containsKey(origin)

    /** Signature, then the payload's validity, then its origin. Never throws. */
    fun verify(envelope: String, deviceOrigin: String): Verified {
        val spki = pinnedKeys[deviceOrigin] ?: return Verified.Rejected("no pinned key for $deviceOrigin")
        return try {
            val o = JSONObject(envelope)
            val payload = decode(o.getString("payload"))
            val sig = decode(o.getString("signature"))
            val v = Signature.getInstance("SHA256withECDSA")
            v.initVerify(publicKey(spki))
            v.update(payload)
            if (!v.verify(sig)) return Verified.Rejected("signature does not verify")
            when (val p = KidBundleManifest.parse(String(payload, Charsets.UTF_8))) {
                is KidBundleManifest.Parsed.Bad -> Verified.Rejected("manifest: ${p.reason}")
                is KidBundleManifest.Parsed.Ok ->
                    if (p.manifest.origin != deviceOrigin) Verified.Rejected("signed for ${p.manifest.origin}, device is $deviceOrigin")
                    else Verified.Ok(p.manifest)
            }
        } catch (e: Exception) {
            Verified.Rejected("unverifiable envelope: ${e.javaClass.simpleName} ${e.message}")
        }
    }

    private fun decode(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

    private fun publicKey(spkiBase64: String): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(spkiBase64)))

    companion object {
        /**
         * Origin → SPKI public key (base64). The private halves: `~/.dashie-kid-bundle-<env>.pem` on the deploy
         * machine, backed up in John's password manager. No prod key yet: the kid page is not on prod.
         */
        val PINNED: Map<String, String> = mapOf(
            "https://dev.dashieapp.com" to
                "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBCCeAkrZOLse7sF4cfCXErSm6NFp0Ri3HLOU/ameuT52hgn5R7cRxEJwmn/IETUaUXvhwayLtTcu47hMXICDHA==",
        )
    }
}
