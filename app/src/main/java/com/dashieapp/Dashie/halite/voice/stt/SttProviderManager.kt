package com.dashieapp.Dashie.halite.voice.stt

import android.util.Log

/**
 * STT Provider Manager
 *
 * Manages available STT providers and coordinates provider selection.
 * Supports fallback: if primary provider fails, can try secondary.
 *
 * Provider priority (configurable):
 * 1. Deepgram (cloud) - fastest, most accurate
 * 2. HA Assist (local Whisper) - works offline, requires HA
 *
 * Part of the multi-pathway voice architecture for Dashie Kiosk.
 */
class SttProviderManager {
    companion object {
        private const val TAG = "SttProviderManager"
    }

    /**
     * Available STT provider types
     */
    enum class ProviderType {
        HA_ASSIST,      // Home Assistant Assist pipeline (local Whisper)
        DEEPGRAM,       // Deepgram cloud API
        HA_ENGINE,      // HA engine-direct STT (Whisper etc.), no Assist pipeline
        LOCAL_WHISPER,  // Own-box OpenAI-compatible Whisper (local_stt_url)
        // Android's built-in SpeechRecognizer. ⚠️ Owns its OWN microphone (it cannot be fed
        // streamAudio like the others), so it needs the coordinator's mic handoff — see
        // AndroidSpeechRecognizerProvider. Absent on Fire OS / Lineage (no Google services).
        ANDROID_NATIVE,
        // Bundled sherpa-onnx on-device STT (dev flavors bundle engine+models via
        // src/sttEngine — SherpaMoonshineSttProvider). Shared-capture PCM like the
        // buffered providers; unavailable when the APK carries no engine.
        SHERPA_MOONSHINE_TINY,
        SHERPA_MOONSHINE_BASE,
        // D5: BYOK Gemini through HA /api/stt + the dashie_voice Gemini entity. LAST rung of the S2 `gemini`
        // chain (leads when signed out, D3); nothing runs after it: a Gemini failure surfaces.
        GEMINI_VIA_HA,
        // D5(i): Dashie-cloud batch Gemini (gemini-stt edge fn, Dashie's key, metered). Registered but in NO
        // resolved chain: the server picks the cloud vendor (BACKLOG 222). Reachable via the forced sttBench path.
        GEMINI_CLOUD,
        // Streaming Dashie-cloud Gemini (gemini-stt-stream → Gemini Live). The same DeepgramSttProvider
        // class on a different endpoint (contract 196). Rung 2 of the S2 `gemini` chain (Dashie credits); also sttBench.
        GEMINI_STREAM,
        // BYOK streaming Gemini (HV step 2): the same streaming client on gemini-stt-stream, but every session
        // carries the household's own-key token (LiveTokenCache), so Google bills the household. Leads the
        // STT_GEMINI chain (S2: then GEMINI_STREAM on credits; GEMINI_VIA_HA leads when signed out).
        GEMINI_BYOK_STREAM
    }

    // Registered providers
    private val providers = mutableMapOf<ProviderType, SttProvider>()

    // Provider priority order (first available is used)
    private var providerPriority = listOf(ProviderType.DEEPGRAM, ProviderType.HA_ASSIST)

    // Current active session
    private var activeProvider: SttProvider? = null
    private var activeListener: SttListener? = null

    // Fallback enabled flag
    var enableFallback = true

    /** False until the first session on this provider registration completes in any way — the
     *  [SttFallbackPolicy] dead-end probe fires only on that first one. Reset by
     *  [registerProvider]/[unregisterProvider], because a changed provider set is a new question. */
    private var firstSessionDone = false

    /** Optional veto on the one per-turn fallback (from → to). Null = always allowed (the historic behaviour).
     *  The gemini chain sets it so the BYOK rung hands to the CREDITS rung only for a key fault (John 10-12,
     *  "Yes - A"; SttProviderFactory). A veto ends the turn with the primary's own error, loudly. */
    var fallbackGate: ((from: SttProvider, to: SttProvider) -> Boolean)? = null

    /** Engine id of the provider currently producing results ('deepgram', 'ha_assist',
     *  'ha_engine', 'local_stt_url'), or null outside a session. Read this at
     *  onFinalResult time — the fallback wrapper can switch providers mid-session,
     *  and timing rows must be attributed to the engine that actually delivered. */
    val activeProviderId: String?
        get() = activeProvider?.providerId

    /** Wave-2 timing: the active provider's measured transcription latency (buffered/POST
     *  engines only; null for streaming). See SttProvider.lastTranscribeMs. */
    val lastTranscribeMs: Long?
        get() = activeProvider?.lastTranscribeMs

    /** The provider running THIS session opens its own microphone, so nothing may pump
     *  shared-capture PCM at it — see [SttProvider.ownsMic]. Read inside `onSessionStarted`,
     *  where the selection has been made; false outside a session. */
    val activeOwnsMic: Boolean
        get() = activeProvider?.ownsMic == true

