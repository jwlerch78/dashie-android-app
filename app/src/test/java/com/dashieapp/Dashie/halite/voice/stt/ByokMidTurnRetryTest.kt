package com.dashieapp.Dashie.halite.voice.stt

import android.os.Handler
import android.os.Looper
import com.dashieapp.Dashie.voice.realtime.LiveTokenClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * John 2026-10-12 (via O): "Yes - agree with that rec. Retry the key first." A BYOK voice-input socket that dies AFTER
 * `ready` gets ONE more socket on the household key (never credits), replaying the audio since the last final.
 * Real [DeepgramSttProvider] against a MockWebServer WebSocket per connection. Every leg that says "it retries" has a
 * leg beside it that says "and here it does not", so a provider that never retries, or always does, fails one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ByokMidTurnRetryTest {

    /** One server-side connection: its socket, the audio it received (first byte of each chunk), its text frames. */
    private class Conn : WebSocketListener() {
        @Volatile var ws: WebSocket? = null
        val audio = CopyOnWriteArrayList<Char>()
        val texts = CopyOnWriteArrayList<String>()
        var sendReady = true
        override fun onOpen(webSocket: WebSocket, response: Response) { ws = webSocket; if (sendReady) webSocket.send("""{"type":"ready"}""") }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { audio += bytes[0].toInt().toChar() }
        override fun onMessage(webSocket: WebSocket, text: String) { texts += text }
    }

    private class Rec : SttListener {
        var started = 0; val finals = mutableListOf<String>(); val errors = mutableListOf<String>()
        override fun onSessionStarted() { started++ }
        override fun onInterimResult(text: String) {}
        override fun onFinalResult(text: String) { finals += text }
        override fun onNoSpeechDetected() {}
        override fun onError(error: String, isRecoverable: Boolean) { errors += error }
        override fun onSessionEnded() {}
    }

    private val server = MockWebServer()
    private val conns = mutableListOf<Conn>()
    private var minted = 0

    private val providers = mutableListOf<DeepgramSttProvider>()

    @After fun tearDown() {
        ByokMidTurnRetry.debugOnByokReady = null
        providers.forEach { it.cancelSession() }
        conns.forEach { it.ws?.close(1000, "test over") }
        runCatching { server.shutdown() }   // a socket mid-close can outlive the queue wait; not this test's subject
    }

    private fun conn(sendReady: Boolean = true) = Conn().also {
        it.sendReady = sendReady; conns += it; server.enqueue(MockResponse().withWebSocketUpgrade(it))
    }

    private fun provider(byok: Boolean = true) =
        DeepgramSttProvider(DeepgramSttProvider.GEMINI_STREAM_ENDPOINT, "gemini_byok_stream", "Gemini (your key)").apply {
            edgeUrlOverride = server.url("/functions/v1/gemini-stt-stream").toString()
            credentialProvider = { "jwt" }
            providers += this
            if (byok) liveTokenSource = LiveTokenCache(mint = { done ->
                done(LiveTokenClient.Result("tok-${++minted}", System.currentTimeMillis() + 120_000)) })
        }

    private fun until(what: String, ms: Long = 5_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("timed out waiting for: $what\n" + ShadowLog.getLogs().filter { it.tag in setOf("DeepgramStt", "ByokSocketKill", "LiveTokenCache") || "BYOK" in it.msg }.takeLast(15).joinToString("\n") { it.tag + ": " + it.msg }, cond())
    }

    private fun chunk(c: Char) = ByteArray(3200) { c.code.toByte() }
    private fun final(text: String, fromFinalize: Boolean = false) =
        """{"channel":{"alternatives":[{"transcript":"$text"}]},"is_final":true,"speech_final":false,"from_finalize":$fromFinalize}"""
    private fun logs() = ShadowLog.getLogs().map { it.msg }

    /** Transport death of the provider's CURRENT socket (client side: a server-side MockWebServer socket cannot cancel). */
    private fun kill(p: DeepgramSttProvider) =
        (DeepgramSttProvider::class.java.getDeclaredField("webSocket").apply { isAccessible = true }.get(p) as WebSocket).cancel()

    /** Opens a BYOK session, sends A, gets "what is" finalized for A, then sends B. Returns the live provider. */
    private fun midTurn(p: DeepgramSttProvider, rec: Rec): Conn {
        val c1 = conns[0]
        p.startSession(rec)
        until("first ready") { rec.started == 1 }
        p.streamAudio(chunk('A')); until("A on socket 1") { c1.audio.contains('A') }
        c1.ws!!.send(final("what is")); Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle()
        p.streamAudio(chunk('B')); until("B on socket 1") { c1.audio.contains('B') }
        return c1
    }

    @Test fun `a socket that dies after ready - one retry on a NEW key token, replays only the unfinalized audio, saves the turn`() {
        ShadowLog.clear()
        conn(); val c2 = conn()
        val p = provider(); val rec = Rec()
        val c1 = midTurn(p, rec)
        kill(p)                                         // transport death after ready
        until("socket 2 open") { c2.ws != null }
        p.streamAudio(chunk('C'))
        until("B and C on socket 2") { c2.audio.containsAll(listOf('B', 'C')) }
        until("retry ready") { logs().any { "BYOK_RETRY: ready after" in it } }
        p.endAudioStream()
        until("Finalize on socket 2") { c2.texts.any { "Finalize" in it } }
        c2.ws!!.send(final("two plus two", fromFinalize = true))
        until("final") { rec.finals.isNotEmpty() }

        assertEquals(listOf("what is two plus two"), rec.finals)
        assertTrue(rec.errors.toString(), rec.errors.isEmpty())
        assertEquals("replay = audio since the last final, in order, then live audio", listOf('B', 'C'), c2.audio.toList())
        assertEquals("the coordinator is not told a second session started (the audio pump would restart)", 1, rec.started)
        assertEquals(2, server.requestCount)
        val t1 = server.takeRequest().getHeader(LiveTokenClient.HEADER); val t2 = server.takeRequest().getHeader(LiveTokenClient.HEADER)
        assertNotEquals("tokens are single-use: the retry must re-acquire", t1, t2)
        assertTrue(logs().any { "BYOK_RETRY: socket died after ready" in it && "replaying 1 chunk(s)" in it })
    }

    @Test fun `CONTROL - the retry's socket dies too - the turn ends once, loudly, two sockets, no credits`() {
        ShadowLog.clear()
        conn(); val c2 = conn(); conn()                          // a third is available: it must NOT be used
        val p = provider(); val rec = Rec()
        val c1 = midTurn(p, rec)
        kill(p)
        until("retry ready") { logs().any { "BYOK_RETRY: ready after" in it } }
        kill(p)
        until("error") { rec.errors.isNotEmpty() }
        Thread.sleep(200); shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, rec.errors.size)
        assertTrue(rec.finals.isEmpty())
        assertEquals("one retry, not a loop", 2, server.requestCount)
        assertTrue(logs().toString(), logs().any { "DROP: STT-BYOK: household key failed twice" in it && "turn ended, no credits" in it })
        assertFalse("no credits fallback allowed", p.creditsFallbackAllowed)
    }

    @Test fun `a server error frame after ready is NOT retried - the server already classified it`() {
        conn(); conn()
        val p = provider(); val rec = Rec()
        val c1 = midTurn(p, rec)
        c1.ws!!.send("""{"type":"error","message":"upstream"}""")
        until("error") { rec.errors.isNotEmpty() }
        Thread.sleep(200); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, server.requestCount)
    }

    @Test fun `the credits rung (no key token source) does not retry after ready - unchanged`() {
        conn(); conn()
        val p = provider(byok = false); val rec = Rec()
        val c1 = midTurn(p, rec)
        kill(p)
        until("error") { rec.errors.isNotEmpty() }
        Thread.sleep(200); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, server.requestCount)
    }

    @Test fun `deadline - armed when the user stops speaking, not at the death - open at 2499 ms, ended after 2500`() {
        ShadowLog.clear()
        conn(); val c2 = conn(sendReady = false)                // the retry never becomes ready
        val p = provider(); val rec = Rec()
        val c1 = midTurn(p, rec)
        kill(p)
        until("socket 2 open") { c2.ws != null }
        val looper = shadowOf(Looper.getMainLooper())
        looper.idleFor(Duration.ofMillis(5_000))
        assertTrue("CONTROL: still speaking, so no deadline yet", rec.errors.isEmpty())
        p.endAudioStream()
        looper.idleFor(Duration.ofMillis(ByokMidTurnRetry.DEADLINE_MS - 1))
        assertTrue("CONTROL: not before the deadline", rec.errors.isEmpty())
        looper.idleFor(Duration.ofMillis(2))
        assertEquals(1, rec.errors.size)
        assertTrue(logs().any { "retry timed out" in it })
    }

    /**
     * The PROVIDER half of what used to be the `debug fault hook` leg: that [ByokMidTurnRetry.debugOnByokReady]
     * is invoked at a BYOK `ready`, and that the `kill` handed to it really kills the session's live socket, so
     * the one retry runs. That is main-source-set behaviour and belongs in every variant.
     *
     * 🔴 THE SEAM IS DRIVEN INLINE HERE, NOT THROUGH THE DEBUG RECEIVER, AND MUST STAY THAT WAY.
     * That receiver lives in `src/debug`; this file is the SHARED `src/test`. Referencing it made
     * `:app:compileProdReleaseUnitTestKotlin` fail to compile on every release variant — "Unresolved
     * reference" — on this branch and on `feature-voice`, since 42282bd3f (D-327).
     * ⚠️ DO NOT "simplify" this back to the receiver's `arm(...)`. It re-breaks the release variant, and the
     * breakage is INVISIBLE from here, because nothing in the cut path runs release unit tests.
     * The receiver's own semantics — intent extras, the clamp, consume, expiry — are covered where its subject
     * compiles: `src/testDebug/java/.../ByokSocketKillReceiverTest.kt`.
     */
    @Test fun `the provider invokes debugOnByokReady at ready and a kill there is retried, DISARMED nothing dies`() {
        // DISARMED control first: same session, hook null → one socket, no retry.
        ShadowLog.clear()
        conn(); conn(); conn()
        val p0 = provider(); val r0 = Rec()
        p0.startSession(r0); until("ready") { r0.started == 1 }
        Thread.sleep(300); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, server.requestCount)
        assertFalse(logs().any { "BYOK_RETRY" in it })
        p0.cancelSession()

        // The same shape arm() installs: consume first, then POST the kill rather than calling it inside the
        // ready handler. The posting is not incidental — arm() does it so the kill cannot re-enter the provider
        // mid-`ready`, and a test that killed synchronously would exercise a path the real hook never takes.
        var killedTheLiveSocket = false
        ByokMidTurnRetry.debugOnByokReady = { kill ->
            ByokMidTurnRetry.debugOnByokReady = null
            Handler(Looper.getMainLooper()).post { killedTheLiveSocket = kill() }
        }
        val p = provider(); val rec = Rec()
        p.startSession(rec)
        until("retry ready") { logs().any { "BYOK_RETRY: ready after" in it } }
        assertTrue("the kill handed to the hook must really kill the live socket", killedTheLiveSocket)
        assertEquals("consumed: the retry's socket is not killed", null, ByokMidTurnRetry.debugOnByokReady)
        assertEquals(3, server.requestCount)   // 1 (disarmed session) + 2
    }

    /** O condition 3: `isStale` on onMessage is what stops a late frame from the dead socket doubling text. */
    @Test fun `a late final from the DEAD socket is ignored - no duplicated text after the replay`() {
        conn(); val c2 = conn()
        val p = provider(); val rec = Rec()
        val c1 = midTurn(p, rec)
        val oldWs = DeepgramSttProvider::class.java.getDeclaredField("webSocket").apply { isAccessible = true }.get(p) as WebSocket
        val oldListener = oldWs.javaClass.getDeclaredField("listener").apply { isAccessible = true }.get(oldWs) as WebSocketListener
        kill(p)
        until("socket 2 open") { c2.ws != null }
        until("retry ready") { c2.audio.contains('B') && ShadowLog.getLogs().any { "BYOK_RETRY: ready after" in it.msg } }
        oldListener.onMessage(oldWs, final("what is"))          // a straggler from socket 1
        shadowOf(Looper.getMainLooper()).idle()
        p.endAudioStream()
        until("Finalize") { c2.texts.any { "Finalize" in it } }
        c2.ws!!.send(final("two plus two", fromFinalize = true))
        until("final") { rec.finals.isNotEmpty() }
        assertEquals(listOf("what is two plus two"), rec.finals)
    }
}
