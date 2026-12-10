package com.dashieapp.Dashie.halite.voice.stt

import android.os.Looper
import com.dashieapp.Dashie.halite.voice.stt.GeminiSttRelay.Outcome
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The tablet half of HV's STT relay (dashie-voice-integration dd315c4; contract from HV 2026-10-12). Makes Gemini via
 * HA DIAGNOSABLE: the add-on's reason reaches the tablet instead of HA's flattened `result: error`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GeminiSttRelayTest {

    // ── classify: every reply in HV's contract ──

    @Test fun `classify - each relay reply maps to one outcome, and none of them is a retry`() {
        assertEquals(Outcome.Text("hi"), GeminiSttRelay.classify(200, true, """{"text":"hi"}"""))
        assertEquals(Outcome.Fail("insufficient_credits", "insufficient_credits"),
            GeminiSttRelay.classify(402, true, """{"error":"insufficient_credits"}"""))
        assertEquals(Outcome.Fail("gemini_stt_no_key", GeminiSttRelay.NO_KEY_MESSAGE),
            GeminiSttRelay.classify(503, true, """{"error":"gemini_stt_no_key"}"""))
        // Same status, other key: 503 + `reason` is the RELAY (never sent); 503 + `error` is the ADD-ON. Route on the key.
        assertEquals(Outcome.Fail("addon_unavailable", GeminiSttRelay.ADDON_UNAVAILABLE_MESSAGE),
            GeminiSttRelay.classify(503, true, """{"reason":"addon_unavailable"}"""))
        assertEquals(Outcome.Fail("addon_outcome_unknown", GeminiSttRelay.OUTCOME_UNKNOWN_MESSAGE),
            GeminiSttRelay.classify(504, true, """{"reason":"addon_outcome_unknown"}"""))
        assertEquals("relay_502_stt_engine_error",
            (GeminiSttRelay.classify(502, true, """{"error":"stt_engine_error"}""") as Outcome.Fail).code)
    }

    @Test fun `the no-key sentence is John's approved copy, verbatim`() {
        assertEquals("Add a Gemini key in Dashie → API Keys, or sign in to use credits.", GeminiSttRelay.NO_KEY_MESSAGE)
    }

    @Test fun `classify - the header decides relay vs older integration, not the status`() {
        assertEquals(Outcome.RelayMissing, GeminiSttRelay.classify(404, false, "Not Found"))
        assertTrue("a 404 WITH the header is the relay answering", GeminiSttRelay.classify(404, true, "{}") is Outcome.Fail)
        assertEquals("HA itself (401, no header) is an error, never an older-integration fallback",
            Outcome.Fail("ha_http_401", "HA STT relay HTTP 401"), GeminiSttRelay.classify(401, false, "401"))
    }

    // ── the provider, against a fake HA ──

    private lateinit var server: MockWebServer
    private val events = mutableListOf<String>()
    private val listener = object : SttListener {
        override fun onSessionStarted() {}
        override fun onInterimResult(text: String) {}
        override fun onFinalResult(text: String) { events.add("final:$text") }
        override fun onNoSpeechDetected() { events.add("no_speech") }
        override fun onError(error: String, isRecoverable: Boolean) { events.add("error:$error|recoverable=$isRecoverable") }
        override fun onSessionEnded() {}
    }

    @Before fun setUp() { GeminiViaHaSttProvider.relayMissing = false; server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown(); GeminiViaHaSttProvider.relayMissing = false }

    private val relay = { code: Int, body: String -> MockResponse().setResponseCode(code).addHeader(GeminiSttRelay.HEADER, "1").setBody(body) }

    private fun turn(p: GeminiViaHaSttProvider): String? {
        events.clear()
        p.startSession(listener); p.streamAudio(ByteArray(3200)); p.endAudioStream()
        val deadline = System.currentTimeMillis() + 8_000
        while (events.isEmpty() && System.currentTimeMillis() < deadline) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        return events.singleOrNull()
    }

    private fun provider() = GeminiViaHaSttProvider(null).also {
        runBlocking { it.initialize(SttConfig(haUrl = server.url("/").toString().trimEnd('/'), haToken = "tok")) }
    }

    @Test fun `relay 200 - the transcript, posted as a canonical WAV to the relay with the HA token`() {
        server.enqueue(relay(200, """{"text":"turn on the lights"}"""))
        assertEquals("final:turn on the lights", turn(provider()))
        val r = server.takeRequest()
        assertEquals(GeminiSttRelay.PATH, r.path)
        assertEquals("Bearer tok", r.getHeader("Authorization"))
        assertTrue(r.getHeader("Content-Type")!!.startsWith("audio/wav"))
        val wav = r.body.readByteArray()
        assertEquals("RIFF", String(wav, 0, 4)); assertEquals(44 + 3200, wav.size)
    }

    @Test fun `402 - the existing out-of-credits code, terminal`() {
        server.enqueue(relay(402, """{"error":"insufficient_credits"}"""))
        assertEquals("error:insufficient_credits|recoverable=false", turn(provider()))
    }

    @Test fun `504 outcome unknown - an error naming the cause, and exactly ONE request (never retried)`() {
        server.enqueue(relay(504, """{"reason":"addon_outcome_unknown"}"""))
        assertEquals("error:${GeminiSttRelay.OUTCOME_UNKNOWN_MESSAGE}|recoverable=false", turn(provider()))
        assertEquals(1, server.requestCount)
    }

    /** CONTROL (O): an older integration. Without it, "the relay reports reasons" is unfalsifiable here, because every
     *  other leg runs the new path. Falls back to the entity: registry lookup fails (no WS) → default entity id →
     *  HA's flattened 200 `result: error` → the S2 visible error. And the detect is cached for the process. */
    @Test fun `CONTROL - no relay (404, no header) - falls back to the STT entity, flattened, then stops probing`() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("404: Not Found"))          // relay route absent
        server.enqueue(MockResponse().setResponseCode(500))                                    // registry WS refused
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text": null, "result": "error"}"""))
        val p = provider()
        assertEquals("error:Gemini speech-to-text failed on Home Assistant|recoverable=true", turn(p))
        assertEquals(GeminiSttRelay.PATH, server.takeRequest().path)
        assertEquals("/api/websocket", server.takeRequest().path)
        assertEquals("/api/stt/${GeminiViaHaSttProvider.DEFAULT_ENTITY_ID}", server.takeRequest().path)
        assertTrue(GeminiViaHaSttProvider.relayMissing)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text": "hello", "result": "success"}"""))
        assertEquals("final:hello", turn(p))
        assertEquals("second turn: straight to the cached entity, no relay probe",
            "/api/stt/${GeminiViaHaSttProvider.DEFAULT_ENTITY_ID}", server.takeRequest().path)
    }
}
