package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Drift gate (standing rule 1): the wake listen (startSttSession) and the dialog follow-up listen
 * (cascadeReListen) are two STT listeners, and the follow-up's once marked none of these moments, so half the
 * timeline rows could not attribute their latency (Samsung vc367, 2026-10-11: the rearm row had no stt_open,
 * transcript or shown). Each STT moment must be marked in BOTH bodies.
 */
class VoiceTurnMarksSourceTest {
    private val src = File("src/main/java/com/dashieapp/Dashie/halite/voice/VoicePipelineCoordinator.kt").readText()

    private fun body(fn: String): String {
        val start = src.indexOf("private fun $fn(")
        assertTrue("$fn not found - the gate is reading the wrong file", start >= 0)
        val next = src.indexOf("\n    private fun ", start + 1).let { if (it < 0) src.length else it }
        return src.substring(start, next)
    }

    @Test fun `both STT listeners mark every STT moment`() {
        val moments = listOf("stt_open", "first_interim", "speech_end", "transcript")
        val missing = listOf("startSttSession", "cascadeReListen").flatMap { fn ->
            val b = body(fn)
            moments.filter { !b.contains("VoiceTurnMarks.mark(\"$it\"") }.map { "$fn:$it" }
        }
        assertTrue("timeline marks missing from a listener: $missing", missing.isEmpty())
    }
}
