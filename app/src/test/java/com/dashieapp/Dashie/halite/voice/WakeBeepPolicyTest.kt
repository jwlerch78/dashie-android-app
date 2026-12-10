package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * D-274 — the wake-beep truth table, and a gate on the ONE behavior John overrode us on.
 *
 * ✅ Unlike the repo's other policy tests, most of this is BEHAVIORAL, not source-reading:
 * [WakeBeepPolicy] was deliberately built with no Context and no MediaPlayer precisely so the
 * decision could be called directly. The source-reading leg at the end exists only for a
 * property no behavioral test can express — the ABSENCE of a fourth suppression.
 */
class WakeBeepPolicyTest {

    // ── The truth table: three suppressions and one play ────────────────────

    @Test
    fun `enabled, unmuted, audible - plays the beep at the given volume`() {
        val out = WakeBeepPolicy.decide(enabled = true, micMuted = false, volume = 0.4f)
        assertEquals(WakeBeepPolicy.Outcome.Play(WakeBeepPolicy.WAKE_BEEP_SOUND, 0.4f), out)
    }

    @Test
    fun `disabled - skips, and says so`() {
        assertEquals(
            WakeBeepPolicy.Outcome.Skip("disabled"),
            WakeBeepPolicy.decide(enabled = false, micMuted = false, volume = 0.4f)
        )
    }

    @Test
    fun `muted mic - skips`() {
        // John, 2026-10-16, asked whether a wake heard while the mic is MUTED should beep:
        // "No - it shouldn't". A beep promises "I'm listening" and nothing follows it.
        assertEquals(
            WakeBeepPolicy.Outcome.Skip("muted"),
            WakeBeepPolicy.decide(enabled = true, micMuted = true, volume = 0.4f)
        )
    }

    @Test
    fun `volume zero - skips rather than claiming it played`() {
        // O's review condition: `WAKEBEEP: played` must never be loggable for a beep nobody
        // can hear, or the log reports success on exactly the devices where it failed.
        assertEquals(
            WakeBeepPolicy.Outcome.Skip("volume-zero"),
            WakeBeepPolicy.decide(enabled = true, micMuted = false, volume = 0f)
        )
    }

    // ── Controls that CAN fail ──────────────────────────────────────────────

    @Test
    fun `the volume is passed through, not hardwired`() {
        // A constant here would be invisible in every other leg: the beep would play, the log
        // would say `played`, and it would be at the wrong level forever.
        assertEquals(
            WakeBeepPolicy.Outcome.Play(WakeBeepPolicy.WAKE_BEEP_SOUND, 0.1f),
            WakeBeepPolicy.decide(enabled = true, micMuted = false, volume = 0.1f)
        )
        assertEquals(
            WakeBeepPolicy.Outcome.Play(WakeBeepPolicy.WAKE_BEEP_SOUND, 0.9f),
            WakeBeepPolicy.decide(enabled = true, micMuted = false, volume = 0.9f)
        )
    }

    @Test
    fun `the four cases are four DIFFERENT answers - fails if the policy is hardwired`() {
        val play = WakeBeepPolicy.decide(enabled = true, micMuted = false, volume = 0.4f)
        val off = WakeBeepPolicy.decide(enabled = false, micMuted = false, volume = 0.4f)
        val mute = WakeBeepPolicy.decide(enabled = true, micMuted = true, volume = 0.4f)
        val zero = WakeBeepPolicy.decide(enabled = true, micMuted = false, volume = 0f)
        val all = listOf(play, off, mute, zero)
        assertEquals("the four inputs must produce four distinct outcomes", 4, all.toSet().size)
        assertNotEquals(play, off)
    }

    @Test
    fun `an off feature reads as off, even when it would also be muted and silent`() {
        // Precedence matters for the operator reading the log: someone who never turned the
        // feature on should see `reason=disabled`, not a mute or volume explanation that
        // sends them to look at the wrong setting.
        assertEquals(
            WakeBeepPolicy.Outcome.Skip("disabled"),
            WakeBeepPolicy.decide(enabled = false, micMuted = true, volume = 0f)
        )
    }

    // ── The gate on John's override ─────────────────────────────────────────

    @Test
    fun `there are exactly THREE suppressions - a re-wake mid-turn must still beep`() {
        val raw = File("src/main/java/com/dashieapp/Dashie/halite/voice/WakeBeepPolicy.kt")
        assertTrue("WakeBeepPolicy.kt not found at ${raw.absolutePath}", raw.exists())

        // 🔴 COMMENTS MUST BE STRIPPED FIRST, and this is not hypothetical bookkeeping: the
        // file's own KDoc contains the words "turn-active" and "Skip", in the very comment
        // that forbids a fourth suppression. Grepping the raw text would match the
        // prohibition and report the violation it was written to prevent. (Same trap that
        // broke ScreenOffPersistedOutcomesTest on its first run.)
        val code = stripComments(raw.readText())

        // Control that CAN fail: if the stripper over-matched and ate the body, every count
        // below would read 0 and this test would pass while measuring nothing.
        assertTrue("stripper ate the source - the counts below would be meaningless",
            code.contains("fun decide"))

        val skips = Regex("""Outcome\.Skip\(""").findAll(code).count()
        assertEquals(
            "D-274: John, 2026-10-16, chose \"Beep every time it hears the wake word\" — " +
                "OVERRIDING the recommendation to beep only on a wake that starts a turn. " +
                "A fourth suppression here (turn-active, cooldown, debounce, anything) " +
                "reverses HIS decision, not ours. If a new suppression is genuinely wanted, " +
                "it needs his word first, then this number.",
            3, skips
        )

        // And they are the three we think they are, so renaming one doesn't slip past a count.
        listOf("disabled", "muted", "volume-zero").forEach {
            assertTrue("missing the `$it` suppression", code.contains("Outcome.Skip(\"$it\")"))
        }

        // `decide` takes no turn/dialog/session state at all — there is nothing to suppress ON.
        val sig = Regex("""fun decide\(([^)]*)\)""").find(code)?.groupValues?.get(1) ?: ""
        assertEquals("decide() must take exactly 3 parameters; it takes: $sig",
            3, sig.split(",").count { it.isNotBlank() })
        listOf("turn", "active", "dialog", "session", "cooldown").forEach {
            assertTrue("decide() must not take `$it` state: $sig",
                !sig.lowercase().contains(it))
        }
    }

    // Removes block and line comments. Deliberately simple — the file has no string literal
    // containing a comment opener, and the control above fails loudly if this over-matches.
    // (This is a LINE comment on purpose: Kotlin block comments NEST, so a KDoc that quotes a
    // block-comment opener opens a nested comment and swallows the rest of the file. Cost 8 s.)
    private fun stripComments(src: String): String =
        src.replace(Regex("""/\*[\s\S]*?\*/"""), "")
            .lines().joinToString("\n") { it.substringBefore("//") }
}
