package com.dashieapp.Dashie.halite.voice.stt

import android.os.Looper
import com.dashieapp.Dashie.halite.preferences.VoicePreferences
import com.dashieapp.Dashie.halite.voice.SttProviderFactory
import com.dashieapp.Dashie.halite.voice.stt.SttProviderManager.ProviderType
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
 * S2 (John D1: "voice input is one Gemini option for the engine and key first then credits"; structure
 * .reference/threads/VH-S2-gemini-stt-one-option-structure-20261012.md, O-approved with Q1 = keep VIA_HA for D3).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SttGeminiChainTest {
    private val CASCADE = VoicePreferences.VOICE_METHOD_DASHIE_CLOUD
    private val VA = VoicePreferences.VOICE_METHOD_VOICE_ASSISTANT
    private val FULL = listOf(ProviderType.GEMINI_BYOK_STREAM, ProviderType.GEMINI_STREAM, ProviderType.GEMINI_VIA_HA)
    private val KEY_ONLY = listOf(ProviderType.GEMINI_BYOK_STREAM, ProviderType.GEMINI_VIA_HA)

    private fun chain(stt: String, method: String = CASCADE, metered: Boolean = true, alias: Boolean = true) =
        SttProviderFactory.resolvePriority(customizePipeline = true, sttProvider = stt, voiceControlMethod = method,
            meteredCloud = metered, geminiAlias = alias)

    // ── the chain ──

    @Test fun `gemini - key, then credits, then the key via HA, never another engine`() {
        val p = chain(VoicePreferences.STT_GEMINI)
        assertEquals(FULL, p.order)
        assertFalse("usingCloudStt would swap a WORKING key off Gemini at \$0 (VoicePipelineCoordinator CR4)", p.usingCloudStt)
    }

    @Test fun `alias - a stored dashie_cloud runs the same Gemini chain, in the cascade only`() {
        assertEquals(FULL, chain(VoicePreferences.STT_DASHIE_CLOUD).order)
        assertEquals("the default cloud preset (not customized) too", FULL,
            SttProviderFactory.resolvePriority(false, "", CASCADE, meteredCloud = true, geminiAlias = true).order)
    }

    @Test fun `alias OFF (prod) - dashie_cloud keeps its pre-S2 chain`() {
        assertEquals(listOf(ProviderType.DEEPGRAM, ProviderType.HA_ASSIST), chain(VoicePreferences.STT_DASHIE_CLOUD, alias = false).order)
    }

    @Test fun `HA Voice Assist is no-cloud - the alias never applies, and gemini stays key only`() {
        val coerced = chain(VoicePreferences.STT_DASHIE_CLOUD, method = VA)
        assertFalse("no Gemini credits rung in a no-cloud mode", coerced.order.contains(ProviderType.GEMINI_STREAM))
        assertTrue(coerced.coercedFromCloud)
        assertEquals(KEY_ONLY, chain(VoicePreferences.STT_GEMINI, method = VA).order)
    }

    @Test fun `an edition that sells no credits - key only`() {
        assertEquals(KEY_ONLY, chain(VoicePreferences.STT_GEMINI, metered = false).order)
    }

    // ── which rung a session starts on (D3: sign-out KEEPS Gemini) ──

    private class Stub(override val providerId: String, var available: Boolean = true, val failRecoverable: Boolean = false) : SttProvider {
        override val displayName = providerId
        var started = 0
        override fun isAvailable() = available
        override suspend fun initialize(config: SttConfig) = true
        override fun startSession(listener: SttListener) {
            started++
            if (failRecoverable) listener.onError("$providerId failed", isRecoverable = true)
        }
        override fun streamAudio(audioData: ByteArray) {}
        override fun endAudioStream() {}
        override fun cancelSession() {}
        override fun release() {}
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

    private fun manager(byok: Stub, stream: Stub, viaHa: Stub) = SttProviderManager().apply {
        registerProvider(ProviderType.GEMINI_BYOK_STREAM, byok)
        registerProvider(ProviderType.GEMINI_STREAM, stream)
        registerProvider(ProviderType.GEMINI_VIA_HA, viaHa)
        setProviderPriority(FULL)
    }

    @Test fun `signed out - the stream rungs are unavailable, so the session STARTS on the key via HA`() {
        val byok = Stub("gemini_byok_stream", available = false)
        val stream = Stub("gemini_stream", available = false)
        val viaHa = Stub("gemini")
        manager(byok, stream, viaHa).startSession(Rec())
        assertEquals(listOf(0, 0, 1), listOf(byok.started, stream.started, viaHa.started))
    }

    @Test fun `CONTROL - signed in, no key token - one fallback, to CREDITS, never on to HA`() {
        val byok = Stub("gemini_byok_stream", failRecoverable = true)
        val stream = Stub("gemini_stream", failRecoverable = true)
        val viaHa = Stub("gemini")
        val rec = Rec()
        manager(byok, stream, viaHa).startSession(rec)
        assertEquals(listOf(1, 1, 0), listOf(byok.started, stream.started, viaHa.started))
        assertEquals("one fallback per session: rung 2's error reaches the user", listOf("gemini_stream failed"), rec.errors)
    }

    @Test fun `the gate - a Gemini stream instance is available only while the gate says signed in`() {
        var signedIn = false
        val p = DeepgramSttProvider(DeepgramSttProvider.GEMINI_STREAM_ENDPOINT, "gemini_stream", "Gemini")
        p.availabilityGate = { signedIn }
        assertFalse(p.isAvailable())
        signedIn = true
        assertTrue(p.isAvailable())
        assertTrue("Deepgram itself is ungated", DeepgramSttProvider().isAvailable())
    }

    // ── O's condition: a 401 must be RECOVERABLE, never terminal ──

    @Test fun `a 401 on the stream handshake is a RECOVERABLE error (after the one FB20 reconnect)`() {
        val server = MockWebServer().apply { start() }
        try {
            repeat(2) { server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized")) }
            val p = DeepgramSttProvider(DeepgramSttProvider.GEMINI_STREAM_ENDPOINT, "gemini_stream", "Gemini")
            p.edgeUrlOverride = server.url("/functions/v1/gemini-stt-stream").toString()
            val got = mutableListOf<String>()
            p.startSession(object : SttListener {
                override fun onSessionStarted() {}
                override fun onInterimResult(text: String) {}
                override fun onFinalResult(text: String) {}
                override fun onNoSpeechDetected() {}
                override fun onError(error: String, isRecoverable: Boolean) { got += "recoverable=$isRecoverable" }
                override fun onSessionEnded() {}
            })
            val deadline = System.currentTimeMillis() + 5_000
            while (got.isEmpty() && System.currentTimeMillis() < deadline) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
            assertEquals(listOf("recoverable=true"), got)
            assertEquals("the FB20 reconnect happened (instrument reached the server twice)", 2, server.requestCount)
        } finally { server.shutdown() }
    }

    // ── the debug window (credits-leg proof on a tablet whose HA is excluded) ──

    @Test fun `armed window - the key-via-HA rung is unavailable, and it frees itself on expiry`() {
        val viaHa = GeminiViaHaSttProvider(null)
        kotlinx.coroutines.runBlocking { viaHa.initialize(SttConfig(haUrl = "http://ha.invalid:8123", haToken = "t")) }
        assertTrue("CONTROL: window off, HA reachable -> available", viaHa.isAvailable())
        assertTrue(com.dashieapp.Dashie.halite.voice.VoiceDebugFlags.armSkipGeminiKeyPath(150) != null)
        assertTrue(SttProviderFactory.sttKeyPathSkipped())
        assertFalse("window armed: never reach HA", viaHa.isAvailable())
        Thread.sleep(200)
        assertTrue("expired by itself", viaHa.isAvailable())
    }
}
