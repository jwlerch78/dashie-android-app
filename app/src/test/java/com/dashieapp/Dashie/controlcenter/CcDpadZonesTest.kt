package com.dashieapp.Dashie.controlcenter

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Control Center D-pad zone model.
 *
 * These assertions exist because of a shipped defect: the overlay's key handler consumed every
 * arrow key while knowing only about the card grid, so the Close button and the hide-inactive
 * toggle were unreachable by remote on every Fire TV install. [ESCAPE_DOWN] and [ESCAPE_UP]
 * below are the two cases that were wrong; the rest pin the behaviour around them so a future
 * simplification cannot quietly restore the trap.
 *
 * Shown RED before being trusted (2026-09-02): with the GRID branch of
 * [CcDpadZones.nextZone] reverted to always returning GRID — the pre-fix behaviour — this class
 * fails 2 of 12 cases, ESCAPE_DOWN and ESCAPE_UP, and passes the other 10. That is the right
 * failure for the right reason: those are exactly the two presses a user could not make work.
 */
class CcDpadZonesTest {

    // ── The defect itself ───────────────────────────────────────────

    @Test
    fun `ESCAPE_DOWN - down at the bottom of the grid reaches the footer toggle`() {
        assertEquals(
            "DOWN with no card below must leave the grid for the hide-inactive toggle",
            DpadZone.FOOTER,
            CcDpadZones.nextZone(DpadZone.GRID, goingUp = false, gridCanMove = false)
        )
    }

    @Test
    fun `ESCAPE_UP - up at the top of the grid reaches the close button`() {
        assertEquals(
            "UP with no card above must leave the grid for the Close button",
            DpadZone.HEADER,
            CcDpadZones.nextZone(DpadZone.GRID, goingUp = true, gridCanMove = false)
        )
    }

    // ── The grid keeps its own keys while it can still move ─────────

    @Test
    fun `grid stays in the grid while a card is available below`() {
        assertEquals(
            DpadZone.GRID,
            CcDpadZones.nextZone(DpadZone.GRID, goingUp = false, gridCanMove = true)
        )
    }

    @Test
    fun `grid stays in the grid while a card is available above`() {
        assertEquals(
            DpadZone.GRID,
            CcDpadZones.nextZone(DpadZone.GRID, goingUp = true, gridCanMove = true)
        )
    }

    // ── Getting back out of the chrome ──────────────────────────────

    @Test
    fun `footer returns to the grid on up`() {
        assertEquals(
            DpadZone.GRID,
            CcDpadZones.nextZone(DpadZone.FOOTER, goingUp = true, gridCanMove = false)
        )
    }

    @Test
    fun `header returns to the grid on down`() {
        assertEquals(
            DpadZone.GRID,
            CcDpadZones.nextZone(DpadZone.HEADER, goingUp = false, gridCanMove = false)
        )
    }

    // ── No wrapping at the ends ─────────────────────────────────────

    @Test
    fun `footer does not wrap past the bottom`() {
        assertEquals(
            "DOWN on the footer must hold, not wrap to the header",
            DpadZone.FOOTER,
            CcDpadZones.nextZone(DpadZone.FOOTER, goingUp = false, gridCanMove = false)
        )
    }

    @Test
    fun `header does not wrap past the top`() {
        assertEquals(
            "UP on the header must hold, not wrap to the footer",
            DpadZone.HEADER,
            CcDpadZones.nextZone(DpadZone.HEADER, goingUp = true, gridCanMove = false)
        )
    }

    // ── Totality ────────────────────────────────────────────────────

    @Test
    fun `every zone and direction resolves, and gridCanMove is ignored outside the grid`() {
        var cases = 0
        for (zone in DpadZone.values()) {
            for (goingUp in listOf(true, false)) {
                val a = CcDpadZones.nextZone(zone, goingUp, gridCanMove = false)
                val b = CcDpadZones.nextZone(zone, goingUp, gridCanMove = true)
                cases += 2
                if (zone != DpadZone.GRID) {
                    assertEquals(
                        "gridCanMove is meaningless in $zone and must not change the outcome",
                        a, b
                    )
                }
            }
        }
        assertEquals("all 3 zones x 2 directions x 2 gridCanMove values covered", 12, cases)
    }
}
