package com.dashieapp.Dashie.halite.voice.tts

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * The router WALKS the ladder (TtsLadder): a rung that cannot speak hands the reply to the next, and Ruling A
 * (John 10-12) holds: after a key failure that is not the key's fault, no credits rung speaks. HA is a
 * MockWebServer; the credits edge fns are the test seam (never the real Supabase). Every "skipped" leg has a
 * control where the same rung IS reached.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudTtsLadderWalkTest {
    private lateinit var server: MockWebServer
    private lateinit var router: CloudTtsRouter
    private val credits = mutableListOf<TtsLadder.Rung.Credits>()
    private var creditsReply: Int? = null   // null = credits speak; else they fail with this code

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        router = CloudTtsRouter(ctx, HalitePreferences(ctx), { null }, {}, { null })
        router.creditsSpeakerForTest = { rung, onStart, onFail, onDone ->
            credits += rung
            creditsReply?.let(onFail) ?: run { onStart(); onDone() }
        }
    }
    @After fun tearDown() { router.stop(); server.shutdown() }

    private fun ha() = server.url("/").toString().trimEnd('/')
    private fun reply(code: Int, body: String) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    /** Returns (source, engine) of whatever spoke. */
    private fun run(block: (onStart: (String, String) -> Unit, onDone: () -> Unit) -> Unit): Pair<String, String>? {
        var spoke: Pair<String, String>? = null
        var done = false
        block({ s, e -> spoke = s to e }, { done = true })
        val deadline = System.currentTimeMillis() + 5_000
        while (!done && System.currentTimeMillis() < deadline) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        return spoke
    }
    private val device: (() -> Unit, () -> Unit) -> Unit = { start, done -> start(); done() }

    private fun gemini(creditsBlocked: Boolean = false) = run { s, d ->
        router.speakGemini("hello", "Aoede", null, ha(), "tok", creditsBlocked, device, s, d)
    }
    private fun personality(v: BrainVoice, creditsBlocked: Boolean = false) = run { s, d ->
        router.speak("hello", v, null, ha(), "tok", creditsBlocked, device, s, d)
    }
    private fun body(): JSONObject = JSONObject(server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8())

    @Test fun `default - a Gemini OUTAGE skips the credits rung and tries the ElevenLabs key, then the device`() {
        reply(502, """{"reason":"provider_failed","provider":"gemini","status":"upstream_error"}""")
        reply(409, """{"reason":"no_key"}""")
        assertEquals("device" to "device", gemini())
        assertEquals("Ruling A: no credits after an outage", emptyList<Any>(), credits)
        assertFalse("1st = Gemini lane (no voice_provider)", body().has("voice_provider"))
        val el = body()
        assertEquals("elevenlabs", el.getString("voice_provider")); assertEquals("EXAVITQu4vr4xnSDxMaL", el.getString("voice"))
    }

    @Test fun `default CONTROL - no Gemini key goes to Inworld (Ashley) on credits, not Gemini on credits`() {
        reply(409, """{"reason":"no_key"}""")
        assertEquals("credits" to "inworld", gemini())
        assertEquals(listOf(TtsLadder.Rung.Credits("inworld", null)), credits)
    }

    @Test fun `default - a KEY fault pays with credits, and failed credits fall to the ElevenLabs key`() {
        reply(409, """{"reason":"key_failed","provider":"gemini","status":"invalid_key"}""")
        reply(409, """{"reason":"no_key"}""")
        creditsReply = 402
        assertEquals("device" to "device", gemini())
        assertEquals(1, credits.size)
        assertEquals(2, server.requestCount)
    }

    @Test fun `personality - out of credits, Butler asks the household key for its ElevenLabs ALTERNATE`() {
        reply(409, """{"reason":"no_key"}""")
        assertEquals("device" to "device", personality(BrainVoice("Clive", "inworld", "cwo4ramDmreHdb4b1Jxz", "elevenlabs"), creditsBlocked = true))
        assertEquals(emptyList<Any>(), credits)
        val b = body()
        assertEquals("elevenlabs", b.getString("voice_provider")); assertEquals("cwo4ramDmreHdb4b1Jxz", b.getString("voice"))
    }

    @Test fun `personality - a 200 in the WRONG voice (an old add-on, no X-Tts-Provider) is refused, never played`() {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/pcm").setBody("\u0000\u0001"))
        assertEquals("device" to "device", personality(BrainVoice("Clive", "inworld", "cwo4ramDmreHdb4b1Jxz", "elevenlabs"), creditsBlocked = true))
    }

    @Test fun `personality with no alternate - never asks HA, never borrows a voice`() {
        assertEquals("device" to "device", personality(BrainVoice("Hana", "inworld"), creditsBlocked = true))
        assertEquals(0, server.requestCount)
    }

    @Test fun `personality CONTROL - with credits, Inworld speaks the personality's own voice and HA is not asked`() {
        assertEquals("credits" to "inworld", personality(BrainVoice("Clive", "inworld", "cwo4ramDmreHdb4b1Jxz", "elevenlabs")))
        assertEquals(listOf(TtsLadder.Rung.Credits("inworld", "Clive")), credits)
        assertEquals(0, server.requestCount)
    }

    @Test fun `the provider check - only the asked-for vendor's answer is accepted`() {
        assertNull(HaGeminiTtsClient.refusal("elevenlabs", "elevenlabs"))
        assertNull(HaGeminiTtsClient.refusal("elevenlabs", " ElevenLabs "))
        assertEquals("provider_mismatch", HaGeminiTtsClient.refusal("elevenlabs", "gemini"))
        assertEquals("provider_mismatch", HaGeminiTtsClient.refusal("elevenlabs", null))
        assertTrue(HaGeminiTtsClient.parseDecline(200, """{"reason":"provider_mismatch"}""").routeMissing)
    }
}
