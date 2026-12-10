package com.dashieapp.Dashie.halite.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the two response rules that only existed as inline comments: an empty HA response becomes
 * "I didn't understand that", and a "sorry" response is shown but never spoken (grating read aloud,
 * especially after a false wake).
 *
 * Board D-044 adds the third: when HA synthesizes the reply, the user's response-format setting
 * decides whether that audio is played. Before D-044 this lane never read the setting at all.
 */
class HaAssistResponsePlannerTest {

    @Test
    fun `a normal response is spoken by the device`() {
        val a = HaAssistResponsePlanner.plan("Turned on the lights", isCommand = true, deviceSpeaks = true, playsHaAudio = false)
        val speak = a as HaAssistResponsePlanner.Action.SpeakOnDevice
        assertEquals("Turned on the lights", speak.text)
        assertTrue("action_done must survive — a tone may replace the speech", speak.isCommand)
    }

    @Test
    fun `a sorry response is displayed, never spoken`() {
        listOf("Sorry, I couldn't understand that", "sorry", "I'm SORRY about that").forEach {
            val a = HaAssistResponsePlanner.plan(it, isCommand = false, deviceSpeaks = true, playsHaAudio = false)
            assertTrue("'$it' must not be spoken", a is HaAssistResponsePlanner.Action.DisplayOnly)
            assertEquals(it, (a as HaAssistResponsePlanner.Action.DisplayOnly).text)
        }
    }

    @Test
    fun `an empty response becomes the not-understood message`() {
        val a = HaAssistResponsePlanner.plan("", isCommand = false, deviceSpeaks = true, playsHaAudio = false)
        assertEquals(
            HaAssistResponsePlanner.NOT_UNDERSTOOD,
            (a as HaAssistResponsePlanner.Action.DisplayOnly).text,
        )
    }

    @Test
    fun `HA TTS shows the text and waits for audio`() {
        val a = HaAssistResponsePlanner.plan("It is 72 degrees", isCommand = false, deviceSpeaks = false, playsHaAudio = true)
        assertEquals("It is 72 degrees", (a as HaAssistResponsePlanner.Action.AwaitHaAudio).text)
    }

    @Test
    fun `HA TTS with an empty response still shows the fallback`() {
        val a = HaAssistResponsePlanner.plan("", isCommand = false, deviceSpeaks = false, playsHaAudio = true)
        assertEquals(
            HaAssistResponsePlanner.NOT_UNDERSTOOD,
            (a as HaAssistResponsePlanner.Action.AwaitHaAudio).text,
        )
    }

    @Test
    fun `the sorry rule does not apply when HA is synthesizing`() {
        // HA already generated the audio; suppressing it here would strand the turn waiting for a
        // tts-end we deliberately ignored.
        val a = HaAssistResponsePlanner.plan("Sorry, no", isCommand = false, deviceSpeaks = false, playsHaAudio = true)
        assertTrue(a is HaAssistResponsePlanner.Action.AwaitHaAudio)
    }

    // ── D-044: the setting reaches the HA-synthesized lane ──────────────────────

    @Test
    fun `HA TTS with reading turned off does NOT wait for HA's audio`() {
        // The reported defect: "display only" / "silent" and he still hears the reply, because
        // this branch returned AwaitHaAudio unconditionally.
        val a = HaAssistResponsePlanner.plan("It is 72 degrees", isCommand = false, deviceSpeaks = false, playsHaAudio = false)
        assertTrue("expected DisplayOnly, got ${a.javaClass.simpleName}", a is HaAssistResponsePlanner.Action.DisplayOnly)
        assertEquals("It is 72 degrees", (a as HaAssistResponsePlanner.Action.DisplayOnly).text)
    }

    @Test
    fun `HA TTS with reading off and an empty response still completes via DisplayOnly`() {
        // DisplayOnly is the action that ends the turn locally. Anything that waits for audio
        // here would hang the turn in SPEAKING, since the audio is never played.
        val a = HaAssistResponsePlanner.plan("", isCommand = false, deviceSpeaks = false, playsHaAudio = false)
        assertEquals(HaAssistResponsePlanner.NOT_UNDERSTOOD, (a as HaAssistResponsePlanner.Action.DisplayOnly).text)
    }

