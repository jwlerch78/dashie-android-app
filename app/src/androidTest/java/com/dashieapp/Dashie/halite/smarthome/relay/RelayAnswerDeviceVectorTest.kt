package com.dashieapp.Dashie.halite.smarthome.relay

import android.os.Build
import android.os.Bundle
import android.security.keystore.KeyInfo
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dashieapp.Dashie.BuildConfig
import com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyPair
import com.dashieapp.Dashie.halite.smarthome.keys.EcdhSealer
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import com.dashieapp.Dashie.halite.smarthome.share.RequestSignature
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant

/**
 * DEVICE answer vectors for U's iPhone relay client (O's condition 2, 10-15): the phone's RSA-PSS verify of a tablet answer
 * must be pinned against a signature the REAL Android signer made, because Conscrypt ignores PSSParameterSpec's salt
 * (KeystorePssProbeTest, trap 260), so the Python vectors cannot settle it.
 *
 * Inputs come from `relay-signature-vectors.json` (sha 17d1407b) + `credential-seal-vectors.json` → `p256_tablet_to_phone`,
 * passed as `-e vec <base64 JSON>` (see tools/smart-home-fixtures/run-relay-answer-device-vectors.sh in staging). The
 * answer bytes are REBUILT through [RelaySignature.answer] and must equal the vector's `message_utf8` before anything is
 * signed, so the signature is over what RelayService builds, not over a pasted string. Then exactly RelayService's path:
 * [RequestSignature.signRsa] under a Keystore key from [DeviceKeyPair.spec] (THROWAWAY alias; the real key is never
 * touched), and [RelayEnvelope.answer] to the P-256 recipient (SealTo → EcdhSealer). Output: one instrumentation status
 * key `hc_vectors` (a JSON string). Run by hand in an O window, never in a suite: without `vec` it FAILS, loudly.
 */
@RunWith(AndroidJUnit4::class)
class RelayAnswerDeviceVectorTest {
    private val alias = "hc_relay_answer_vectors_v1"

    @Test fun device_signs_and_seals_the_vector_answer() {
        val arg = InstrumentationRegistry.getArguments().getString("vec")
        assertNotNull("pass -e vec <base64 JSON>; this test is run by hand", arg)
        val v = JSONObject(String(Base64.decode(arg, Base64.NO_WRAP), Charsets.UTF_8))
        val tablet = v.getString("tablet_device_id"); val nonce = v.getString("offer_nonce"); val ts = v.getLong("ts")
        val ref = v.getString("camera_ref"); val sdp = v.getString("answer_sdp_utf8"); val offerSdp = v.getString("offer_sdp_utf8")
        val otherRef = v.getString("another_camera_ref")

        // The bytes RelayService signs, rebuilt, and held to the vectors BEFORE signing.
        val bytes = RelaySignature.answer(tablet, nonce, ts, offerSdp, sdp, ref)!!
        val otherBytes = RelaySignature.answer(tablet, nonce, ts, offerSdp, sdp, otherRef)!!
        assertArrayEquals("RelaySignature.answer == answer.message_utf8", v.getString("message_utf8").toByteArray(Charsets.UTF_8), bytes)
        assertArrayEquals("RelaySignature.answer == another_camera.message_utf8", v.getString("another_camera_message_utf8").toByteArray(Charsets.UTF_8), otherBytes)

        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse("throwaway alias must not exist before the run", ks.containsAlias(alias))
        val kp = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").apply { initialize(DeviceKeyPair.spec(alias)) }.generateKeyPair()
        val spki = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
        val hw = runCatching {
            KeyFactory.getInstance(kp.private.algorithm, "AndroidKeyStore").getKeySpec(kp.private, KeyInfo::class.java).isInsideSecureHardware
        }.getOrNull()

        val sig = RequestSignature.signRsa(kp.private, bytes)              // RelayService:61
        val otherSig = RequestSignature.signRsa(kp.private, otherBytes)
        assertTrue("sig verifies over its own bytes", RequestSignature.verify(DeviceKeyPair.ALG, spki, bytes, sig))
        assertTrue("control sig verifies over its own bytes", RequestSignature.verify(DeviceKeyPair.ALG, spki, otherBytes, otherSig))
        assertFalse("sig must NOT verify over another camera's bytes", RequestSignature.verify(DeviceKeyPair.ALG, spki, otherBytes, sig))
        assertFalse("control sig must NOT verify over the answer bytes", RequestSignature.verify(DeviceKeyPair.ALG, spki, bytes, otherSig))

        // The real sealed answer (RelayService:62): SealTo → EcdhSealer, the real plaintext JSON and outer envelope.
        val phone = HouseholdKeyList.Key("vector-phone-01", null, v.getString("recipient_public_spki"), "P256_ECDH_ECDSA", "auto", null)
        val envelope = RelayEnvelope.answer(phone, nonce, tablet, ts, ref, sdp, sig)!!
        // Self-check with the vector's recipient key: it opens under the right aad, and NOT under a wrong one.
        val priv = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(v.getString("recipient_private_pkcs8"), Base64.NO_WRAP)))
        val blob = JSONObject(envelope).getJSONObject("sealed").toString()
        val plain = JSONObject(String(EcdhSealer.unseal(blob, priv, "relay-answer|$nonce".toByteArray()), Charsets.UTF_8))
        assertEquals(sig, plain.getString("sig"))
        assertEquals(ts, plain.getLong("ts"))
        assertTrue("wrong aad must not open", runCatching { EcdhSealer.unseal(blob, priv, "relay-answer|other".toByteArray()) }.isFailure)

        val out = JSONObject()
            .put("provenance", JSONObject().put("serial", runCatching { Build.getSerial() }.getOrDefault(Build.UNKNOWN))
                .put("manufacturer", Build.MANUFACTURER).put("model", Build.MODEL).put("android_release", Build.VERSION.RELEASE)
                .put("sdk_int", Build.VERSION.SDK_INT).put("build_fingerprint", Build.FINGERPRINT)
                .put("app_git_sha", BuildConfig.GIT_SHA).put("app_version_code", BuildConfig.VERSION_CODE)
                .put("key", "AndroidKeyStore, throwaway alias $alias, DeviceKeyPair.spec").put("inside_secure_hardware", hw ?: JSONObject.NULL)
                .put("utc", Instant.now().toString()))
            .put("public_spki", spki).put("answer_sig", sig).put("another_camera_sig", otherSig)
            .put("sealed_answer_envelope", JSONObject(envelope))
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("hc_vectors", out.toString()) })
        Log.i(TAG, "SMARTHOME_RELAY_VECTORS emitted chars=${out.toString().length} hw=$hw")
    }

    @After fun deleteTheThrowawayKey() {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        val gone = !KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias)
        Log.i(TAG, "SMARTHOME_RELAY_VECTORS cleanup alias_gone=$gone real_key_present=${ks.containsAlias(DeviceKeyPair.ALIAS)}")
        assertTrue("throwaway alias deleted", gone)
    }

    private companion object { const val TAG = "SmartHomeKeys" }
}
