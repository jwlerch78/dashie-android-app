package com.dashieapp.Dashie.halite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Board D-027 — the light-wake BASELINE lifecycle, not the arithmetic.
 *
 * 🔴 **WHY THIS FILE EXISTS, AND WHY THE EXISTING LEGS DID NOT CATCH IT.** `LightWakeRule.delta`
 * and `wakes` were already shared and already tested — every one of those legs passed while the
 * feature was broken on the device, because they hand the function two numbers and check the
 * answer. **The two callers only ever diverged along TIME**, which no leg drove: the wake path
 * re-anchored its resting level after each wake, the calibration dialog anchored once and never
 * again, and after the first cover/uncover the graph parked at a constant false offset just under
 * the threshold (John, 2026-09-22: *"now it's level below the 5 lux level. right below it."*).
 *
 * A suite can be entirely green about the wrong AXIS. These legs move the clock.
 */
class LightWakeTrackerTest {

    private val threshold = 5f

    @Test
    fun `the first sample anchors and decides nothing`() {
        val t = LightWakeRule.Tracker()
        assertNull("the first reading establishes the room's level; it cannot be a wake", t.observe(40f, threshold))
        assertEquals(40f, t.restingLux, 0.001f)
    }

    @Test
    fun `THE SYMPTOM — after a crossing the trace returns to zero, it does not park at an offset`() {
        // Exactly what a user does while calibrating: let it settle, cover the sensor, uncover it,
        // then hold still. The broken dialog measured every later sample against the ORIGINAL
        // resting level, so "holding still at a new light level" read as a permanent constant.
        val t = LightWakeRule.Tracker()
        t.observe(40f, threshold)                       // anchor at 40
        val covered = t.observe(4f, threshold)!!        // hand over the sensor: |4-40| = 36
        assertTrue("a 36 lux drop must cross a 5 lux bar", covered.crossed)

        // Now hold still at the new level. Three samples, all the same.
        repeat(3) {
            val held = t.observe(4f, threshold)!!
            assertEquals(
                "a still room must read ZERO change. Parking at 36 is the bug: the user would be " +
                    "picking a threshold against an offset that the wake path would never produce.",
                0f, held.delta, 0.001f
            )
            assertFalse(held.crossed)
        }
    }

    @Test
    fun `sub-threshold drift does NOT re-anchor, so slow creep still accumulates into a wake`() {
        // The counter-example that stops the fix from going too far: if every sample re-anchored,
        // a person walking up slowly would never cross, because the baseline would chase them.
        val t = LightWakeRule.Tracker()
        t.observe(40f, threshold)
        assertFalse(t.observe(42f, threshold)!!.crossed)   // +2, no crossing
        assertEquals("baseline must NOT follow a sub-threshold reading", 40f, t.restingLux, 0.001f)
        assertTrue("+6 from the ORIGINAL resting level crosses", t.observe(46f, threshold)!!.crossed)
    }

    @Test
    fun `reset re-establishes on the next sample — the screen-dim path`() {
        val t = LightWakeRule.Tracker()
        t.observe(40f, threshold)
        t.reset()
        assertNull(t.observe(300f, threshold))
        assertEquals("a dim starts fresh; a 300 lux room is not a wake", 300f, t.restingLux, 0.001f)
    }

    @Test
    fun `the strictly-greater boundary is preserved`() {
        val t = LightWakeRule.Tracker()
        t.observe(40f, threshold)
        assertFalse("delta exactly == threshold does not wake", t.observe(45f, threshold)!!.crossed)
        assertTrue(t.observe(45.1f, threshold)!!.crossed)
    }

    // ── the structural leg: the one that would have caught the original bug ──────────────────

    @Test
    fun `🔒 neither caller keeps a baseline of its own`() {
        // The behavioural legs above all pass against a SINGLE Tracker. They cannot see a caller
        // that quietly reintroduces its own resting level — which is precisely what shipped. This
        // leg reads the two call sites and fails if either one holds light-baseline state again.
        val roots = listOf(
            "src/main/java/com/dashieapp/Dashie/halite/MotionWakeManager.kt",
            "src/main/java/com/dashieapp/Dashie/halite/sidebar/LightWakeCalibrationDialog.kt"
        )
        for (rel in roots) {
            val f = File(rel)
            assertTrue("call site not found — this leg is anchored to $rel and must be re-anchored, not deleted", f.exists())
            val src = f.readText()
            // A private baseline is the shape: `var <something>Lux/LightLevel = ...` outside the rule.
            val offender = Regex("""var\s+\w*(?:[Ll]ightLevel|[Rr]estingLux)\s*[:=]""").find(src)
            assertNull(
                "$rel holds its own light baseline (`${offender?.value}`). Sharing delta()/wakes() " +
                    "while duplicating the resting level is the exact defect this file was written " +
                    "for: the arithmetic agrees and the state drifts. Drive LightWakeRule.Tracker.",
                offender
            )
            assertTrue(
                "$rel must drive the shared tracker",
                src.contains("LightWakeRule.Tracker()") || src.contains("lightTracker")
            )
        }
    }
}
