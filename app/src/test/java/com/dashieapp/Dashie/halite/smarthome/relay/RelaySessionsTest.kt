package com.dashieapp.Dashie.halite.smarthome.relay

import com.dashieapp.Dashie.util.PersistentLogRule
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Who may CONTINUE watching (relay structure §2/§5). The cap is THREE DTLS-complete viewers (John 10-15); every end has
 * its own reason and fires once. Each refusal-shaped leg sits beside a control that keeps playing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RelaySessionsTest {
    private fun key(id: String, access: String = "auto", reason: String? = null) = HouseholdKeyList.Key(id, null, "x", "RSA_OAEP_2048", access, reason)
    private var list: List<HouseholdKeyList.Key>? = listOf(key("p1"), key("p2"), key("p3"), key("p4"), key("tablet"))
    private val ended = mutableListOf<Pair<String, String>>()
    private val r = RelaySessions({ list }, { s, why -> ended += s.id to why })

    private fun play(id: String, dev: String = "p1", t: Long = 0) = r.start(id, dev, "cam:garage", t)!!.also { r.dtlsComplete(id, t + 1) }

    @Test fun with_three_viewers_playing_a_fourth_offer_is_refused_busy_up_front() {
        play("a", "p1"); play("b", "p2"); play("c", "p3")
        assertNull(r.start("d", "p4", "cam:garage", 2))
        assertEquals("control: the three keep playing", 3, r.viewers)
    }

    // The race the DTLS-time check exists for: two offers pending when the third slot fills.
    // Mutation: drop the cap check in dtlsComplete ⇒ four viewers ⇒ red.
    @Test fun two_pending_racing_for_the_last_slot_the_second_to_complete_dtls_ends_busy() {
        play("a", "p1"); play("b", "p2")
        r.start("c", "p3", "cam:garage", 2); r.start("d", "p4", "cam:garage", 2)
        r.dtlsComplete("c", 3); r.dtlsComplete("d", 4)
        assertEquals(listOf("d" to RelaySessions.BUSY), ended)
        assertEquals(3, r.viewers)
    }

    @Test fun pending_offers_hold_no_slot_and_cannot_queue_without_bound() {
        repeat(6) { assertNotNull(r.start("x$it", "p1", "cam:garage", 0)) }
        assertNull("pending is bounded at 2 x the cap", r.start("x6", "p1", "cam:garage", 0))
        r.dtlsComplete("x0", 1)
        assertEquals("control: one of six pending took ONE slot", 1, r.viewers)
    }

    // Mutation: skip the deadline ⇒ red.
    @Test fun an_admitted_session_with_no_bytes_sent_in_15_s_ends_no_bytes_sent() {
        r.start("a", "p1", "cam:garage", 0); play("b", "p2")
        r.heartbeat(14_000); r.tick(14_000)
        assertTrue("not yet", ended.isEmpty())
        r.heartbeat(15_001); r.tick(15_001)
        assertEquals(listOf("a" to RelaySessions.NO_BYTES_SENT), ended)
        assertEquals("control: the playing session is untouched", 1, r.viewers)
    }

    // D-294 invariant: the deadline never tears down a session whose media reported sending, and that session holds a viewer
    // slot (the cap counted nothing while PLAYING could never fire). Mutation: end on the deadline regardless of dtlsAt ⇒ red.
    @Test fun a_session_sending_before_the_deadline_is_never_ended_by_it_and_counts_as_a_viewer() {
        r.start("live", "p1", "cam:garage", 0); r.dtlsComplete("live", 1_200)
        r.start("dead", "p2", "cam:garage", 0)
        r.heartbeat(25_000); r.tick(25_000)
        assertEquals("control: the session that never sent still ends", listOf("dead" to RelaySessions.NO_BYTES_SENT), ended)
        assertEquals(1, r.viewers)
        assertEquals(listOf("live"), r.sessions.map { it.id })
    }

    // D-301 (d): a STALLED session leaves the cap, so three frozen cameras cannot refuse everyone `busy`; a 4th offer is
    // admitted and completes DTLS. When the stall resumes the count may exceed the cap: allowed, logged, nothing ended.
    // Mutation: count stalled sessions in viewers ⇒ red.
    @Test fun a_stalled_session_frees_its_slot_and_a_resumed_one_may_exceed_the_cap_visibly() = PersistentLogRule.withInitialized {
        play("a", "p1"); play("b", "p2"); play("c", "p3")
        assertNull("control: full", r.start("x", "p4", "cam:garage", 2))
        r.stalled("c", true)
        assertEquals(2, r.viewers)
        assertNotNull(r.start("d", "p4", "cam:garage", 3)); r.dtlsComplete("d", 4)
        assertEquals(3, r.viewers)
        r.stalled("c", false)
        assertEquals("over the cap, and nothing ended", 4, r.viewers)
        assertTrue(ended.isEmpty())
        var log = ""
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && !log.contains("SMARTHOME_RELAY_OVER_CAP viewers=4")) { log = PersistentLog.exportLogs(); Thread.sleep(20) }
        assertTrue(log.contains("SMARTHOME_RELAY_OVER_CAP viewers=4 max=3"))
    }

    // D-303: stalled sessions are never ended (John 10-18), so they must not fill the PENDING bound. Six stalled, then a
    // 7th offer is admitted. Mutation: bound on live.size again ⇒ red. The pending-only control is the test above.
    @Test fun six_stalled_sessions_do_not_fill_the_pending_bound() {
        repeat(6) { i -> play("s$i", "p${i % 4 + 1}", i.toLong() * 10); r.stalled("s$i", true) }
        assertEquals(0, r.viewers)
        assertNotNull("a stalled session is not pending", r.start("new", "p1", "cam:garage", 100))
        assertTrue(ended.isEmpty())
    }

    // D-303: the resource guard. Every stalled session still holds a go2rtc consumer, so ALL live sessions are bounded, and
    // the refusal names the stalled ones (pending= used to be live.size - viewers, which counted them as pending).
    @Test fun the_live_ceiling_refuses_and_the_line_counts_stalled_apart_from_pending() = PersistentLogRule.withInitialized {
        repeat(RelaySessions.LIVE_CEILING) { i -> play("s$i", "p${i % 4 + 1}", i.toLong() * 10); r.stalled("s$i", true) }
        assertNull(r.start("over", "p1", "cam:garage", 1_000))
        assertTrue(ended.isEmpty())
        var log = ""
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && !log.contains("stalled=12")) { log = PersistentLog.exportLogs(); Thread.sleep(20) }
        assertTrue(log, log.contains("SMARTHOME_RELAY_REFUSED reason=busy device=p1 viewers=0 pending=0 stalled=12"))
    }

    // O condition 2. Mutation: never compare lastHeartbeat ⇒ red.
    @Test fun two_missed_heartbeats_end_every_session_as_signalling_lost() {
        play("a"); play("b", "p2")
        r.heartbeat(10_000); r.tick(20_000)
        assertTrue("control: one interval since the last heartbeat keeps playing", ended.isEmpty())
        r.tick(30_001)
        assertEquals(setOf("a" to RelaySessions.SIGNALLING_LOST, "b" to RelaySessions.SIGNALLING_LOST), ended.toSet())
    }

    @Test fun the_transport_saying_it_is_gone_ends_everything_at_once() {
        play("a"); r.signallingLost("unload")
        assertEquals(listOf("a" to RelaySessions.SIGNALLING_LOST), ended)
    }

    // Gap 1, through the session: the outage leg.
    @Test fun an_unanswered_recheck_ends_on_the_second_miss_and_a_revoke_at_once() {
        play("a", "p1"); play("b", "p2")
        list = null
        r.heartbeat(60_000); r.tick(60_000)
        assertTrue("grace: one miss", ended.isEmpty())
        r.heartbeat(120_000); r.tick(120_000)
        assertEquals(setOf("a" to RelayAdmission.RECHECK_UNREACHABLE, "b" to RelayAdmission.RECHECK_UNREACHABLE), ended.toSet())
    }

    @Test fun a_revoked_phone_ends_and_the_others_keep_playing() {
        play("a", "p1"); play("b", "p2")
        list = listOf(key("p1", "refuse", "revoked"), key("p2"), key("tablet"))
        r.heartbeat(60_000); r.tick(60_000)
        assertEquals(listOf("a" to "revoked"), ended)
        assertEquals("control", 1, r.viewers)
    }

    @Test fun an_end_fires_once() {
        play("a"); r.stop("a", "viewer_left"); r.stop("a", "viewer_left"); r.signallingLost("x")
        assertEquals(listOf("a" to "viewer_left"), ended)
    }

    // The doze leg reads its result from PersistentLog after an unplugged hour (O 10-15), so the end marker must be there,
    // not only in logcat. Mutation: log with android.util.Log instead ⇒ red.
    // Initialized through PersistentLogRule, which resets it after (trap 291: a bare init leaks to every later test).
    @Test fun an_end_marker_reaches_persistent_log() = PersistentLogRule.withInitialized {
        val id = "persist-${System.nanoTime()}"
        r.start(id, "p1", "cam:garage", 0); r.stop(id, "viewer_left")
        var log = ""
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && !log.contains(id)) { log = PersistentLog.exportLogs(); Thread.sleep(20) }
        assertTrue("SMARTHOME_RELAY_ENDED for $id in PersistentLog", log.contains("SMARTHOME_RELAY_ENDED reason=viewer_left session=$id"))
    }

    // D-295: the deadline's reason now IS what was measured (zero bytes sent; trap 302), so the ENDED line needs no
    // gloss. Was dtls_timeout + a "(no bytes sent to viewer by deadline)" parenthetical.
    @Test fun a_deadline_end_is_no_bytes_sent_and_the_line_says_only_that() = PersistentLogRule.withInitialized {
        val id = "dtls-${System.nanoTime()}"
        r.start(id, "p1", "cam:garage", 0); r.heartbeat(RelaySessions.SEND_DEADLINE_MS + 1); r.tick(RelaySessions.SEND_DEADLINE_MS + 1)
        assertEquals(listOf(id to RelaySessions.NO_BYTES_SENT), ended)
        var log = ""
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && !log.contains(id)) { log = PersistentLog.exportLogs(); Thread.sleep(20) }
        assertTrue(log.contains("SMARTHOME_RELAY_ENDED reason=no_bytes_sent session=$id"))
    }

    // D-295: the wire value is a phone-visible contract (JS_KOTLIN_CONTRACTS row 233, lint:relay-end-reasons). Pinned as a
    // literal so a rename back (or anywhere) reds here as well as in the gate. Mutation: "dtls_timeout" ⇒ red.
    @Test fun the_deadline_wire_value_is_pinned() = assertEquals("no_bytes_sent", RelaySessions.NO_BYTES_SENT)
}
