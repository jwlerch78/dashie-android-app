package com.dashieapp.Dashie.halite.smarthome.relay

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.relay.RelayAdmission.Recheck.Verdict
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import com.dashieapp.Dashie.halite.smarthome.share.NonceLedger
import com.dashieapp.Dashie.halite.smarthome.share.RequestSignature
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Outcome
import com.dashieapp.Dashie.halite.smarthome.share.ShareRequestVerifier.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.UUID

/**
 * Relay admission (structure §2, O cleared 10-15). REFUSALS FIRST, each beside the admitted control, because a gate that
 * refused everything would pass every refusal leg. Then the re-check rule (gap 1), whose outage case is the one that
 * proves containment: an absent answer must END a stream, never keep it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RelayAdmissionTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val phone: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val pub = Base64.encodeToString(phone.public.encoded, Base64.NO_WRAP)
    private val sdp = "v=0\r\na=fingerprint:sha-256 AB:CD\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\n"
    private val now = 1_800_000_000_000L
    private fun key(access: String = "auto", reason: String? = null, id: String = "phone-1") =
        HouseholdKeyList.Key(id, null, pub, "RSA_OAEP_2048", access, reason)
    private val tablet = HouseholdKeyList.Key("tablet-1", null, "x", "RSA_OAEP_2048", "auto", null)

    private fun gate(keys: List<HouseholdKeyList.Key>? = listOf(key(), tablet), cams: Set<String> = setOf("cam:garage")) =
        RelayAdmission({ keys }, NonceLedger(ctx)::firstUse, { cams }, { now })

    /** A real offer: signed by the phone over the /relay bytes of [signedSdp] and [signedRef]; sent with [sentSdp]/[sentRef]. */
    private fun offer(signedSdp: String = sdp, sentSdp: String = signedSdp, signedRef: String = "cam:garage", sentRef: String = signedRef,
                      ts: Long = now, nonce: String = UUID.randomUUID().toString().replace("-", "")): RelayAdmission.Offer {
        val sig = RequestSignature.signRsa(phone.private, RelaySignature.offer("phone-1", nonce, ts, signedSdp, signedRef)!!)
        return RelayAdmission.Offer("phone-1", nonce, ts, sig, sentSdp, sentRef)
    }
    private fun refused(o: Outcome) = (o as? Outcome.Refuse)?.reason

    @Before fun clean() { ctx.getSharedPreferences(NonceLedger.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit() }

    @Test fun control_a_member_phone_signing_for_a_camera_here_is_admitted() {
        assertTrue(gate().admit(offer()) is Outcome.Send)
    }

    @Test fun a_kid_with_the_toggle_off_and_a_revoked_phone_are_refused() {
        assertEquals(Reason.KID_OFF, refused(gate(listOf(key("refuse", "kid_off"))).admit(offer())))
        assertEquals(Reason.REVOKED, refused(gate(listOf(key("refuse", "revoked"))).admit(offer())))
        assertEquals(Reason.UNKNOWN_DEVICE, refused(gate(listOf(tablet)).admit(offer())))
    }

    // Mutation: hash a field from the request instead of the SDP received ⇒ red.
    @Test fun a_substituted_sdp_is_a_bad_signature() {
        assertEquals(Reason.BAD_SIGNATURE, refused(gate().admit(offer(sentSdp = sdp.replace("AB:CD", "EE:FF")))))
    }

    // Mutation: drop the camera ref from RelaySignature.offer ⇒ red.
    @Test fun an_offer_re_aimed_at_another_camera_is_a_bad_signature() {
        assertEquals(Reason.BAD_SIGNATURE, refused(gate(cams = setOf("cam:garage", "cam:nursery")).admit(offer(sentRef = "cam:nursery"))))
    }

    @Test fun a_feeds_signature_is_refused_at_relay() {
        val nonce = "feedsnonce0123456789"
        val sig = RequestSignature.signRsa(phone.private, RequestSignature.message(RequestSignature.FEEDS, "phone-1", nonce, now))
        assertEquals(Reason.BAD_SIGNATURE, refused(gate().admit(RelayAdmission.Offer("phone-1", nonce, now, sig, sdp, "cam:garage"))))
    }

    @Test fun a_replayed_offer_is_refused_the_second_time() {
        val o = offer()
        assertTrue("control: first use", gate().admit(o) is Outcome.Send)
        assertEquals(Reason.REPLAY, refused(gate().admit(o)))
    }

    @Test fun stale_unreachable_and_malformed_are_refused() {
        assertEquals(Reason.STALE, refused(gate().admit(offer(ts = now - 61_000))))
        assertEquals(Reason.LIST_UNAVAILABLE, refused(gate(keys = null).admit(offer())))
        assertEquals(Reason.MALFORMED, refused(gate().admit(offer(signedRef = "garage"))))
        assertEquals(Reason.MALFORMED, refused(gate().admit(offer().copy(offerSdp = "x".repeat(RelayAdmission.MAX_SDP_CHARS + 1)))))
    }

    // Mutation: check the camera before the signature ⇒ an unsigned stranger could probe camera names; ordering leg.
    @Test fun a_camera_this_tablet_does_not_hold_is_refused_only_after_the_signature() {
        assertEquals(Reason.UNKNOWN_CAMERA, refused(gate(cams = emptySet()).admit(offer())))
        val unsigned = offer().copy(sig = Base64.encodeToString(ByteArray(256), Base64.NO_WRAP))
        assertEquals(Reason.BAD_SIGNATURE, refused(gate(cams = emptySet()).admit(unsigned)))
    }

    // Gap 1. Mutation: treat null as "no change" (no miss counted) ⇒ the outage leg reddens.
    @Test fun an_unanswered_recheck_ends_the_stream_on_the_second_miss() {
        val r = RelayAdmission.Recheck("phone-1")
        assertEquals(Verdict.Keep, r.check(listOf(key(), tablet)))
        assertEquals(Verdict.KeepGrace, r.check(null))
        assertEquals(Verdict.End(RelayAdmission.RECHECK_UNREACHABLE), r.check(null))
    }

    @Test fun an_empty_list_is_unanswered_and_an_answer_resets_the_count() {
        val r = RelayAdmission.Recheck("phone-1")
        assertEquals(Verdict.KeepGrace, r.check(emptyList()))
        assertEquals("control: an answer in between resets the misses", Verdict.Keep, r.check(listOf(key(), tablet)))
        assertEquals(Verdict.KeepGrace, r.check(null))
    }

    @Test fun a_revoke_or_a_removal_ends_the_stream_at_once_with_its_own_reason() {
        assertEquals(Verdict.End("revoked"), RelayAdmission.Recheck("phone-1").check(listOf(key("refuse", "revoked"), tablet)))
        assertEquals(Verdict.End("kid_off"), RelayAdmission.Recheck("phone-1").check(listOf(key("refuse", "kid_off"), tablet)))
        assertEquals(Verdict.End("not_household"), RelayAdmission.Recheck("phone-1").check(listOf(tablet)))
    }
}
