package com.dashieapp.Dashie.halite.voice.stt

import com.dashieapp.Dashie.halite.voice.stt.SttProviderManager.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The device half of streaming Gemini is ONE DeepgramSttProvider class on a second endpoint (contract 196).
 * These pin the two places that could quietly treat the second instance as "not Deepgram".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GeminiStreamWiringTest {

    @Test
    fun `each instance targets its own edge function on the flavor's project`() {
        val supa = "https://example.supabase.co"
        assertEquals("wss://example.supabase.co/functions/v1/deepgram-stt-stream",
            DeepgramSttProvider.edgeFunctionUrl(supa, DeepgramSttProvider.DEEPGRAM_ENDPOINT))
        assertEquals("wss://example.supabase.co/functions/v1/gemini-stt-stream",
            DeepgramSttProvider.edgeFunctionUrl(supa, DeepgramSttProvider.GEMINI_STREAM_ENDPOINT))
        assertEquals("a flavor without Supabase (firetv) has no endpoint", "",
            DeepgramSttProvider.edgeFunctionUrl("", DeepgramSttProvider.GEMINI_STREAM_ENDPOINT))
    }

    @Test
    fun `the dialog loop's patient endpointing reaches the streaming gemini instance too`() {
        val m = SttProviderManager()
        m.registerProvider(ProviderType.DEEPGRAM, DeepgramSttProvider())
        m.registerProvider(ProviderType.GEMINI_STREAM,
            DeepgramSttProvider(DeepgramSttProvider.GEMINI_STREAM_ENDPOINT, "gemini_stream", "Gemini (Cloud, streaming)"))
        m.setEndpointingMs(1000)
        assertEquals(1000, m.endpointingMsForTest(ProviderType.DEEPGRAM))
        // Keyed by type alone this stays 400 and a forced streaming-Gemini session ends mid-thought.
        assertEquals(1000, m.endpointingMsForTest(ProviderType.GEMINI_STREAM))
    }

    @Test
    fun `defaults leave the deepgram instance exactly as before`() {
        val dg = DeepgramSttProvider()
        assertEquals("deepgram", dg.providerId)
        assertEquals("Deepgram (Cloud)", dg.displayName)
    }
}
