package com.dashieapp.Dashie.halite.lock

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The kid lock's rule (B2, KS). 2026-10-09 is a Friday. */
class KidLockStateTest {
    private val ny = ZoneId.of("America/New_York")
    private fun at(d: String, t: String) = ZonedDateTime.of(LocalDate.parse(d), LocalTime.parse(t), ny)
    private fun eval(mode: String, now: ZonedDateTime, until: String = "", days: List<String>? = null, kid: Boolean = true) =
        KidLockState.evaluate(kid, true, mode, "19:30", "07:00", days, until, now)

    @Test fun `never and not-a-kid-tablet never lock`() {
        assertEquals(false to "never", eval("never", at("2026-10-09", "20:00")).let { it.locked to it.reason })
        assertEquals(false to "not-kid-tablet", eval("always", at("2026-10-09", "20:00"), kid = false).let { it.locked to it.reason })
    }

    // Mutation: drop the offered check => red. John 10-15: the lock is for beta and alpha accounts only.
    @Test fun `not offered to this account - unlocked whatever the mode, the window or an unlock say`() {
        fun off(mode: String, t: String, until: String = "") =
            KidLockState.evaluate(true, false, mode, "19:30", "07:00", null, until, at("2026-10-09", t)).let { it.locked to it.reason }
        assertEquals(false to KidLockState.NO_ACCESS, off("always", "12:00"))
        assertEquals(false to KidLockState.NO_ACCESS, off("scheduled", "20:00"))
        assertEquals(false to KidLockState.NO_ACCESS, off("scheduled", "20:00", "2026-10-09T23:59:00Z"))
        assertEquals(false to "not-kid-tablet", KidLockState.evaluate(false, false, "always", "", "", null, "", at("2026-10-09", "12:00")).reason.let { false to it })
    }

    @Test fun `always locks with no boundary`() {
        val v = eval("always", at("2026-10-09", "12:00"))
        assertEquals(Triple(true, "always", null), Triple(v.locked, v.reason, v.next))
    }

    @Test fun `scheduled - inside, outside, and the next boundary`() {
        val inside = eval("scheduled", at("2026-10-09", "20:00"))
        assertEquals(Triple(true, "schedule", at("2026-10-10", "07:00")), Triple(inside.locked, inside.reason, inside.next))
        val outside = eval("scheduled", at("2026-10-09", "12:00"))
        assertEquals(Triple(false, "outside-window", at("2026-10-09", "19:30")), Triple(outside.locked, outside.reason, outside.next))
        // Friday only: Saturday night is not locked (the window belongs to its start day)
        assertEquals(false, eval("scheduled", at("2026-10-10", "20:00"), days = listOf("fri")).locked)
    }

    // Mutation: make an unreadable schedule lock => red. A lock nobody can read must not trap the tablet.
    @Test fun `an unreadable schedule is unlocked, not locked`() {
        val v = KidLockState.evaluate(true, true, "scheduled", "25:00", "07:00", null, "", at("2026-10-09", "20:00"))
        assertEquals(false to "bad-schedule", v.locked to v.reason)
        assertEquals("bad-schedule", KidLockState.evaluate(true, true, "scheduled", "19:30", "07:00", listOf("funday"), "", at("2026-10-09", "20:00")).reason)
    }

    @Test fun `Unlock for wins until it expires, then the lock is back - the next check is the sooner of the two`() {
        val now = at("2026-10-09", "20:00")
        val v = eval("scheduled", now, until = "2026-10-10T00:15:00Z") // 20:15 NY
        assertEquals(Triple(false, "unlock-for", at("2026-10-09", "20:15")), Triple(v.locked, v.reason, v.next))
        val later = eval("scheduled", at("2026-10-09", "20:16"), until = "2026-10-10T00:15:00Z")
        assertEquals(true to "schedule", later.locked to later.reason)
        // an unlock running past the window's end: the next check is the window end
        assertEquals(at("2026-10-10", "07:00"), eval("scheduled", now, until = "2026-10-10T15:00:00Z").next)
    }

    @Test fun `a past or unreadable unlock is ignored`() {
        assertEquals(true, eval("always", at("2026-10-09", "20:00"), until = "2026-10-09T00:00:00Z").locked)
        assertEquals(true, eval("always", at("2026-10-09", "20:00"), until = "soon").locked)
    }
}
