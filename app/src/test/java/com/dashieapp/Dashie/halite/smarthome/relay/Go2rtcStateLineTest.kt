package com.dashieapp.Dashie.halite.smarthome.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The per-poll go2rtc line that places a failed relay session (10-17 leg 2): did the camera pull deliver, and did any of
 * it reach the viewer? The /api/streams body carries the producer URL WITH the camera login, so the line is counts only.
 * Mutation: append the body to the line ⇒ the leak leg reddens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Go2rtcStateLineTest {
    private val body = """{"producers":[{"url":"rtsp://cam:s3cret@192.168.86.159:8654/tapo/stream2","bytes_recv":1200}],
        "consumers":[{"format_name":"webrtc","bytes_send":0,"sdp":"v=0 a=candidate:1 1 udp 1 192.168.86.223 5000 typ host"}]}"""

    @Test fun the_line_carries_no_url_no_login_no_sdp() {
        val line = Go2rtcMedia.stateLine("s1", body)
        for (secret in listOf("rtsp://", "s3cret", "cam:", "@192.168", "candidate", "v=0")) {
            assertFalse("'$secret' leaked into: $line", line.contains(secret))
        }
    }

    // Control: the counts that place the fault are all there (pull delivered, nothing sent yet).
    @Test fun control_it_reports_the_pull_and_the_send_counts() {
        assertEquals("SMARTHOME_GO2RTC_STATE session=s1 producers=1 producer_bytes_recv=1200 consumers=1 bytes_send=0 formats=[webrtc]",
            Go2rtcMedia.stateLine("s1", body))
    }

    // 10-17 leg 3: the label the PLAYING match reads had never been seen; the line now carries it, whole, when it is a label.
    // Mutation: drop the LABEL check ⇒ the URL-shaped format_name leaks ⇒ red.
    @Test fun formats_are_logged_whole_and_a_non_label_becomes_a_question_mark() {
        val two = """{"producers":[],"consumers":[{"format_name":"webrtc/whep","bytes_send":5},
            {"format_name":"rtsp://cam:s3cret@192.168.86.159/x","bytes_send":0}]}"""
        val line = Go2rtcMedia.stateLine("s1", two)
        assertEquals("SMARTHOME_GO2RTC_STATE session=s1 producers=0 producer_bytes_recv=0 consumers=2 bytes_send=5 formats=[webrtc/whep,?]", line)
        assertFalse(line.contains("s3cret"))
    }

    @Test fun an_unparseable_body_logs_only_its_length() {
        assertEquals("SMARTHOME_GO2RTC_STATE session=s1 unparsed len=9", Go2rtcMedia.stateLine("s1", "rtsp://x@"))
    }

    // D-294. The body as vc417 read it on the Kingtop 10-17 (format_name "webrtc/whep", first poll bytes_send 42414).
    // Mutation: restore the `format_name == "webrtc"` gate in sending() => red.
    private val observed = """{"producers":[{"bytes_recv":41943}],"consumers":[{"format_name":"webrtc/whep","bytes_send":42414}]}"""

    @Test fun the_observed_whep_consumer_sending_bytes_is_playing() = assertTrue(Go2rtcMedia.sending(observed))

    @Test fun control_the_same_consumer_with_nothing_sent_is_not() =
        assertFalse(Go2rtcMedia.sending(observed.replace("42414", "0")))

    @Test fun no_consumers_is_not_playing() {
        assertFalse(Go2rtcMedia.sending("""{"producers":[{"bytes_recv":41943}],"consumers":[]}"""))
        assertFalse(Go2rtcMedia.sending("""{"producers":[]}"""))
        assertFalse(Go2rtcMedia.sending("not json"))
    }

    // Stated, not implied: the label no longer matters. The stream is per session, so its consumer is ours.
    @Test fun a_consumer_with_any_label_that_is_sending_is_playing() =
        assertTrue(Go2rtcMedia.sending("""{"consumers":[{"format_name":"renamed-upstream","bytes_send":1}]}"""))

    // D-301 stall predicate, run against the REAL vc418 pass-2 series (Kingtop 10-18, session 17d9ee18, bytes_send per
    // 1 s poll). The same limiter the call site uses, so this is the decision end to end minus the HTTP read.
    private val pass2 = listOf(32169L, 70131, 100612, 137015, 167046, 205750, 232879, 273095, 298410, 339797, 367118, 406994,
        430505, 469557, 497966, 534788, 563928, 602072, 631002, 670473, 695384, 735613, 764150, 803893, 832298, 871671)
    private fun stallLines(series: List<Long>): List<String> {
        val m = RelayMisses("SMARTHOME_GO2RTC_SEND_STALLED", firstAt = Go2rtcMedia.STALL_POLLS, drop = false)
        var prev: Long? = null
        return series.mapNotNull { now -> (if (Go2rtcMedia.stalled(prev, now)) m.line("s1", detail = "bytes_send=$now") else { m.hit("s1"); null }).also { prev = now } }
    }

    @Test fun control_the_observed_healthy_series_never_stalls() = assertEquals(emptyList<String>(), stallLines(pass2))

    // Mutation: drop the stall line (stalled() always false) ⇒ red.
    @Test fun the_same_series_frozen_for_six_polls_logs_once_at_n5() =
        assertEquals(listOf("SMARTHOME_GO2RTC_SEND_STALLED session=s1 bytes_send=871671 n=5"), stallLines(pass2 + List(6) { 871671L }))

    @Test fun a_freeze_shorter_than_five_polls_logs_nothing_and_a_resume_resets() =
        assertEquals(emptyList<String>(), stallLines(pass2 + List(4) { 871671L } + listOf(900000L) + List(4) { 900000L }))

    @Test fun sent_total_sums_every_consumer_and_no_consumers_is_zero() {
        assertEquals(42414L + 7, Go2rtcMedia.sentTotal(observed.replace("}]}", "},{\"bytes_send\":7}]}")))
        assertEquals(0L, Go2rtcMedia.sentTotal("""{"producers":[]}"""))
    }
}
