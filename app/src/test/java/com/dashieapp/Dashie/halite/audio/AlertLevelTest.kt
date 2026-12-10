package com.dashieapp.Dashie.halite.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [AlertLevel] is the single stored truth for how loud Dashie's alerts are, and three of its
 * properties are load-bearing rules rather than data. Each is pinned here because each is the kind
 * of thing a later reader would "simplify".
 */
class AlertLevelTest {

    // ── The rule the whole type exists to protect ────────────────────────────────────────────

    /**
     * 🔴 John, 2026-09-23: *"off for a timer is just quiet."* A camera chime is ambient and may be
     * silenced; a timer alarm was asked for by a person and is time-critical, so OFF collapses to
     * QUIET rather than to silence.
     *
     * ⚠️ The failure this guards is SILENT: a timer that never rings looks like a timer that was
     * never set. Nothing on screen would say the alarm had been suppressed.
     */
    @Test
    fun `a timer alarm is never silent, even when alerts are off`() {
        assertEquals(AlertLevel.QUIET, AlertLevel.OFF.forTimerAlarm())
        assertTrue(
            "OFF.forTimerAlarm() must be audible",
            AlertLevel.OFF.forTimerAlarm().amplitude > 0f
        )
    }

    @Test
    fun `forTimerAlarm leaves every audible level alone`() {
        for (level in listOf(AlertLevel.QUIET, AlertLevel.NORMAL, AlertLevel.LOUD)) {
            assertEquals(level, level.forTimerAlarm())
        }
    }

    /** A chime, unlike an alarm, genuinely goes silent — the two must not converge. */
    @Test
    fun `OFF is silent for anything that is not a timer alarm`() {
        assertEquals(0f, AlertLevel.OFF.amplitude, 0.0001f)
        assertNotEquals(AlertLevel.OFF.amplitude, AlertLevel.OFF.forTimerAlarm().amplitude)
    }

    // ── Behaviour that must not change for existing devices ──────────────────────────────────

    /**
     * NORMAL must stay at the old `alertVolume` default, or every device that has never touched
     * the control gets quieter or louder on upgrade without asking.
     */
    @Test
    fun `NORMAL is the pre-existing default amplitude`() {
        assertEquals(0.40f, AlertLevel.NORMAL.amplitude, 0.0001f)
        assertEquals(AlertLevel.NORMAL, AlertLevel.DEFAULT)
    }

    @Test
    fun `levels get louder in order`() {
        assertTrue(AlertLevel.OFF.amplitude < AlertLevel.QUIET.amplitude)
        assertTrue(AlertLevel.QUIET.amplitude < AlertLevel.NORMAL.amplitude)
        assertTrue(AlertLevel.NORMAL.amplitude < AlertLevel.LOUD.amplitude)
    }

    // ── The bell's cycle ─────────────────────────────────────────────────────────────────────

    @Test
    fun `tapping cycles through every level and returns to the start`() {
        var level = AlertLevel.OFF
        val seen = mutableListOf(level)
        repeat(AlertLevel.entries.size) {
            level = AlertLevel.next(level)
            seen.add(level)
        }
        assertEquals(
            listOf(
                AlertLevel.OFF, AlertLevel.QUIET, AlertLevel.NORMAL, AlertLevel.LOUD, AlertLevel.OFF
            ),
            seen
        )
        assertEquals("the cycle must visit every level", AlertLevel.entries.size, seen.distinct().size)
    }

    // ── The legacy float seam ────────────────────────────────────────────────────────────────

    /**
     * `alertVolume` is a float VIEW of the level, written by the HA config blob, a camera bridge
     * delegate and two wiring sites. Round-tripping must be stable, or a remote write followed by
     * a read would drift the level a step at a time.
     */
    @Test
    fun `every level survives a round trip through the legacy float`() {
        for (level in AlertLevel.entries) {
            assertEquals(level, AlertLevel.nearest(level.amplitude))
        }
    }

    /** An explicit remote mute must stay a mute, not round up to the nearest audible level. */
    @Test
    fun `zero maps to OFF rather than the nearest audible level`() {
        assertEquals(AlertLevel.OFF, AlertLevel.nearest(0f))
        assertEquals(AlertLevel.OFF, AlertLevel.nearest(-1f))
        assertNotEquals(AlertLevel.OFF, AlertLevel.nearest(0.01f))
    }

    @Test
    fun `an unrecognised stored value falls back to the default rather than throwing`() {
        assertEquals(AlertLevel.DEFAULT, AlertLevel.fromStorage(null))
        assertEquals(AlertLevel.DEFAULT, AlertLevel.fromStorage(""))
        assertEquals(AlertLevel.DEFAULT, AlertLevel.fromStorage("VERY_LOUD"))
        assertEquals(AlertLevel.LOUD, AlertLevel.fromStorage("LOUD"))
    }
}
