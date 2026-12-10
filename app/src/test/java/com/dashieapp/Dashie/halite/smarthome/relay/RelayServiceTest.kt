package com.dashieapp.Dashie.halite.smarthome.relay

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialSealer
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import com.dashieapp.Dashie.halite.smarthome.share.NonceLedger
import com.dashieapp.Dashie.halite.smarthome.share.RequestSignature
import org.json.JSONObject
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.util.PersistentLogRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyPairGenerator
import java.util.UUID

/** One offer in, the reply out (relay structure §2-§5). Media is HELD, so the no-media leg is the shipping behaviour today. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RelayServiceTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val tablet = rsa(); private val phone = rsa()
    private val sdp = "v=0\r\na=fingerprint:sha-256 AB:CD\r\n"
    private val now = System.currentTimeMillis()
    private val sent = mutableListOf<JSONObject>()
    private var access = "auto"; private var reason: String? = null
    private fun rsa() = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private val phoneKey get() = HouseholdKeyList.Key("phone-1", null, b64(phone.public.encoded), "RSA_OAEP_2048", access, reason)
    private lateinit var svc: RelayService
    private val sessions get() = svc.sessions

    private fun service(media: RelayService.RelayMedia?) = RelayService({ "tablet-1" }, { tablet },
        RelayAdmission({ listOf(phoneKey) }, NonceLedger(ctx)::firstUse, { setOf("cam:garage") }, { now }), { listOf(phoneKey) }, media,
        { sent += JSONObject(it) }, { now }).also { svc = it }

    private fun offer(to: String = "tablet-1"): Pair<String, String> {
        val nonce = "n" + UUID.randomUUID().toString().replace("-", "")
        val sig = RequestSignature.signRsa(phone.private, RelaySignature.offer("phone-1", nonce, now, sdp, "cam:garage")!!)
        val plain = JSONObject().put("device_id", "phone-1").put("nonce", nonce).put("ts", now).put("camera_ref", "cam:garage")
            .put("sdp", sdp).put("sig", sig).toString().toByteArray()
        val blob = CredentialSealer.seal(plain, tablet.public, "relay-offer|$nonce".toByteArray())
        return nonce to JSONObject().put("v", 1).put("type", "offer").put("to", to).put("nonce", nonce).put("sealed", JSONObject(blob)).toString()
    }

    @Before fun clean() { ctx.getSharedPreferences(NonceLedger.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit() }

    // The shipping state until decision 5: admitted, then ended no_media, nothing left holding a slot.
    @Test fun with_media_held_an_admitted_offer_ends_no_media_and_holds_nothing() {
        val (nonce, msg) = offer()
        service(null).onMessage(msg)
        assertEquals(listOf("end", "phone-1", nonce, RelayService.NO_MEDIA), sent.single().let { e -> listOf("type", "to", "nonce", "reason").map { e.getString(it) } })
        assertTrue(sessions.sessions.isEmpty())
    }

    @Test fun a_refusal_goes_back_as_an_end_with_its_reason() {
        access = "refuse"; reason = "kid_off"
        service { _, _, _ -> "v=0\r\nanswer" }.onMessage(offer().second)
        assertEquals("kid_off", sent.single().getString("reason"))
        assertTrue("a refused phone opens no session", sessions.sessions.isEmpty())
    }

    @Test fun an_offer_for_another_tablet_gets_no_reply_at_all() {
        service { _, _, _ -> "x" }.onMessage(offer(to = "tablet-2").second)
        assertTrue(sent.isEmpty())
    }

    // Mutation: sign the answer over the OFFER bytes instead ⇒ the verify leg reddens.
    @Test fun control_with_media_the_phone_opens_a_tablet_signed_answer_bound_to_its_offer() {
        val (nonce, msg) = offer()
        service { _, ref, offerSdp -> assertEquals("cam:garage", ref); assertEquals(sdp, offerSdp); "v=0\r\nanswer-sdp" }.onMessage(msg)
        val a = sent.single()
        assertEquals("answer", a.getString("type")); assertEquals("phone-1", a.getString("to")); assertEquals(nonce, a.getString("nonce"))
        val plain = JSONObject(String(CredentialSealer.unseal(a.getJSONObject("sealed").toString(), phone.private, "relay-answer|$nonce".toByteArray())))
        val bytes = RelaySignature.answer(plain.getString("tablet_device_id"), nonce, plain.getLong("ts"), sdp, plain.getString("sdp"), plain.getString("camera_ref"))!!
        assertTrue("the answer is signed by THIS tablet over the agreed bytes",
            RequestSignature.verify("RSA_OAEP_2048", b64(tablet.public.encoded), bytes, plain.getString("sig")))
        assertEquals("a session is pending its DTLS", 1, sessions.sessions.size)
        assertEquals("the session id IS the offer nonce", nonce, sessions.sessions.single().id)
    }

    // A LATER end (here the DTLS deadline) reaches the phone through the same one path, once, naming its offer.
    @Test fun a_timer_end_reaches_the_phone_once_with_its_offer_nonce() {
        val (nonce, msg) = offer()
        service { _, _, _ -> "v=0\r\nanswer-sdp" }.onMessage(msg)
        sent.clear()
        svc.sessions.heartbeat(now + 16_000); svc.sessions.tick(now + 16_000)
        assertEquals(listOf("end", nonce, RelaySessions.NO_BYTES_SENT), sent.single().let { e -> listOf("type", "nonce", "reason").map { e.getString(it) } })
    }

    // The 10-17 device leg: one send, delivered twice. The copy must not reach the phone as an end naming its live session.
    // Mutation: drop the duplicate check in onMessage ⇒ the copy is refused `replay` under the live nonce and this reddens.
    @Test fun a_second_delivery_of_a_live_offer_sends_nothing_and_keeps_the_session() {
        val (nonce, msg) = offer()
        service { _, _, _ -> "v=0\r\nanswer-sdp" }.onMessage(msg)
        sent.clear()
        svc.onMessage(msg)
        assertTrue("nothing goes back for the copy, got $sent", sent.isEmpty())
        assertEquals("the live session survives", nonce, sessions.sessions.single().id)
    }

    // Control: with no live session the same nonce is a genuine replay, and the phone still hears why.
    @Test fun control_a_replayed_nonce_with_no_live_session_is_still_refused() {
        val (nonce, msg) = offer()
        service(null).onMessage(msg)   // admitted, then no_media: the session is gone, the nonce is spent
        sent.clear()
        svc.onMessage(msg)
        assertEquals(listOf("end", nonce, "replay"), sent.single().let { e -> listOf("type", "nonce", "reason").map { e.getString(it) } })
    }

    /** A fake media engine whose state the test sets, recording every stop. */
    private class FakeMedia : RelayService.RelayMedia {
        var state = RelayService.MediaState.UNKNOWN
        val stops = mutableListOf<String>()
        override fun answer(sessionId: String, cameraRef: String, offerSdp: String) = "v=0\r\nanswer-sdp"
        override fun stop(sessionId: String) { stops += sessionId }
        override fun state(sessionId: String) = state
    }

    private fun logWith(text: String): String {
        var log = ""
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && !log.contains(text)) { log = PersistentLog.exportLogs(); Thread.sleep(20) }
        return log
    }

    // D-301: after the latch nothing ends a session whose media goes quiet, so the quiet is LOGGED (1st, then every 10th)
    // and the session is deliberately NOT ended here (no reaper until this has been seen on a device).
    // Mutation: drop the UNKNOWN-after-PLAYING log ⇒ red.
    private fun ticks(m: FakeMedia, state: RelayService.MediaState, from: Int, to: Int) {
        m.state = state
        for (i in from..to) { svc.sessions.heartbeat(now + i * 1_000L); svc.tick(now + i * 1_000L) }
    }
    private fun endReasons() = sent.filter { it.getString("type") == "end" }.map { it.getString("reason") }

    // D-301 (a): a latched session whose media goes UNREADABLE is ended media_lost after MEDIA_LOST_POLLS. The REASON is
    // the assertion (O condition 1): revoked / signalling_lost could also end it, so "it ended" would pass without the fix.
    // Mutation: never end on UNKNOWN ⇒ red.
    @Test fun media_unreadable_after_playing_is_logged_then_ended_media_lost() = PersistentLogRule.withInitialized {
        val m = FakeMedia(); val (nonce, msg) = offer()
        service(m).onMessage(msg); sent.clear()
        ticks(m, RelayService.MediaState.PLAYING, 1, 1)
        ticks(m, RelayService.MediaState.UNKNOWN, 2, 10)
        assertEquals("9 unreadable polls: not yet", emptyList<String>(), endReasons())
        ticks(m, RelayService.MediaState.UNKNOWN, 11, 11)
        assertEquals(listOf(RelayService.MEDIA_LOST), endReasons())
        assertEquals(listOf(nonce), m.stops)
        assertEquals(0, sessions.sessions.size)
        val log = logWith("SMARTHOME_RELAY_ENDED reason=media_lost session=$nonce")
        assertTrue("n=1, not just n=10", Regex("DROP: SMARTHOME_RELAY_MEDIA_UNKNOWN_AFTER_PLAYING session=$nonce n=1(?!\\d)").containsMatchIn(log))
        assertTrue(log.contains("DROP: SMARTHOME_RELAY_MEDIA_UNKNOWN_AFTER_PLAYING session=$nonce n=10"))
        assertFalse("rate-limited", Regex("session=$nonce n=2(?!\\d)").containsMatchIn(log))
        assertTrue("the ENDED line carries the count (O condition 2)", Regex("SMARTHOME_RELAY_ENDED reason=media_lost session=$nonce .* viewers=0").containsMatchIn(log))
    }

    // D-301 (b), the control that stops the fix overshooting: a READABLE stall is never ended, is out of the cap while
    // stalled, and counts again when it moves. Mutation: end on STALLED too ⇒ red.
    @Test fun control_a_readable_stall_is_never_ended_and_leaves_the_cap_until_it_moves() = PersistentLogRule.withInitialized {
        val m = FakeMedia(); val (nonce, msg) = offer()
        service(m).onMessage(msg); sent.clear()
        ticks(m, RelayService.MediaState.PLAYING, 1, 1)
        assertEquals(1, sessions.viewers)
        ticks(m, RelayService.MediaState.STALLED, 2, 61)
        assertEquals("never ended", emptyList<String>(), endReasons())
        assertEquals("out of the cap while stalled", 0, sessions.viewers)
        ticks(m, RelayService.MediaState.PLAYING, 62, 62)
        assertEquals("counted again", 1, sessions.viewers)
        val log = logWith("SMARTHOME_RELAY_RESUMED session=$nonce")
        assertTrue(log.contains("SMARTHOME_RELAY_STALLED session=$nonce ref=cam:garage viewers=0"))
        assertTrue(log.contains("SMARTHOME_RELAY_RESUMED session=$nonce ref=cam:garage viewers=1"))
    }

    // D-301 (c): a run of unreadable polls shorter than MEDIA_LOST_POLLS, broken by a good read, ends nothing.
    // Mutation: end at n=1 ⇒ red.
    @Test fun control_a_short_unreadable_run_broken_by_a_good_read_ends_nothing() {
        val m = FakeMedia(); val (_, msg) = offer()
        service(m).onMessage(msg); sent.clear()
        ticks(m, RelayService.MediaState.PLAYING, 1, 1)
        ticks(m, RelayService.MediaState.UNKNOWN, 2, 10)
        ticks(m, RelayService.MediaState.PLAYING, 11, 11)
        ticks(m, RelayService.MediaState.UNKNOWN, 12, 20)
        assertEquals(emptyList<String>(), endReasons())
        assertEquals(1, sessions.viewers)
    }

    // D-301 (e): BEFORE the latch an unreadable session still belongs to the deadline - no_bytes_sent, never media_lost.
    @Test fun before_playing_an_unreadable_session_still_ends_on_the_deadline_not_media_lost() {
        val m = FakeMedia(); val (_, msg) = offer()
        service(m).onMessage(msg); sent.clear()
        ticks(m, RelayService.MediaState.UNKNOWN, 1, 16)
        assertEquals(listOf(RelaySessions.NO_BYTES_SENT), endReasons())
    }

    // Control: UNKNOWN BEFORE the latch is the normal pre-play state, owned by the deadline - no DROP.
    @Test fun control_media_unknown_before_playing_logs_nothing() = PersistentLogRule.withInitialized {
        val m = FakeMedia(); val (nonce, msg) = offer()
        service(m).onMessage(msg)
        for (i in 1..5) svc.tick(now + i * 1_000L)
        svc.sessions.stop(nonce, "viewer_left")
        val log = logWith("SMARTHOME_RELAY_ENDED reason=viewer_left session=$nonce")
        assertTrue("the probe read the log", log.contains("SMARTHOME_RELAY_ENDED reason=viewer_left session=$nonce"))
        assertFalse(log.contains("MEDIA_UNKNOWN_AFTER_PLAYING session=$nonce"))
    }

    // Mutation: drop the PLAYING branch in RelayService.tick ⇒ the session never takes a slot and ends no_bytes_sent.
    @Test fun media_playing_completes_dtls_and_takes_a_viewer_slot() {
        val m = FakeMedia(); val (nonce, msg) = offer()
        service(m).onMessage(msg)
        assertEquals("admitted, not yet a viewer", 0, sessions.viewers)
        svc.tick(now + 1_000)
        assertEquals("UNKNOWN does nothing", 0, sessions.viewers)
        m.state = RelayService.MediaState.PLAYING
        svc.tick(now + 2_000)
        assertEquals(1, sessions.viewers)
        assertEquals(nonce, sessions.sessions.single().id)
        assertTrue("nothing stopped while playing", m.stops.isEmpty())
    }

    // Mutation: drop media?.stop in sessionEnded ⇒ the stop counts redden. A viewer leaving ends the session ONCE.
    @Test fun a_viewer_leaving_ends_viewer_left_and_releases_media_exactly_once() {
        val m = FakeMedia(); val (nonce, msg) = offer()
        service(m).onMessage(msg)
        m.state = RelayService.MediaState.PLAYING; svc.tick(now + 1_000)
        m.state = RelayService.MediaState.GONE; svc.tick(now + 2_000)
        assertEquals(RelayService.VIEWER_LEFT, sent.last().getString("reason"))
        assertEquals(listOf(nonce), m.stops)
        svc.tick(now + 3_000)
        assertEquals("ended once, released once", listOf(nonce), m.stops)
    }

    @Test fun every_other_end_also_releases_media_no_bytes_sent_and_signalling_lost() {
        val m = FakeMedia()
        val (a, msgA) = offer(); service(m).onMessage(msgA)
        svc.tick(now + RelaySessions.SEND_DEADLINE_MS + 1)
        assertEquals(RelaySessions.NO_BYTES_SENT, sent.last().getString("reason"))
        val (b, msgB) = offer(); svc.onMessage(msgB)
        sessions.signallingLost("test")
        assertEquals(listOf(a, b), m.stops)
    }
}
