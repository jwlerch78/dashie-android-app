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
 * A4 Part 1 (KS 10-11): the tablet warns a parent when the kid lock is in use and "Display over other apps" is off.
 * Verdicts come from the real KidLockState, so every reason tested here is one the lock can actually be in.
 * Mutation: drop `!canDraw` from needsOverlay (warn even when granted) => the granted legs go red.
 */
class KidLockOverlayNeedTest {
    // These legs pin a build that CAN be granted the overlay; the store build's answer is its own leg below.
    private val beforeGrantable = KidLockOverlayNeed.overlayGrantable
    @org.junit.Before fun grantable() { KidLockOverlayNeed.overlayGrantable = true }
    @org.junit.After fun restore() { KidLockOverlayNeed.overlayGrantable = beforeGrantable }

    // D-A (John 10-23): the Kids store build does not declare the overlay, so it never asks for it. Mutation: drop the
    // overlayGrantable term -> this reds. CONTROL: the same inputs warn when grantable (the legs above).
    @Test fun `store build - never asks for an overlay it cannot be granted`() {
        KidLockOverlayNeed.overlayGrantable = false
        listOf("always", "schedule", "outside-window", "unlock-for").forEach {
            assertEquals(it, false, KidLockOverlayNeed.needsOverlay(it, canDraw = false))
        }
    }
    private val ny = ZoneId.of("America/New_York")
    private fun at(t: String) = ZonedDateTime.of(LocalDate.parse("2026-10-09"), LocalTime.parse(t), ny)
    private fun v(mode: String, now: ZonedDateTime = at("12:00"), until: String = "", kid: Boolean = true) =
        KidLockState.evaluate(kid, true, mode, "19:30", "07:00", null, until, now)

    @Test
    fun `warns only while the lock is in use and the permission is off`() {
        val inUse = listOf(v("always"), v("scheduled", at("21:00")), v("scheduled", at("12:00")),
            v("always", until = at("12:30").toInstant().toString()))
        assertEquals(listOf("always", "schedule", "outside-window", "unlock-for"), inUse.map { it.reason })
        inUse.forEach { assertEquals(it.reason, true, KidLockOverlayNeed.needsOverlay(it.reason, canDraw = false)) }
        inUse.forEach { assertEquals(it.reason, false, KidLockOverlayNeed.needsOverlay(it.reason, canDraw = true)) }
        // Lock not in use: no warning even with the permission off (Advanced › Permissions shows it).
        val notInUse = listOf(v("never"), v("always", kid = false), v("scheduled").copy(reason = "bad-schedule"))
        notInUse.forEach { assertEquals(it.reason, false, KidLockOverlayNeed.needsOverlay(it.reason, canDraw = false)) }
        assertEquals(false, KidLockOverlayNeed.needsOverlay(null, canDraw = false))
    }

    @Test
    fun `the Control Center row turns WARN and says why, and only then`() {
        val warned = buildKidLockCard(v("always"), "Locked", canDraw = false)!!
        assertEquals(listOf(CardStatus.WARN, KidLockOverlayNeed.WARNING, "open-kid-lock"), listOf(warned.status, warned.summary, warned.action))
        assertEquals(CardStatus.ON, buildKidLockCard(v("always"), "Locked", canDraw = true)!!.status)       // control: granted
        assertEquals(CardStatus.OFF, buildKidLockCard(v("never"), "Off", canDraw = false)!!.status)         // control: lock off
        assertNull(buildKidLockCard(v("always", kid = false), "", canDraw = false))                          // not a kid tablet
    }

    // Mutation: drop the NO_ACCESS check in buildKidLockCard => red. No cohort, no Control Center row.
    @Test fun `no Control Center kid lock row without access`() {
        val v = KidLockState.evaluate(true, false, "always", "", "", null, "", java.time.ZonedDateTime.now())
        assertEquals(null, buildKidLockCard(v, "", canDraw = true))
    }
}