    @Test
    fun `playsHaAudio - only when HA synthesizes AND the user wants it read`() {
        assertTrue(HaAssistResponsePlanner.playsHaAudio(deviceSpeaks = false, readsAloud = true))
        assertFalse(HaAssistResponsePlanner.playsHaAudio(deviceSpeaks = false, readsAloud = false))
        assertFalse(HaAssistResponsePlanner.playsHaAudio(deviceSpeaks = true, readsAloud = true))
        assertFalse(HaAssistResponsePlanner.playsHaAudio(deviceSpeaks = true, readsAloud = false))
    }

    @Test
    fun `the plan waits for HA audio exactly when the turn's gate will play it`() {
        // Composes the real sequence: HaVoiceService decides playsHaAudio at turn START (that
        // value gates onTtsEnd) and hands the same value to plan() at intent END. If the plan
        // ever waits for audio the gate will not play, the turn hangs in SPEAKING; if it ends the
        // turn while the gate plays audio, the D-044 symptom is back.
        for (deviceSpeaks in listOf(true, false)) for (readsAloud in listOf(true, false))
            for (response in listOf("", "hello", "sorry")) {
                val gate = HaAssistResponsePlanner.playsHaAudio(deviceSpeaks, readsAloud)
                val waits = HaAssistResponsePlanner.plan(response, false, deviceSpeaks, gate) is
                    HaAssistResponsePlanner.Action.AwaitHaAudio
                assertEquals(
                    "deviceSpeaks=$deviceSpeaks readsAloud=$readsAloud response='$response'",
                    gate, waits,
                )
            }
    }

    @Test
    fun `the device lane is unchanged - NativeResponseTts owns that gate`() {
        // Scope pin: on the device-TTS lane the router already skips speech for display_only and
        // none (NativeResponseTts.speak) and fires onDone, so the turn ends. Re-deciding it here
        // would be a second copy of that rule.
        val readOff = HaAssistResponsePlanner.playsHaAudio(deviceSpeaks = true, readsAloud = false)
        val a = HaAssistResponsePlanner.plan("hello", isCommand = false, deviceSpeaks = true, playsHaAudio = readOff)
        assertTrue(a is HaAssistResponsePlanner.Action.SpeakOnDevice)
    }

    // ── Source pin: HaVoiceService actually uses the decision ───────────────────
    //
    // ⚠️ Every leg above passes while the device still plays the audio, if onTtsEnd keeps gating
    // on `!effectiveLocalTts`. Pins the CALL and the CONDITION, not a symbol that a comment or a
    // log line could satisfy (traps doc, 9b).

    @Test
    fun `HaVoiceService gates HA audio on the planner, not on effectiveLocalTts`() {
        val src = java.io.File("src/main/java/com/dashieapp/Dashie/halite/voice/HaVoiceService.kt")
        assertTrue("expected to find ${src.absolutePath}", src.exists())
        val body = src.readText()

        val turnStart = body.substringAfter("private fun planAndStartTurn()").substringBefore("\n    private fun ")
        assertTrue(
            "planAndStartTurn must decide HA audio via HaAssistResponsePlanner.playsHaAudio( (D-044)",
            turnStart.contains("HaAssistResponsePlanner.playsHaAudio(")
        )

        val ttsEnd = body.substringAfter("onTtsEnd = {").substringBefore("\n            }")
        // Code only: the line's own comment NAMES `!effectiveLocalTts` to explain the fix.
        val condition = ttsEnd.lines().first { it.trim().startsWith("if (") }.substringBefore("//")
        assertTrue("onTtsEnd must gate on playHaAudioThisTurn; was: $condition", condition.contains("playHaAudioThisTurn"))
        assertFalse("onTtsEnd must not gate on !effectiveLocalTts any more; was: $condition", condition.contains("!effectiveLocalTts"))

        // The plan must get the STORED decision, never a fresh read of the setting mid-turn.
        val present = body.substringAfter("private fun presentHaResponse(").substringBefore("\n    }")
        val planCall = present.lines().first { it.contains("HaAssistResponsePlanner.plan(") }.substringBefore("//")
        assertTrue("presentHaResponse must pass playHaAudioThisTurn to plan(); was: $planCall", planCall.contains("playHaAudioThisTurn)"))
    }
}
