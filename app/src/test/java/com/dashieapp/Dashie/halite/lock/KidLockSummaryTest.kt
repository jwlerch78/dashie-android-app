package com.dashieapp.Dashie.halite.lock

import com.dashieapp.Dashie.controlcenter.CardStatus
import com.dashieapp.Dashie.controlcenter.buildKidLockCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * B2 step 5 (KS): the words the Control Center row AND the kid chip show (one source, KidLockSummary), what the kid
 * lock sheet offers, and the row itself. Verdicts come from the real KidLockState, so a wording test is also a test
 * that the state it words is reachable.
 */
class KidLockSummaryTest {
    private val ny = ZoneId.of("America/New_York")
    private fun at(t: String) = ZonedDateTime.of(LocalDate.parse("2026-10-09"), LocalTime.parse(t), ny)   // a Friday
    private fun verdict(mode: String, now: ZonedDateTime, until: String = "", kid: Boolean = true) =
        KidLockState.evaluate(kid, true, mode, "19:30", "07:00", null, until, now)

    @Test
    fun `each state in words`() {
        assertEquals("Locked until 7:00 AM", KidLockSummary.of(verdict("scheduled", at("21:00")), at("21:00")))
        assertEquals("Unlocked · locks at 7:30 PM", KidLockSummary.of(verdict("scheduled", at("12:00")), at("12:00")))
        assertEquals("Locked", KidLockSummary.of(verdict("always", at("12:00")), at("12:00")))
        assertEquals("Off", KidLockSummary.of(verdict("never", at("12:00")), at("12:00")))
        assertEquals("", KidLockSummary.of(verdict("always", at("12:00"), kid = false), at("12:00")))
        assertEquals("Locked until 7:00", KidLockSummary.of(verdict("scheduled", at("21:00")), at("21:00"), use24h = true))
    }

    // Mutation: round down instead of up => red (12 min left would read 11 one second in); the chip leg pins exact 12:00.
    @Test
    fun `Unlock for reads minutes left under an hour, a time beyond it`() {
        val now = at("21:00")
        val in12 = now.plusMinutes(12).minusSeconds(1).toInstant().toString()
        assertEquals("Unlocked · 12 min left", KidLockSummary.of(verdict("scheduled", now, in12), now))
        val in2h = now.plusHours(2).toInstant().toString()
        assertEquals("Unlocked until 11:00 PM", KidLockSummary.of(verdict("scheduled", now, in2h), now))
    }

    // Mutation: show a chip while the lock is off => red (a kid would see a lock icon on an unlocked tablet).
    @Test
    fun `the chip - the mock-up's short form, and no chip when the lock is off`() {
        val now = at("21:00")
        assertEquals("🔒 until 7:00 AM", KidLockSummary.chip(verdict("scheduled", now), now))
        assertEquals("🔓 12 min left", KidLockSummary.chip(verdict("always", now, now.plusMinutes(12).toInstant().toString()), now))
        assertEquals("🔒 Locked", KidLockSummary.chip(verdict("always", now), now))
        assertEquals("", KidLockSummary.chip(verdict("scheduled", at("12:00")), at("12:00")))
        assertEquals("", KidLockSummary.chip(verdict("never", now), now))
    }

    @Test
    fun `a boundary more than a day out names the day`() {
        val v = KidLockState.evaluate(true, true, "scheduled", "19:30", "07:00", listOf("mon"), "", at("12:00"))
        assertEquals("Unlocked · locks at Mon 7:30 PM", KidLockSummary.of(v, at("12:00")))
    }

    // The sheet's choices: KidLockSheetTest.

    @Test
    fun `the Control Center row - kid tablets only, colored by state`() {
        assertNull(buildKidLockCard(verdict("always", at("12:00"), kid = false), ""))
        assertNull(buildKidLockCard(null, ""))
        assertEquals(CardStatus.ON, buildKidLockCard(verdict("always", at("12:00")), "Locked")!!.status)
        val c = buildKidLockCard(verdict("always", at("12:00"), at("12:30").toInstant().toString()), "Unlocked · 30 min left")!!
        assertEquals(CardStatus.WARN, c.status)
        assertEquals("open-kid-lock", c.action)
        assertEquals("Unlocked · 30 min left", c.summary)
        assertEquals(CardStatus.OFF, buildKidLockCard(verdict("never", at("12:00")), "Off")!!.status)
    }
}
