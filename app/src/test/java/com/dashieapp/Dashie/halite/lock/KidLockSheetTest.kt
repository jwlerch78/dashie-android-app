package com.dashieapp.Dashie.halite.lock

import com.dashieapp.Dashie.halite.lock.KidLockSheet.Tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The kid lock as a TOGGLE with an unlock screen (John 10-15, on the device: "it should just work as a lock toggle rather
 * than having an always/never ... the unlock screen comes up when the user clicks the lock"). 2026-10-09 is a Friday.
 */
class KidLockSheetTest {
    private val ny = ZoneId.of("America/New_York")
    private fun at(d: String, t: String) = ZonedDateTime.of(LocalDate.parse(d), LocalTime.parse(t), ny)
    private fun verdict(mode: String, now: ZonedDateTime, until: String = "", days: List<String>? = null) =
        KidLockState.evaluate(true, true, mode, "19:30", "07:00", days, until, now)
    private fun sheet(mode: String, now: ZonedDateTime, until: String = "", days: List<String>? = null) =
        KidLockSheet.sheet(verdict(mode, now, until, days), mode, "19:30", "07:00", days, now, use24h = false)

    // Mutation: open the unlock screen when unlocked (or lock when locked) => red.
    @Test fun `the tap - unlocked locks at once, locked or unlocked-for-a-while opens the unlock screen`() {
        assertEquals(Tap.LOCK_NOW, KidLockSheet.tap(verdict("never", at("2026-10-09", "12:00"))))
        assertEquals(Tap.LOCK_NOW, KidLockSheet.tap(verdict("scheduled", at("2026-10-09", "12:00"))))   // outside its window
        assertEquals(Tap.LOCK_NOW, KidLockSheet.tap(null))
        assertEquals(Tap.UNLOCK_SCREEN, KidLockSheet.tap(verdict("always", at("2026-10-09", "12:00"))))
        assertEquals(Tap.UNLOCK_SCREEN, KidLockSheet.tap(verdict("scheduled", at("2026-10-09", "21:00"))))
        assertEquals(Tap.UNLOCK_SCREEN, KidLockSheet.tap(verdict("always", at("2026-10-09", "12:00"), at("2026-10-09", "12:30").toInstant().toString())))
    }

    // Mutation: write a far-future unlock for Always => red (until must be null = the lock goes Off).
    @Test fun `locked (Always) - Unlock turns the lock off, then the durations`() {
        val s = sheet("always", at("2026-10-09", "12:00"))
        assertNull(s.unlockNow!!.until)
        assertEquals("Stays unlocked until you lock it again", s.unlockNow!!.detail)
        assertEquals(listOf("5 min", "15 min", "30 min", "1 hour", "2 hours", "1 day"), s.durations.map { it.label })
        assertFalse(s.lockAgainNow)
        assertEquals("Locked", s.status)
    }

    // Mutation: compute a duration's end when the screen is drawn => red (the Fire, vc400: 24 s lost to the PIN pad).
    @Test fun `a duration ends from the TAP, not from when the screen was drawn`() {
        val five = sheet("always", at("2026-10-09", "12:00")).durations.first()
        assertEquals(Duration.ofMinutes(5), five.duration)
        val tap = Instant.parse("2026-10-09T16:00:24Z")
        assertEquals(Instant.parse("2026-10-09T16:05:24Z"), five.until(tap))
    }

    // Mutation: make Unlock end at the window's END (7:00 AM) => red. John 10-15: "Until the next lock time".
    @Test fun `a lock the phone set to times - Unlock lasts until the next lock start`() {
        val s = sheet("scheduled", at("2026-10-09", "21:00"))
        assertEquals(at("2026-10-10", "19:30").toInstant(), s.unlockNow!!.until)
        assertEquals("Locks again at 7:30 PM tomorrow, the next lock time", s.unlockNow!!.detail)
        assertEquals("Locks again at Fri 7:30 PM, the next lock time",
            sheet("scheduled", at("2026-10-09", "21:00"), days = listOf("fri")).unlockNow!!.detail)
    }

    @Test fun `unlocked for a while - Lock again now, Unlock, and the durations to extend`() {
        val s = sheet("always", at("2026-10-09", "12:00"), until = at("2026-10-09", "12:30").toInstant().toString())
        assertTrue(s.lockAgainNow)
        assertNull(s.unlockNow!!.until)
        assertEquals(6, s.durations.size)
    }

    @Test fun `nothing locked - the screen has nothing to offer (the tap locks instead)`() {
        val s = sheet("never", at("2026-10-09", "21:00"))
        assertNull(s.unlockNow)
        assertTrue(s.durations.isEmpty())
        assertFalse(s.lockAgainNow)
    }

    @Test fun `the lock writes the stored mode values the phone uses`() {
        assertEquals(listOf("never", "scheduled", "always"), KidLockSheet.Mode.entries.map { it.wire })
        assertEquals(KidLockSheet.Mode.OFF, KidLockSheet.Mode.of("junk"))
    }
}
