package com.dashieapp.Dashie.halite.voice.tts

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
import java.util.concurrent.CountDownLatch

/**
 * A cloud reply that cannot be spoken must not end SILENT (standing rule 2). Until 2026-10-15 a 402 called done()
 * whatever the caller passed, and CloudTtsRouter.speak() passed no onFail at all, so the turn that discovered the
 * account was out of credits showed its text and spoke nothing. Now a 402 goes to [onFail] (after onCreditDenied)
 * when the caller can speak another way, and still to done() when it cannot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudTtsFailureSpeaksTest {

    private class Probe(ctx: android.content.Context) : CloudTtsClient(ctx, TtsVendor.ELEVENLABS) {
        fun go(url: String, onFail: ((Int, String?) -> Unit)?, onDone: () -> Unit) =
            speakRequest(Request.Builder().url(url).post("{}".toRequestBody("application/json".toMediaType())).build(),
                null, onDone, onFail)
    }

    private lateinit var server: MockWebServer
    private lateinit var client: Probe
    private var denied = 0

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        client = Probe(ApplicationProvider.getApplicationContext()).also { it.onCreditDenied = { denied++ } }
    }
    @After fun tearDown() { client.stop(); server.shutdown() }

    /** Returns (failCode or null, done). */
    private fun run(code: Int, withOnFail: Boolean): Pair<Int?, Boolean> {
        server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"x"}"""))
        var failed: Int? = null
        var done = false
        val latch = CountDownLatch(1)
        client.go(server.url("/tts").toString(),
            if (withOnFail) { c, _ -> failed = c; latch.countDown() } else null,
            { done = true; latch.countDown() })
        val deadline = System.currentTimeMillis() + 5000
        while (latch.count > 0 && System.currentTimeMillis() < deadline) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        return failed to done
    }

    @Test fun `a 402 goes to onFail so the caller can speak, and credits are still marked exhausted`() {
        val (failed, done) = run(402, withOnFail = true)
        assertEquals(402, failed)
        assertFalse("onDone must not fire when onFail took the turn", done)
        assertEquals(1, denied)
    }

    @Test fun `CONTROL - a 402 with no onFail still ends the turn (never hangs)`() {
        val (failed, done) = run(402, withOnFail = false)
        assertNull(failed); assertTrue(done); assertEquals(1, denied)
    }

    @Test fun `a 5xx goes to onFail, and does NOT mark credits exhausted`() {
        val (failed, done) = run(503, withOnFail = true)
        assertEquals(503, failed); assertFalse(done); assertEquals(0, denied)
    }
}
