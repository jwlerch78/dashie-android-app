package com.dashieapp.Dashie.halite.voice.stt

import com.dashieapp.Dashie.halite.voice.HaAssistClient
import com.dashieapp.Dashie.halite.voice.stt.SttProviderManager.ProviderType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * BACKLOG 221: the cascade's HA Assist rung was offered whenever HA was REACHABLE (URL + token),
 * never asking whether its pipeline can HEAR. Every HA household has a URL and token, so a Deepgram
 * blip fell to a pipeline with no stt_engine and the user saw "the pipeline does not support
 * speech-to-text". Since 222 option B, dashie_cloud is [DEEPGRAM, HA_ASSIST], so that is ONE hop.
 *
 * Fixture: the Fire tablet's real pipeline list (HaPipelineCapabilityCacheTest), whose PREFERRED
 * pipeline is the stock "Home Assistant" one with no engines.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaAssistRungCapabilityTest {

    private fun pipeline(id: String, name: String, stt: String? = null, preferred: Boolean = false) =
        HaAssistClient.Pipeline(id = id, name = name, sttEngine = stt, ttsEngine = null,
            conversationEngine = null, language = "en", isPreferred = preferred)

    private val preferredCannotHear = listOf(
        pipeline("01k9zkrpg2nwx67zy6f3xskb2t", "Home Assistant", preferred = true),
        pipeline("01kdr5hb4ccxzf0r8n2vrkwpzw", "Dashie", stt = "stt.faster_whisper"),
    )

    /** A reachable HA (URL + token) on the given pipeline; never touches the network. */
    private fun reachableHa(pipelineId: String? = null) = HaAssistSttProvider(fetchPipelines = null).also {
        runBlocking { it.initialize(SttConfig(haUrl = "http://ha.invalid:8123", haToken = "t", haPipelineId = pipelineId)) }
    }

    @Test
    fun `reachable HA whose pipeline has NO stt engine is not offered as a rung`() {
        val ha = reachableHa(pipelineId = null)   // "Preferred" → the stock pipeline that cannot hear
        ha.pipelineCaps.update(preferredCannotHear)
        assertFalse("a rung that cannot transcribe must not be offered", ha.isAvailable())
    }

    @Test
    fun `reachable HA whose pipeline CAN hear stays available`() {
        val ha = reachableHa(pipelineId = "01kdr5hb4ccxzf0r8n2vrkwpzw")
        ha.pipelineCaps.update(preferredCannotHear)
        assertTrue(ha.isAvailable())
    }

    @Test
    fun `cold cache does not block - unknown is not broken`() {
        assertTrue(reachableHa().isAvailable())
    }

    @Test
    fun `HA's own refusal teaches the rung - markNoStt makes it unavailable for the process`() {
        val ha = reachableHa(pipelineId = null)
        assertTrue(ha.isAvailable())
        ha.pipelineCaps.markNoStt(null)
        assertFalse(ha.isAvailable())
    }

    @Test
    fun `unreachable HA is still unavailable`() {
        val ha = HaAssistSttProvider(fetchPipelines = null)
        runBlocking { ha.initialize(SttConfig(haUrl = "", haToken = "")) }
        assertFalse(ha.isAvailable())
    }

    /** The primary fails recoverably at once, like the 1.1 s `WebSocket error: null` HV saw. */
    private class BlipProvider : SttProvider {
        override val providerId = "deepgram"
        override val displayName = "Blip"
        override fun isAvailable() = true
        override suspend fun initialize(config: SttConfig) = true
        override fun startSession(listener: SttListener) = listener.onError("WebSocket error: null", isRecoverable = true)
        override fun streamAudio(audioData: ByteArray) {}
        override fun endAudioStream() {}
        override fun cancelSession() {}
        override fun release() {}
    }

    private class Recorder : SttListener {
        val errors = mutableListOf<String>()
        override fun onSessionStarted() {}
        override fun onInterimResult(text: String) {}
        override fun onFinalResult(text: String) {}
        override fun onNoSpeechDetected() {}
        override fun onError(error: String, isRecoverable: Boolean) { errors += error }
        override fun onSessionEnded() {}
    }

    @Test
    fun `cascade - a deepgram blip does NOT fall to an HA pipeline that cannot hear`() {
        val ha = reachableHa(pipelineId = null).also { it.pipelineCaps.update(preferredCannotHear) }
        val m = SttProviderManager()
        m.registerProvider(ProviderType.DEEPGRAM, BlipProvider())
        m.registerProvider(ProviderType.HA_ASSIST, ha)
        m.setProviderPriority(listOf(ProviderType.DEEPGRAM, ProviderType.HA_ASSIST))   // dashie_cloud since 222
        val rec = Recorder()
        m.startSession(rec)
        assertNotEquals("the fallback must not hand the turn to a deaf pipeline", "ha_assist", m.activeProviderId)
        assertEquals(listOf("WebSocket error: null"), rec.errors)   // the primary's own error, dead-ended
    }
}
