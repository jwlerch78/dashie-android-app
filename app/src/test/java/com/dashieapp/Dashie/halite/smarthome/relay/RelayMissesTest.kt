package com.dashieapp.Dashie.halite.smarthome.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** D-301: a run of unanswered media reads is logged on the 1st miss and every 10th, and any good read resets it. */
class RelayMissesTest {
    private val m = RelayMisses("SMARTHOME_GO2RTC_STATE_UNREAD")

    // Mutation: log every miss ⇒ the "quiet in between" leg reds; never log ⇒ the first-miss leg reds.
    @Test fun the_first_miss_and_every_tenth_are_logged_and_nothing_in_between() {
        val lines = (1..21).map { m.line("s1", "unreachable") }
        assertEquals("DROP: SMARTHOME_GO2RTC_STATE_UNREAD session=s1 why=unreachable n=1", lines[0])
        assertEquals("DROP: SMARTHOME_GO2RTC_STATE_UNREAD session=s1 why=unreachable n=10", lines[9])
        assertEquals("DROP: SMARTHOME_GO2RTC_STATE_UNREAD session=s1 why=unreachable n=20", lines[19])
        assertEquals("quiet in between", 3, lines.count { it != null })
    }

    @Test fun a_good_read_resets_the_run_and_sessions_are_counted_apart() {
        repeat(5) { m.line("s1", "status=503") }
        m.line("s2", "not_live")
        m.hit("s1")
        assertEquals("DROP: SMARTHOME_GO2RTC_STATE_UNREAD session=s1 why=status=503 n=1", m.line("s1", "status=503"))
        assertNull("s2 is on its own run (n=2)", m.line("s2", "not_live"))
    }

    @Test fun without_a_reason_the_line_omits_it() =
        assertEquals("DROP: X session=s1 n=1", RelayMisses("X").line("s1"))

    // The stall line (D-301): first at n=5, then every 10th; a state observation, so no DROP prefix.
    // Mutation: ignore firstAt (log at n=1) ⇒ red.
    @Test fun firstAt_five_logs_at_5_then_every_10th_and_is_not_a_drop() {
        val s = RelayMisses("SMARTHOME_GO2RTC_SEND_STALLED", firstAt = 5, drop = false)
        val lines = (1..24).map { s.line("s1", detail = "bytes_send=871671") }
        assertEquals("SMARTHOME_GO2RTC_SEND_STALLED session=s1 bytes_send=871671 n=5", lines[4])
        assertEquals("SMARTHOME_GO2RTC_SEND_STALLED session=s1 bytes_send=871671 n=14", lines[13])
        assertEquals("SMARTHOME_GO2RTC_SEND_STALLED session=s1 bytes_send=871671 n=24", lines[23])
        assertEquals(3, lines.count { it != null })
    }
}
