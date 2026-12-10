package com.dashieapp.Dashie.halite.voice

import android.os.Looper
import com.dashieapp.Dashie.halite.voice.stt.DeepgramSttProvider
import com.dashieapp.Dashie.halite.voice.stt.LiveTokenCache
import com.dashieapp.Dashie.halite.voice.stt.SttConfig
import com.dashieapp.Dashie.halite.voice.stt.SttListener
import com.dashieapp.Dashie.halite.voice.stt.SttProvider
import com.dashieapp.Dashie.halite.voice.stt.SttProviderManager
import com.dashieapp.Dashie.halite.voice.stt.SttProviderManager.ProviderType
import com.dashieapp.Dashie.voice.realtime.LiveTokenClient
import com.dashieapp.Dashie.voice.realtime.LiveTokenClient.MintFailure
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * John 2026-10-12, "Yes - A", STT half: BYOK falls to the CREDITS rung only for a real key fault (or no key on the
 * box, D1's ordinary route). An outage at the mint, or a BYOK session that dies AFTER its token (a socket, a 5xx, a
 * timeout), ends the turn with its own error instead of spending credits. Each leg has a paying control beside it.
 * ⚠️ Before this ships to households, John confirms the consequence (O 10-12): a dead socket mid-question now ends
 * the turn instead of being rescued on credits.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyFaultSttTest {

    @Test fun `STT mint failures - no key and transport keep paying, an outage at the mint does not`() {
        val p = KeyFaultPolicy::mintFailureMayUseCredits
        assertTrue("no key = D1's ordinary key-first-then-credits", p(MintFailure(503, "no_gemini_key")))
        assertTrue("key fault", p(MintFailure(502, "mint_failed", "invalid_key")))
        assertFalse("Google down at the mint", p(MintFailure(502, "mint_failed", "upstream_error")))
        assertFalse("an older add-on: mint_failed with no key_status fails closed", p(MintFailure(502, "mint_failed", null)))
        assertFalse("a key_status of mint_failed (no status available) is an unknown cause: no credits",
            p(MintFailure(502, "mint_failed", "mint_failed")))
        assertTrue("box unreachable: unchanged, not a key result", p(MintFailure(-1)))
        assertTrue("integration says add-on unavailable: unchanged", p(MintFailure(503, "addon_unavailable: x")))
        assertFalse("nothing recorded: fail closed", p(null))
    }

    // ── STT: the mint failure reaches the decision ──

    @Test fun `the mint client reports the add-on's key_status`() {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(502).setBody("""{"error":"mint_failed","status":500,"key_status":"upstream_error"}"""))
            start()
        }
        try {
            var f: MintFailure? = null
            var result: LiveTokenClient.Result? = LiveTokenClient.Result("sentinel", 0)
            val latch = java.util.concurrent.CountDownLatch(1)
            LiveTokenClient().fetch(server.url("/").toString().trimEnd('/'), "t", null, onFailure = { f = it }) { result = it; latch.countDown() }
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(null, result)
            assertEquals(MintFailure(502, "mint_failed", "upstream_error"), f)
        } finally { server.shutdown() }
    }

    private class Rec : SttListener {
        val errors = mutableListOf<String>()
        override fun onSessionStarted() {}
        override fun onInterimResult(text: String) {}
        override fun onFinalResult(text: String) {}
        override fun onNoSpeechDetected() {}
        override fun onError(error: String, isRecoverable: Boolean) { errors += error }
        override fun onSessionEnded() {}
    }

    /** A real BYOK provider whose token mint fails with [failure]; returns its permission after the session errors. */
    private fun byokAfterMintFailure(failure: MintFailure?): Pair<DeepgramSttProvider, Rec> {
        val p = DeepgramSttProvider(DeepgramSttProvider.GEMINI_STREAM_ENDPOINT, "gemini_byok_stream", "Gemini (your key)")
        lateinit var cache: LiveTokenCache
        cache = LiveTokenCache(mint = { done -> cache.lastFailure = failure; done(null) })
        p.liveTokenSource = cache
        val rec = Rec()
        p.startSession(rec)
        val deadline = System.currentTimeMillis() + 5_000
        while (rec.errors.isEmpty() && System.currentTimeMillis() < deadline) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        return p to rec
    }

    @Test fun `BYOK provider - a key fault may pay, an outage at the mint may not`() {
        val (keyFault, r1) = byokAfterMintFailure(MintFailure(502, "mint_failed", "invalid_key"))
        assertEquals(listOf("byok_token_unavailable"), r1.errors)
        assertTrue("CONTROL: key fault → credits allowed", keyFault.creditsFallbackAllowed)
        val (outage, _) = byokAfterMintFailure(MintFailure(502, "mint_failed", "upstream_error"))
        assertFalse("outage → no credits", outage.creditsFallbackAllowed)
        val (noKey, _) = byokAfterMintFailure(MintFailure(503, "no_gemini_key"))
        assertTrue("no key → credits (D1)", noKey.creditsFallbackAllowed)
    }

    private class Stub(override val providerId: String, val fail: Boolean = false) : SttProvider {
        override val displayName = providerId
        var started = 0
        override fun isAvailable() = true
        override suspend fun initialize(config: SttConfig) = true
        override fun startSession(listener: SttListener) { started++; if (fail) listener.onError("$providerId failed", isRecoverable = true) }
        override fun streamAudio(audioData: ByteArray) {}
        override fun endAudioStream() {}
        override fun cancelSession() {}
        override fun release() {}
    }

    /** The real factory gate on the real BYOK class; the failure is a session-level error AFTER the token (a dead socket). */
    @Test fun `the chain - a BYOK failure that is not a key fault does NOT fall to the credits rung, a key fault does`() {
        fun run(allowed: Boolean): Triple<Int, Int, List<String>> {
            val byok = object : SttProvider by Stub("gemini_byok_stream", fail = true) {}
            val realByok = DeepgramSttProvider(DeepgramSttProvider.GEMINI_STREAM_ENDPOINT, "gemini_byok_stream", "Gemini (your key)")
                .also { it.creditsFallbackAllowed = allowed }
            val credits = Stub("gemini_stream")
            val viaHa = Stub("gemini")
            val gate = com.dashieapp.Dashie.halite.voice.SttProviderFactory.byokCreditsGate(realByok, credits)
            val m = SttProviderManager().apply {
                registerProvider(ProviderType.GEMINI_BYOK_STREAM, byok)
                registerProvider(ProviderType.GEMINI_STREAM, credits)
                registerProvider(ProviderType.GEMINI_VIA_HA, viaHa)
                setProviderPriority(listOf(ProviderType.GEMINI_BYOK_STREAM, ProviderType.GEMINI_STREAM, ProviderType.GEMINI_VIA_HA))
                // The factory's gate keys on IDENTITY of its own BYOK instance; route the stub through it.
                fallbackGate = { from, to -> gate(if (from === byok) realByok else from, to) }
            }
            val rec = Rec()
            m.startSession(rec)
            return Triple(credits.started, viaHa.started, rec.errors)
        }
        val (creditsOutage, haOutage, errOutage) = run(allowed = false)
        assertEquals("outage: the credits rung never starts", 0, creditsOutage)
        assertEquals("and the turn does not wander on to HA either", 0, haOutage)
        assertEquals("the BYOK error reaches the user", listOf("gemini_byok_stream failed"), errOutage)
        val (creditsKey, _, _) = run(allowed = true)
        assertEquals("CONTROL: a key fault still falls to credits", 1, creditsKey)
    }
}
