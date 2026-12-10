package com.dashieapp.Dashie.halite.voice.stt

import android.os.Looper
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What the tablet does with an HA STT entity that answered `SpeechResult(None, ERROR)`: the dashie_voice
 * integration flattens EVERY add-on failure (503 no payer, 402, 502, unavailable, timeout) into that
 * (dashie-voice-integration c4c2083 stt.py:88-120), and HA's /api/stt view returns it as HTTP **200**
 * `{"text": null, "result": "error"}` (homeassistant/components/stt/__init__.py:307, `self.json(asdict(result))`).
 *
 * Drives [HaSttEngineDirectProvider] — [GeminiViaHaSttProvider] posts through the SAME `postToEngine`, only its
 * entity lookup differs. Characterises TODAY's behaviour for O's (a)/(b) ruling (VH 2026-10-12).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaSttFlattenedErrorTest {
    private lateinit var server: MockWebServer
    private val events = mutableListOf<String>()

    private val listener = object : SttListener {
        override fun onSessionStarted() {}
        override fun onInterimResult(text: String) {}
        override fun onFinalResult(text: String) { events.add("final:$text") }
        override fun onNoSpeechDetected() { events.add("no_speech") }
        override fun onError(error: String, isRecoverable: Boolean) { events.add("error:recoverable=$isRecoverable") }
        override fun onSessionEnded() {}
    }

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() = server.shutdown()

    private fun drive(response: MockResponse): List<String> {
        server.enqueue(response)
        val p = HaSttEngineDirectProvider()
        runBlocking {
            p.initialize(SttConfig(haUrl = server.url("/").toString(), haToken = "t", haSttEngineId = "stt.dashie_voice_stt_gemini"))
        }
        p.startSession(listener)
        p.streamAudio(ByteArray(3200))
        p.endAudioStream()
        val deadline = System.currentTimeMillis() + 5_000
        while (events.none { it != "" } && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
        return events.toList()
    }

    @Test fun `HA's flattened ERROR (200, result=error) reads as NO SPEECH, not as an error`() {
        assertEquals(listOf("no_speech"),
            drive(MockResponse().setResponseCode(200).setBody("""{"text": null, "result": "error"}""")))
    }

    // Controls: the same instrument CAN report the other outcomes.
    @Test fun `control - a real transcript arrives as final`() {
        assertEquals(listOf("final:turn on the lights"),
            drive(MockResponse().setResponseCode(200).setBody("""{"text": "turn on the lights", "result": "success"}""")))
    }

    @Test fun `control - an HTTP failure from HA arrives as a recoverable error`() {
        assertEquals(listOf("error:recoverable=true"), drive(MockResponse().setResponseCode(503).setBody("x")))
    }
}
