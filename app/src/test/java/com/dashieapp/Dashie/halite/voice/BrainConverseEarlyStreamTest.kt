package com.dashieapp.Dashie.halite.voice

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
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The speak-first wire (VH 2026-10-11), over a real socket: the early answer rides a STATUS-LESS
 * `stage` line, the request opts in only when the caller can handle it, and a client that did not opt
 * in reads the same stream exactly as an old APK would (the early line is ignored, the final wins).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrainConverseEarlyStreamTest {
    private lateinit var server: MockWebServer

    @Before fun up() { server = MockWebServer().also { it.start() } }
    @After fun down() { server.shutdown() }

    private val early = JSONObject().put("kind", "stage").put("stage", "answer_ready")
        .put("turn", JSONObject().put("type", "response").put("voice", "Eight legs. Here's one.")
            .put("metadata", JSONObject().put("image_pending", true)))
    private val final = JSONObject().put("kind", "final")
        .put("turn", JSONObject().put("type", "response").put("voice", "Eight legs. Here's one.")
            .put("structured_data", JSONObject().put("type", "image").put("url", "https://x.test/s.jpg"))
            .put("metadata", JSONObject().put("early_answer_sent", true)))

    private fun run(onEarly: ((BrainConverseClient.Result) -> Unit)?, forceImageFail: Boolean = false): Pair<BrainConverseClient.Result?, JSONObject> {
        server.enqueue(MockResponse().setBody("${early}\n${final}\n").setHeader("Content-Type", "application/x-ndjson"))
        val done = CountDownLatch(1)
        var out: BrainConverseClient.Result? = null
        BrainConverseClient().converse(
            transcript = "how many legs does a spider have", haUrl = server.url("/").toString(), haToken = "t",
            endpointId = "e1", onEarly = onEarly, forceImageFail = forceImageFail,
        ) { out = it; done.countDown() }
        assertTrue("no result in 10 s", done.await(10, TimeUnit.SECONDS))
        val body = JSONObject(server.takeRequest().body.readUtf8())
        return out to body
    }

    @Test fun `opted in - early answer arrives first, request carries early_answer, final carries the card`() {
        val seen = mutableListOf<String>()
        var earlyResult: BrainConverseClient.Result? = null
        val (fin, body) = run({ earlyResult = it; seen.add("early") })
        assertEquals(true, body.optBoolean("early_answer"))
        assertEquals("Eight legs. Here's one.", earlyResult!!.voice)
        assertTrue(earlyResult!!.imagePending)
        assertNull("no card on the early answer", earlyResult!!.card)
        assertEquals("image", fin!!.card!!.optString("type"))
        assertTrue(fin.earlyAnswerSent)
        assertEquals(listOf("early"), seen)
    }

    @Test fun `not opted in (old-APK shape) - no early_answer sent, early line ignored, final wins`() {
        val (fin, body) = run(null)
        assertFalse(body.has("early_answer"))
        assertEquals("image", fin!!.card!!.optString("type"))
    }

    @Test fun `forceImageFail rides options, and only when asked`() {
        val (_, on) = run(null, forceImageFail = true)
        assertEquals(true, on.optJSONObject("options")!!.optBoolean("force_image_fail"))
        val (_, off) = run(null)
        assertFalse(off.has("options"))
    }
}
