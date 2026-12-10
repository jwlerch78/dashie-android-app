package com.dashieapp.Dashie.halite.voice.tts

import androidx.test.core.app.ApplicationProvider
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The household-key Gemini path (HV's relay K). Any non-200 is a DECLINE handed to the caller, which
 * then pays with credits; the turn must NOT end there (onDone would end it silently).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaGeminiTtsClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: HaGeminiTtsClient

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        client = HaGeminiTtsClient(ApplicationProvider.getApplicationContext())
    }
    @After fun tearDown() { client.stop(); server.shutdown() }

    private fun speak(): Pair<HaGeminiTtsClient.Decline?, Boolean> {
        var decline: HaGeminiTtsClient.Decline? = null
        var done = false
        val latch = CountDownLatch(1)
        client.speakViaHa("hello", "Aoede", server.url("/").toString(), "tok",
            onStart = {}, onDone = { done = true; latch.countDown() }, onDecline = { decline = it; latch.countDown() })
        val deadline = System.currentTimeMillis() + 5000
        while (latch.count > 0 && System.currentTimeMillis() < deadline) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        return decline to done
    }

    @Test fun `the request hits the relay path with the HA token and the Live voice`() {
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"reason":"no_key"}"""))
        speak()
        val req = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals(HaGeminiTtsClient.PATH, req.path)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("hello", body.getString("text")); assertEquals("Aoede", body.getString("voice"))
    }

    @Test fun `no_key is an expected decline, handed over, the turn not ended`() {
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"reason":"no_key"}"""))
        val (d, done) = speak()
        assertEquals("no_key", d?.reason); assertTrue(d!!.expected); assertFalse("onDone must not fire on a decline", done)
    }

    @Test fun `key_failed carries provider and status and asks for the pill refresh`() {
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"reason":"key_failed","provider":"gemini","status":"invalid_key"}"""))
        val (d, done) = speak()
        assertEquals(HaGeminiTtsClient.Decline("key_failed", "gemini", "invalid_key", 409), d)
        assertTrue(d!!.keyFailed); assertFalse(done)
    }

    @Test fun `an integration too old for the relay (404) is named relay_missing`() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("404: Not Found"))
        assertEquals("relay_missing", speak().first?.reason)
    }

    @Test fun `an unreachable HA is a decline too, not a silent end`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val (d, done) = speak()
        assertEquals("unreachable", d?.reason); assertFalse(done)
    }

    @Test fun `parseDecline never guesses an unknown answer`() {
        assertEquals("addon_unavailable", HaGeminiTtsClient.parseDecline(503, """{"reason":"addon_unavailable"}""").reason)
        assertEquals("http_500", HaGeminiTtsClient.parseDecline(500, "<html>").reason)
        assertEquals("ha_unauthorized", HaGeminiTtsClient.parseDecline(401, null).reason)
    }
}