    /**
     * Register a provider
     *
     * @param type Provider type
     * @param provider Provider instance
     */
    fun registerProvider(type: ProviderType, provider: SttProvider) {
        providers[type] = provider
        Log.i(TAG, "Registered STT provider: ${provider.providerId}")
        firstSessionDone = false   // new provider set → the dead-end probe re-arms
    }

    /**
     * Unregister a provider
     *
     * @param type Provider type to remove
     */
    fun unregisterProvider(type: ProviderType) {
        providers.remove(type)?.let { provider ->
            Log.i(TAG, "Unregistered STT provider: ${provider.providerId}")
        firstSessionDone = false   // new provider set → the dead-end probe re-arms
            provider.release()
        }
    }

    /**
     * Set the priority order for providers.
     * First available provider in the list will be used.
     *
     * @param priority List of provider types in priority order
     */
    fun setProviderPriority(priority: List<ProviderType>) {
        providerPriority = priority
        Log.i(TAG, "Set provider priority: ${priority.joinToString(" > ")}")
        // Warm the provider that will actually run (measured 2026-08-21): moonshine-base
        // loaded LAZILY on first decode (4,769 ms measured on the Fire) while the silero VAD
        // loaded eagerly in initialize() — two engines in one subsystem, opposite placement. The
        // result was that the first voice command after every app start took 5.5 s vs 1.1 s warm,
        // with an identical decode rtf both turns: pure load, not warm-up. That is the first
        // impression of the headline feature.
        //
        // Here rather than in the provider's initialize(): SttProviderFactory initializes BOTH
        // sherpa providers at boot, so warming there would make tiny AND base resident (~135 MB
        // each) on the RAM-constrained devices this feature exists for. This is the first moment
        // the device knows which ONE will run — and it re-fires when the account push flips the
        // priority after boot, so the newly-selected engine gets warmed too.
        val primary = getPrimaryProviderType()
        if (primary != null) {
            providers[primary]?.prewarm()
        } else {
            Log.w(TAG, "DROP: no available provider in priority ${priority.joinToString(" > ")} — nothing to prewarm")
        }
    }

    /**
     * Get the currently configured primary provider type
     */
    fun getPrimaryProviderType(): ProviderType? {
        return providerPriority.firstOrNull { providers[it]?.isAvailable() == true }
    }

    /**
     * Get the provider for a specific type
     */
    fun getProvider(type: ProviderType): SttProvider? = providers[type]

    /**
     * ROW 68 / capability publisher — what this device's STT lane ACTUALLY has right now.
     *
     * 🔴 **REGISTERED is not HONOURED, and that distinction is the whole reason this exists.**
     * `SttProviderFactory.resolvePriority` answers "what would this preference resolve to", which
     * is a statement about the PICKER's vocabulary. It is happily willing to name a provider that
     * was never registered on this hardware — that was S's row-54 defect exactly. A per-device
     * capability record validated against the picker instead of against the runtime is a record
     * that lies on precisely the devices it exists to describe (a Fire with no RecognitionService,
     * a 32-bit box with no sherpa .so).
     *
     * So all four fields below are read from the LIVE manager:
     *  - [registered] — someone called `registerProvider`. The factory decided this device could.
     *  - [available]  — registered AND `isAvailable()` says yes *at this instant*. The gap between
     *                   these two is the interesting part of any fleet inventory.
     *  - [priority]   — the chain currently installed (resolved once at voice-stack init, and
     *                   re-installed when an account push flips it — so a prefs read can disagree
     *                   with this, which is the stored-vs-running trap that has caught three
     *                   threads in a week).
     *  - [running]    — the one that would lead a turn started now: [getPrimaryProviderType].
     *
     * A pure read: no I/O, no session side effects, safe to call from the HTTP thread.
     */
    data class Capability(
        val registered: List<ProviderType>,
        val available: List<ProviderType>,
        val priority: List<ProviderType>,
        val running: ProviderType?,
    )

    fun capability(): Capability {
        val registered = providers.keys.toList()
        return Capability(
            registered = registered,
            available = registered.filter { runCatching { providers[it]?.isAvailable() == true }.getOrDefault(false) },
            priority = providerPriority,
            running = getPrimaryProviderType(),
        )
    }

    /**
     * Set the Deepgram `endpointing` silence threshold (ms) for subsequent sessions. The cascade
     * Dialog loop raises this (~1000ms) so a mid-thought pause in a back-and-forth doesn't finalize
     * early; commands/initial inquiries keep the snappy 400ms default. No-op if Deepgram isn't registered.
     *
     * Applies to EVERY DeepgramSttProvider instance, not just [ProviderType.DEEPGRAM]: the streaming
     * Gemini lane is the same class on gemini-stt-stream, which maps this onto Gemini's silenceDurationMs.
     * Keyed by type alone, a forced streaming-Gemini session (sttBench) would keep 400 ms and cut mid-thought.
     */
    fun setEndpointingMs(ms: Int) {
        providers.values.filterIsInstance<DeepgramSttProvider>().forEach { it.endpointingMs = ms }
    }

    /** Test seam: the endpointing each streaming instance would send. */
    internal fun endpointingMsForTest(type: ProviderType): Int? =
        (providers[type] as? DeepgramSttProvider)?.endpointingMs

