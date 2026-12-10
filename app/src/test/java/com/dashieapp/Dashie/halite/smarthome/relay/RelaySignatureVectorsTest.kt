package com.dashieapp.Dashie.halite.smarthome.relay

import com.dashieapp.Dashie.halite.smarthome.share.RequestSignature
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * `/relay` bytes against an INDEPENDENT implementation (Python cryptography): dashieapp_staging
 * tools/smart-home-fixtures/relay-signature-vectors.json, byte-identical here and sha-pinned (row 210). Every message is
 * REBUILT here from the fields and the SDPs (`message_utf8` is only the expected value). Each must-fail sits beside a
 * passing control, so a verify that accepted everything, or rejected everything, reddens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RelaySignatureVectorsTest {
    private val sha = "17d1407b4aa2bc29e57d112651ab79ddba64a4b62db1ddbeaa34dce27b3f127a"
    private val bytes = javaClass.classLoader!!.getResourceAsStream("smart-home/relay-signature-vectors.json")!!.readBytes()
    private val v = JSONObject(String(bytes))
    private val o = v.getJSONObject("offer")
    private val a = v.getJSONObject("answer")
    private fun offerMsg(sdp: String = o.getString("offer_sdp_utf8"), ref: String = o.getString("camera_ref")) =
        RelaySignature.offer(o.getString("device_id"), o.getString("nonce"), o.getLong("ts"), sdp, ref)!!
    private fun answerMsg(offerSdp: String = o.getString("offer_sdp_utf8"), ref: String = a.getString("camera_ref")) =
        RelaySignature.answer(a.getString("tablet_device_id"), a.getString("offer_nonce"), a.getLong("ts"), offerSdp,
            a.getString("answer_sdp_utf8"), ref)!!
    private fun ok(key: JSONObject, msg: ByteArray, sig: String = key.getString("sig")) =
        RequestSignature.verify(key.getString("alg"), key.getString("public_spki"), msg, sig)

    @Test fun the_vectors_are_the_shipped_file() {
        val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("relay-signature-vectors.json differs from dashieapp_staging's copy", sha, got)
    }

    @Test fun the_hashes_and_the_rebuilt_bytes_are_the_contract_strings() {
        assertEquals(o.getString("offer_sdp_sha256"), RelaySignature.sha256Hex(o.getString("offer_sdp_utf8")))
        assertTrue("the offer SDP keeps its CRLFs", o.getString("offer_sdp_utf8").contains("\r\n"))
        assertEquals(a.getString("answer_sdp_sha256"), RelaySignature.sha256Hex(a.getString("answer_sdp_utf8")))
        assertEquals(o.getString("message_utf8"), String(offerMsg()))
        assertEquals(a.getString("message_utf8"), String(answerMsg()))
        assertEquals(o.getJSONObject("another_camera").getString("message_utf8"),
            String(offerMsg(ref = o.getJSONObject("another_camera").getString("camera_ref"))))
    }

    @Test fun both_phone_keys_sign_the_offer_and_neither_survives_a_swapped_sdp_or_camera() {
        val swapped = offerMsg(sdp = o.getJSONObject("substituted").getString("offer_sdp_utf8"))
        val otherCam = offerMsg(ref = o.getJSONObject("another_camera").getString("camera_ref"))
        for (k in listOf("p256_ecdsa", "rsa_pss")) {
            val key = o.getJSONObject(k)
            assertTrue("$k control", ok(key, offerMsg()))
            assertFalse("$k over a substituted SDP", ok(key, swapped))
            assertFalse("$k for another camera", ok(key, otherCam))
        }
    }

    @Test fun a_feeds_signature_is_refused_at_relay() {
        val f = o.getJSONObject("feeds_signed")
        val p256 = o.getJSONObject("p256_ecdsa")
        val feedsMsg = RequestSignature.message(RequestSignature.FEEDS, o.getString("device_id"), o.getString("nonce"), o.getLong("ts"))
        assertTrue("control: it is a real /feeds signature", ok(p256, feedsMsg, f.getString("p256_ecdsa_sig")))
        assertFalse(ok(p256, offerMsg(), f.getString("p256_ecdsa_sig")))
    }

    @Test fun the_tablet_answer_verifies_and_binds_its_offer_and_camera() {
        val key = a.getJSONObject("rsa_pss")
        assertTrue("control", ok(key, answerMsg()))
        assertFalse("for another offer", ok(key, answerMsg(offerSdp = a.getJSONObject("for_another_offer").getString("offer_sdp_utf8"))))
        assertFalse("for another camera", ok(key, answerMsg(ref = a.getJSONObject("another_camera").getString("camera_ref"))))
        assertFalse("an offer signature is not an answer", ok(o.getJSONObject("p256_ecdsa"), answerMsg(), o.getJSONObject("p256_ecdsa").getString("sig")))
    }

    @Test fun a_field_that_cannot_be_a_line_builds_no_bytes() {
        assertNull(RelaySignature.offer("dev", "n", 1L, "v=0\r\n", "cam:a\nPOST /logins"))
        assertNull(RelaySignature.offer("dev", "n", 1L, "", "cam:a"))
        assertNull(RelaySignature.answer("tab", "n", 1L, "v=0", "", "cam:a"))
    }
}
