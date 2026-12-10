package com.dashieapp.Dashie.halite.smarthome.relay

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.keys.EcdhSealer
import com.dashieapp.Dashie.halite.smarthome.relay.RelayEnvelope.Inbound
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import com.dashieapp.Dashie.halite.smarthome.share.NonceLedger
import com.dashieapp.Dashie.halite.smarthome.share.RequestSignature
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Outcome
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

/**
 * The relay's channel messages (§3 "Channel envelope", agreed with U 10-15). Each refusal sits beside the round trip that
 * opens, so a parser that refused everything would fail the controls. Offers are sealed exactly as a phone would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RelayEnvelopeTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val tablet: KeyPair = rsa()
    private val phone: KeyPair = rsa()
    private val sdp = "v=0\r\na=fingerprint:sha-256 AB:CD\r\n"
    private val now = System.currentTimeMillis()
    private fun rsa() = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)

    /** A phone's offer: signed over the /relay bytes, sealed to the tablet. [innerNonce]/[aadNonce] let a leg break one. */
    private fun offer(nonce: String = "offer-nonce-0123456789", to: String = "tablet-1", innerNonce: String = nonce, aadNonce: String = nonce): String {
        val sig = RequestSignature.signRsa(phone.private, RelaySignature.offer("phone-1", nonce, now, sdp, "cam:garage")!!)
        val plain = JSONObject().put("device_id", "phone-1").put("nonce", innerNonce).put("ts", now).put("camera_ref", "cam:garage")
            .put("sdp", sdp).put("sig", sig).toString().toByteArray()
        val blob = CredentialSealer.seal(plain, tablet.public, "relay-offer|$aadNonce".toByteArray())
        return JSONObject().put("v", 1).put("type", "offer").put("to", to).put("nonce", nonce).put("sealed", JSONObject(blob)).toString()
    }

    @Test fun control_an_offer_opens_and_passes_admission_end_to_end() {
        val parsed = RelayEnvelope.parse(offer(), "tablet-1", tablet.private) as Inbound.Offer
        assertEquals("cam:garage", parsed.offer.cameraRef); assertEquals(sdp, parsed.offer.offerSdp)
        val key = HouseholdKeyList.Key("phone-1", null, b64(phone.public.encoded), "RSA_OAEP_2048", "auto", null)
        ctx.getSharedPreferences(NonceLedger.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val gate = RelayAdmission({ listOf(key) }, NonceLedger(ctx)::firstUse, { setOf("cam:garage") }, { now })
        assertTrue("the signature over the SDP that came out of the seal verifies", gate.admit(parsed.offer) is Outcome.Send)
    }

    @Test fun an_offer_for_another_tablet_is_routing_not_a_drop() {
        assertEquals(Inbound.NotForMe, RelayEnvelope.parse(offer(to = "tablet-2"), "tablet-1", tablet.private))
    }

    /**
     * 🔴 D-288, the Kotlin half of a TWO-LANGUAGE rule: a received `end` is never actionable here. [RelayService] says
     * nothing may treat an inbound `end` as teardown authority, and until now that was enforced only by the SHAPE of
     * [RelayEnvelope.parse] - the type gate at its third line, which no leg touched. The address gate above was the
     * only `NotForMe` leg, so extending parse to accept an inbound `end` would have reddened nothing.
     * Addressed deliberately TO THIS TABLET, which is the adversarial case and the one the address gate cannot catch.
     * Mutation: relax the `type != "offer"` test in parse ⇒ red.
     * The other half is `js/data/smart-home/relay-client.test.js` ('a received `end` never tears down a live session').
     * Both are required by JS_KOTLIN_CONTRACTS row 230, gated by `npm run lint:relay-end` in dashieapp_staging
     * (which reads THIS file); neither half alone is the rule.
     */
    @Test fun a_received_end_for_this_tablet_is_never_actionable() {
        val end = JSONObject().put("v", 1).put("type", "end").put("to", "tablet-1")
            .put("nonce", "offer-nonce-0123456789").put("reason", "revoked").toString()
        assertEquals(Inbound.NotForMe, RelayEnvelope.parse(end, "tablet-1", tablet.private))
    }

    // Mutation: drop the aad from CredentialSealer.unseal's call here ⇒ the swapped-nonce leg opens ⇒ red.
    @Test fun a_clear_nonce_swapped_after_sealing_does_not_open() {
        val r = RelayEnvelope.parse(offer(nonce = "swapped-nonce-0123456789", aadNonce = "offer-nonce-0123456789", innerNonce = "swapped-nonce-0123456789"), "tablet-1", tablet.private)
        assertEquals(Inbound.Bad("swapped-nonce-0123456789", "unseal_failed"), r)
    }

    // Mutation: drop the inner-nonce check ⇒ red.
    @Test fun the_nonce_inside_the_seal_must_equal_the_clear_one() {
        val r = RelayEnvelope.parse(offer(innerNonce = "other-nonce-0123456789"), "tablet-1", tablet.private)
        assertEquals(Inbound.Bad("offer-nonce-0123456789", "nonce_mismatch"), r)
    }

    @Test fun another_tablets_key_cannot_open_it_and_garbage_is_malformed() {
        assertEquals(Inbound.Bad("offer-nonce-0123456789", "unseal_failed"), RelayEnvelope.parse(offer(), "tablet-1", rsa().private))
        assertEquals(Inbound.Bad(null, "malformed"), RelayEnvelope.parse("not json", "tablet-1", tablet.private))
    }

    @Test fun the_answer_opens_only_for_the_phone_it_was_sealed_to_with_its_offer_nonce() {
        val ec = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val iphone = HouseholdKeyList.Key("iphone-1", null, b64(ec.public.encoded), "P256_ECDH_ECDSA", "auto", null)
        val msg = JSONObject(RelayEnvelope.answer(iphone, "offer-nonce-0123456789", "tablet-1", now, "cam:garage", "v=0\r\nanswer", "SIG")!!)
        assertEquals("answer", msg.getString("type")); assertEquals("iphone-1", msg.getString("to"))
        assertFalse("nothing but routing is in clear", msg.toString().contains("cam:garage") || msg.toString().contains("tablet-1"))
        val opened = JSONObject(String(EcdhSealer.unseal(msg.getJSONObject("sealed").toString(), ec.private, "relay-answer|offer-nonce-0123456789".toByteArray())))
        assertEquals("v=0\r\nanswer", opened.getString("sdp")); assertEquals("offer-nonce-0123456789", opened.getString("nonce"))
        assertTrue("bound to its offer nonce", runCatching {
            EcdhSealer.unseal(msg.getJSONObject("sealed").toString(), ec.private, "relay-answer|another-nonce-012345".toByteArray())
        }.isFailure)
        val rsaPhone = HouseholdKeyList.Key("phone-1", null, b64(phone.public.encoded), "RSA_OAEP_2048", "auto", null)
        val m2 = JSONObject(RelayEnvelope.answer(rsaPhone, "offer-nonce-0123456789", "tablet-1", now, "cam:garage", "v=0", "SIG")!!)
        assertEquals("v=0", JSONObject(String(CredentialSealer.unseal(m2.getJSONObject("sealed").toString(), phone.private, "relay-answer|offer-nonce-0123456789".toByteArray()))).getString("sdp"))
    }

    @Test fun an_end_is_in_clear_and_names_its_reason() {
        val e = JSONObject(RelayEnvelope.end("phone-1", "offer-nonce-0123456789", "kid_off"))
        assertEquals(listOf("end", "phone-1", "offer-nonce-0123456789", "kid_off"), listOf("type", "to", "nonce", "reason").map { e.getString(it) })
    }
}