    /**
     * Get all available provider types
     */
    fun getAvailableProviders(): List<ProviderType> {
        return providerPriority.filter { providers[it]?.isAvailable() == true }
    }

    /**
     * Start an STT session using the best available provider.
     *
     * @param listener Callback for STT events
     * @param preferredType Optional preferred provider type
     * @return true if session started successfully
     */
    fun startSession(listener: SttListener, preferredType: ProviderType? = null): Boolean {
        // Cancel any existing session
        cancelSession()

        // Select provider
        val provider = if (preferredType != null && providers[preferredType]?.isAvailable() == true) {
            providers[preferredType]
        } else {
            // Use priority order
            providerPriority
                .mapNotNull { providers[it] }
                .firstOrNull { it.isAvailable() }
        }

        if (provider == null) {
            Log.e(TAG, "No STT provider available")
            listener.onError("No STT provider available", isRecoverable = false)
            return false
        }

        Log.i(TAG, "Starting STT session with provider: ${provider.providerId}")

        activeProvider = provider
        activeListener = listener

        // Wrap listener to handle fallback
        val wrappedListener = if (enableFallback) {
            FallbackListener(listener, provider, this)
        } else {
            listener
        }

        provider.startSession(wrappedListener)
        return true
    }

    /**
     * Stream audio to the active provider
     *
     * @param audioData PCM audio bytes
     */
    fun streamAudio(audioData: ByteArray) {
        activeProvider?.streamAudio(audioData)
    }

    /**
     * Signal end of audio input
     */
    fun endAudioStream() {
        activeProvider?.endAudioStream()
    }

    /**
     * Cancel the current session
     */
    fun cancelSession() {
        activeProvider?.cancelSession()
        activeProvider = null
        activeListener = null
    }

    /**
     * Release all providers
     */
    fun release() {
        cancelSession()
        providers.values.forEach { it.release() }
        providers.clear()
    }

    /**
     * Listener wrapper that handles fallback to secondary provider on error
     */
    private class FallbackListener(
        private val originalListener: SttListener,
        private val primaryProvider: SttProvider,
        private val manager: SttProviderManager
    ) : SttListener {
        private var hasFinalResult = false
        private var hasTriedFallback = false

        override fun onSessionStarted() {
            originalListener.onSessionStarted()
        }

        override fun onInterimResult(text: String) {
            originalListener.onInterimResult(text)
        }

        override fun onFinalResult(text: String) {
            hasFinalResult = true
            originalListener.onFinalResult(text)
        }

        override fun onNoSpeechDetected() {
            // 🔴 S's finding: Android's NO_MATCH / SPEECH_TIMEOUT route HERE by design, so a
            // recogniser that binds and then returns NO_MATCH forever used to dead-end the lane
            // as completely as ERROR_CLIENT — and silently, because this path consulted nothing.
            if (tryFallback(SttFallbackPolicy.Outcome.NO_RESULT)) return
            originalListener.onNoSpeechDetected()
        }

        override fun onError(error: String, isRecoverable: Boolean) {
            val outcome = if (isRecoverable) SttFallbackPolicy.Outcome.RECOVERABLE_ERROR
                          else SttFallbackPolicy.Outcome.FATAL_ERROR
            if (tryFallback(outcome)) return
            originalListener.onError(error, isRecoverable)
        }

        /** One decision, one place — the two no-result paths used to disagree by omission.
         *  Returns true when the turn has been handed to another provider. */
        private fun tryFallback(outcome: SttFallbackPolicy.Outcome): Boolean {
            if (!SttFallbackPolicy.shouldFallBack(
                    hadFinalResult = hasFinalResult,
                    alreadyTried = hasTriedFallback,
                    outcome = outcome,
                    isFirstSessionEver = !manager.firstSessionDone,
                )
            ) return false
            hasTriedFallback = true
            val fallbackProvider = manager.providerPriority
                .mapNotNull { manager.providers[it] }
                .filter { it != primaryProvider && it.isAvailable() }
                .firstOrNull()
            if (fallbackProvider == null) {
                Log.w(TAG, "DROP: primary produced no result ($outcome) and NO fallback rung is " +
                    "available — this lane is dead-ended for this turn")
                return false
            }
            if (manager.fallbackGate?.invoke(primaryProvider, fallbackProvider) == false) {
                Log.w(TAG, "DROP: fallback ${primaryProvider.providerId} → ${fallbackProvider.providerId} REFUSED by the " +
                    "gate ($outcome): not the key's fault, so credits do not pay (John 10-12, \"Yes - A\")")
                return false
            }
            Log.w(TAG, "Primary produced no result ($outcome), falling back to: ${fallbackProvider.providerId}")
            manager.activeProvider = fallbackProvider
            fallbackProvider.startSession(this)
            return true
        }

        override fun onSessionEnded() {
            manager.firstSessionDone = true   // the dead-end probe is a ONE-SHOT, not per turn
            originalListener.onSessionEnded()
        }
    }
}
