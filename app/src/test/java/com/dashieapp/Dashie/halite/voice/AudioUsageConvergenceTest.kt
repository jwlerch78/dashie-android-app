package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Every audio path must play on the **media** stream, so the volume rocker controls it.
 *
 * ## 🔴 The field bug this closes (row 159, GitHub dashie-android-app#2)
 * An external beta tester on a Lenovo ThinkSmart View reported HA-Assist TTS playing at **max
 * device volume** while the confirmation tone honoured its setting. Cause: `HaTtsPlayer` used
 * `USAGE_ASSISTANT`, which routes to **STREAM_ASSISTANT** — a stream the user CANNOT adjust with
 * the volume rocker, whose default varies by device (max on his, and **0** on a Samsung SM-X200,
 * where the same line made TTS silent instead). Same defect, opposite symptom, both un-fixable
 * by the user.
 *
 * ## Why a test and not just a fix
 * It was the **last** `USAGE_ASSISTANT` in the tree. Thirteen other audio paths — every other TTS
 * client, the alert chimes, the music player, the AEC3 realtime path — had already converged on
 * `USAGE_MEDIA`, some of them carrying a comment explaining exactly why. `HaTtsPlayer` was simply
 * missed, and nothing noticed for as long as it took a stranger to report it. A convergence that
 * nothing asserts is a convergence that drifts back the next time someone adds a player.
 *
 * ⚠️ Matches the `.setUsage(...)` CALL, never the bare token: three files discuss
 * `USAGE_ASSISTANT` in prose precisely to explain why they do not use it, and a scan that matched
 * the word would fail on the very comments that document the rule.
 */
class AudioUsageConvergenceTest {

    private fun mainSrc(): File {
        for (p in listOf("src/main/java", "app/src/main/java", "../app/src/main/java")) {
            val f = File(p)
            if (f.isDirectory) return f
        }
        fail("BLIND: cannot locate app/src/main/java from ${File("").absolutePath} — nothing was scanned, which is NOT a pass")
        error("unreachable")
    }

    private fun kotlinFiles(): List<File> =
        mainSrc().walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun noAudioPathPlaysOnTheAssistantStream() {
        val files = kotlinFiles()
        // BLIND guard: prove the scan can see audio-usage call sites at all before concluding
        // that it found no bad ones. A green from a scan that matched nothing is the failure
        // mode this repo keeps shipping.
        val mediaUsers = files.filter {
            it.readText().contains(".setUsage(AudioAttributes.USAGE_MEDIA)")
        }
        assertTrue(
            "BLIND: scanned ${files.size} Kotlin file(s) and found ZERO " +
                ".setUsage(AudioAttributes.USAGE_MEDIA) call sites — the builder shape moved, so " +
                "this test could not have detected a bad one either. NOT a pass.",
            mediaUsers.size >= 5
        )

        val offenders = files.filter {
            it.readText().contains(".setUsage(AudioAttributes.USAGE_ASSISTANT)")
        }.map { it.name }

        assertTrue(
            "These play on STREAM_ASSISTANT, which the user cannot adjust with the volume " +
                "rocker — it defaults to MAX on some devices and 0 (silent) on others: " +
                "$offenders. Use USAGE_MEDIA, as every other audio path in this tree does. " +
                "Row 159 shipped this to an external beta tester.",
            offenders.isEmpty()
        )
    }
}
