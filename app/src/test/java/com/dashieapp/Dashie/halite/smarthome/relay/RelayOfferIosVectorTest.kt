package com.dashieapp.Dashie.halite.smarthome.relay

import android.util.Base64
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Outcome
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Reason
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec

/**
 * The tablet's parse + admission against an offer the iPHONE really sealed and signed (U 10-15, `RelayEnvelope.offer` in
 * Swift: SecKey `.rsaEncryptionRaw` + hand-built OAEP, P-256 ECDSA sig): dashieapp_staging
 * tools/smart-home-fixtures/relay-offer-ios-vectors.json, byte-identical here and sha-pinned (row 210). The other way round
 * from relay-answer-device-vectors.json. The whole inbound path runs, exactly as RelayService does: [RelayEnvelope.parse]
 * (open with the tablet's RSA key) → [RelayAdmission.admit] (signature over the bytes REBUILT from the received SDP).
 * Every refusal sits beside the passing control, so a parse or admit that took anything, or refused everything, reddens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RelayOfferIosVectorTest {
    private val sha = "638b19e3bd2d7e42be3f1a66d9f9edf01fe3d718e05a7001c08912f569ce9702"
    private fun res(n: String) = javaClass.classLoader!!.getResourceAsStream("smart-home/$n")!!.readBytes()
    private fun hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val bytes = res("relay-offer-ios-vectors.json")
    private val v = JSONObject(String(bytes))
    private val rsa = JSONObject(String(res("credential-seal-vectors.json"))).getJSONObject("rsa_phone_to_tablet")
    private val envelope = v.getJSONObject("offer_envelope").toString()
    private val tablet = v.getString("tablet_device_id")
    private fun priv(field: String): PrivateKey =
        KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(rsa.getString(field), Base64.NO_WRAP)))
    private val phone = HouseholdKeyList.Key(v.getString("phone_device_id"), null, v.getString("phone_public_spki"), v.getString("phone_alg"), "auto", null)
    private fun admission(keys: List<HouseholdKeyList.Key> = listOf(phone), cams: Set<String> = setOf(v.getString("camera_ref"))) =
        RelayAdmission({ keys }, { true }, { cams }, { v.getLong("ts") })
    private fun parsed() = (RelayEnvelope.parse(envelope, tablet, priv("recipient_private_pkcs8")) as RelayEnvelope.Inbound.Offer).offer

    @Test fun the_vectors_are_the_shipped_file_built_from_the_inputs_we_hold() {
        assertEquals("relay-offer-ios-vectors.json differs from dashieapp_staging's copy", sha, hex(bytes))
        val inputs = v.getJSONObject("inputs")
        for (n in listOf("credential-seal-vectors.json", "relay-signature-vectors.json")) assertEquals(n, inputs.getString(n), hex(res(n)))
    }

    @Test fun the_ios_offer_opens_parses_and_is_admitted() {
        val o = parsed()
        assertEquals(v.getString("phone_device_id"), o.deviceId)
        assertEquals(v.getLong("ts"), o.ts)
        assertEquals(v.getString("camera_ref"), o.cameraRef)
        assertEquals(v.getString("offer_sdp_utf8"), o.offerSdp)
        assertEquals(Outcome.Send(phone), admission().admit(o))
    }

    @Test fun refusals_beside_the_control() {
        assertTrue("the wrong tablet key cannot open it",
            RelayEnvelope.parse(envelope, tablet, priv("wrong_private_pkcs8")) is RelayEnvelope.Inbound.Bad)
        assertEquals("addressed to another tablet", RelayEnvelope.Inbound.NotForMe,
            RelayEnvelope.parse(envelope, "vector-tablet-02", priv("recipient_private_pkcs8")))
        val other = JSONObject(String(res("relay-signature-vectors.json"))).getJSONObject("offer").getJSONObject("p256_ecdsa")
        val impostor = phone.copy(publicKey = other.getString("public_spki"))
        assertEquals("another phone key under the same id", Outcome.Refuse(Reason.BAD_SIGNATURE), admission(keys = listOf(impostor)).admit(parsed()))
        assertEquals("a camera this tablet does not hold", Outcome.Refuse(Reason.UNKNOWN_CAMERA), admission(cams = setOf("cam:nursery")).admit(parsed()))
        assertEquals("a swapped SDP", Outcome.Refuse(Reason.BAD_SIGNATURE), admission().admit(parsed().copy(offerSdp = parsed().offerSdp + "a=x\r\n")))
    }
}
