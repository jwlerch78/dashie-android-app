package com.dashieapp.Dashie.halite.voice.stt

import android.os.Handler
import android.os.Looper
import android.util.Log
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import com.dashieapp.Dashie.voice.realtime.LiveTokenClient
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import org.json.JSONObject

/**
 * Deepgram Cloud STT Provider (via Edge Function Proxy)
 *
 * Connects to Supabase Edge Function which proxies to Deepgram WebSocket.
 * This keeps the Deepgram API key secure on the server - devices only need
 * the Supabase anon key, not the actual Deepgram API key.
 *
 * Features:
 * - Real-time streaming transcription
 * - Interim results for responsive UI
 * - End-of-speech detection via utterance_end
 * - Smart formatting and punctuation
 * - API key security (key never leaves server)
 *
 * Architecture:
 *   Android App (WebSocket) → Edge Function (WebSocket) → Deepgram (WebSocket)
 *
 * Docs: https://developers.deepgram.com/docs/getting-started-with-live-streaming-audio
 *
 * Contract 196 (A, 2026-10-08): the SAME class drives the Gemini Live lane. `gemini-stt-stream`
 * translates Gemini into Deepgram's own frames server-side, so a second instance pointed at that
 * function is the whole device half — one transcript parser, no hand-mirror. The defaults keep
 * every existing call site byte-identical.
 */
class DeepgramSttProvider(
    endpointPath: String = DEEPGRAM_ENDPOINT,
    override val providerId: String = "deepgram",
    override val displayName: String = "Deepgram (Cloud)",
) : SttProvider {
    companion object {
        private const val TAG = "DeepgramStt"
        const val DEEPGRAM_ENDPOINT = "deepgram-stt-stream"
        const val GEMINI_STREAM_ENDPOINT = "gemini-stt-stream"
        // Edge function proxy — the vendor API key stays secure on the server.
        // URL + anon key derived from the flavor-aware BuildConfig so the
        // proxy hits the matching Supabase project (staging vs prod).
        // SUPABASE_URL is empty for the firetv flavor, which doesn't use voice.
        internal fun edgeFunctionUrl(supabaseUrl: String, path: String): String =
            supabaseUrl.takeIf { it.isNotBlank() }
                ?.let { "wss://" + it.removePrefix("https://") + "/functions/v1/" + path }
                ?: ""
        private val SUPABASE_ANON_KEY = com.dashieapp.Dashie.BuildConfig.SUPABASE_ANON_KEY
    }

    private val EDGE_FUNCTION_URL = edgeFunctionUrl(com.dashieapp.Dashie.BuildConfig.SUPABASE_URL, endpointPath)
    /** Test seam only (SttGeminiChainTest's 401 leg): a local MockWebServer instead of the flavor's project. */
    internal var edgeUrlOverride: String? = null

    /**
     * Resolves the WS Bearer at connect time (set by [com.dashieapp.Dashie.halite.voice.VoicePipelineCoordinator]):
     * a logged-in device's account JWT, or an anonymous kiosk's minted STT token
     * ([SttCredentialProvider]). Null / unset → the legacy [SUPABASE_ANON_KEY] fallback (which only
     * streams while the proxy's `stt_auth_enforce` flag is OFF). Build plan §3.2 (WS2).
     */
    var credentialProvider: (() -> String?)? = null

    /**
     * BYOK streaming (HV step 2): when set, every session first takes a household-key Gemini token and
     * sends it as [LiveTokenClient.HEADER], so the relay serves it on the household's own key. No token
     * ⇒ the session fails RECOVERABLE before any socket opens, and the chain's next rung takes the turn
     * (S2: Gemini on Dashie credits). A refused key is swapped to credits by the SERVER mid-session.
     */
    var liveTokenSource: LiveTokenCache? = null

    /** BYOK only: may THIS session's failure hand the turn to the credits rung? (John 10-12, "Yes - A".) False at
     *  each session start; set true only when the token never came for a reason that may pay
     *  ([KeyFaultPolicy.mintFailureMayUseCredits]). A failure AFTER the token (a socket that dies, a 5xx, a timeout)
     *  is not the key's fault and leaves it false: the turn ends with its error instead of spending credits. Read by
     *  the factory's [SttProviderManager.fallbackGate]. */
    @Volatile var creditsFallbackAllowed = false
    private var liveToken: String? = null

    // Configuration
    private var sampleRate: Int = 16000
    private var enableInterimResults: Boolean = true
    private var utteranceEndMs: Int = 1000  // Silence threshold before utterance ends
    // Deepgram 'endpointing' (speech_final silence threshold), sent per session. 400ms = snappy
    // for commands; the cascade Dialog loop raises it (~1000ms via SttProviderManager.setEndpointingMs)
    // so a mid-thought pause in a back-and-forth doesn't finalize the utterance early.
    var endpointingMs: Int = 400

    // OkHttp client for WebSocket
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS) // No timeout for streaming
        .writeTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    // WebSocket connection
    private var webSocket: WebSocket? = null
    private val handler = Handler(Looper.getMainLooper())

    // Session state
    private var listener: SttListener? = null
    private var isSessionActive = false
    private var hasReceivedFinalResult = false

    /**
     * Set once [endAudioStream] has sent `{"type":"Finalize"}`.
     *
     * Deepgram answers a Finalize with `is_final:true` but **`speech_final:false`** —
     * `speech_final` means "the VAD saw end-of-speech", and a Finalize-flush is not
     * that. It marks the flush with `from_finalize:true` instead. Completing only on
     * `speech_final` therefore ignored Deepgram's actual answer and let the 1200 ms
     * [SttTurnWatchdogs.FINAL_RESULT_TIMEOUT_MS] watchdog synthesise the SAME text a second later.
     *
     * Measured 2026-08-05 on the Samsung: the transcript arrived ~170 ms after
     * endAudioStream, the turn completed at 1201 ms, and 5 of 8 turns took that
     * path — i.e. the watchdog was the primary route, not a safety net.
     */
    private var finalizeSent = false
    private var lastInterimText = ""

    // Accumulated transcript (for multi-utterance)
    private var accumulatedTranscript = StringBuilder()

    // Turn timers (silence #4, post-Finalize #3) — see SttTurnWatchdogs.
    private val watchdogs = SttTurnWatchdogs(handler)
    private val MAX_RECONNECTS = 1           // FB20: at most one silent early-connect reconnect
    private val MAX_RECONNECT_BUFFER = 400   // ~40s of 100ms chunks — bound the reconnect buffer

    /** Null = always available (Deepgram). The S2 Gemini stream rungs set it to "has a usable account JWT":
     *  gemini-stt-stream 401s without one, so a signed-out session must start on a later rung instead. */
    var availabilityGate: (() -> Boolean)? = null

    override fun isAvailable(): Boolean = availabilityGate?.invoke() ?: true

    override suspend fun initialize(config: SttConfig): Boolean {
        sampleRate = config.sampleRate
        enableInterimResults = config.enableInterimResults
        utteranceEndMs = config.endOfSpeechTimeoutMs.toInt()

        Log.i(TAG, "Initialized - using edge function proxy (API key secure on server)")
        return isAvailable()
    }

    // Track if we've received the "ready" message from edge function
    private var isEdgeFunctionReady = false

    // FB20: swallow a transient early-connect drop ("WebSocket error: null" right after connect,
    // edge cold start) by reconnecting silently ONCE — while buffering the mic audio and flushing
    // it on reconnect, so nothing is lost and the user doesn't see a connecting/error flash.
    private var reconnectAttempts = 0
    private var isReconnecting = false
    private val reconnectBuffer = mutableListOf<ByteArray>()
    private var reconnectCap = MAX_RECONNECT_BUFFER
    // BYOK only: ONE retry on the household key after `ready` (John 10-12 "Retry the key first"). See ByokMidTurnRetry.
    private val retry = ByokMidTurnRetry(handler)

    // DG_TIMING + STT_END (HV) — see SttTurnTelemetry.
    private val telemetry = SttTurnTelemetry(TAG, endpointPath)

    override fun startSession(listener: SttListener) {
        if (isSessionActive) {
            Log.w(TAG, "Session already active, cancelling previous")
            cancelSession()
        }

        this.listener = listener
        isSessionActive = true
        isEdgeFunctionReady = false
        hasReceivedFinalResult = false
        finalizeSent = false
        lastInterimText = ""
        accumulatedTranscript.clear()
        reconnectAttempts = 0
        isReconnecting = false
        synchronized(reconnectBuffer) { reconnectBuffer.clear() }
        reconnectCap = MAX_RECONNECT_BUFFER
        retry.reset()
        telemetry.begin()

        Log.i(TAG, "Starting STT session via edge function proxy ($providerId)")
        val source = liveTokenSource
        liveToken = null
        creditsFallbackAllowed = false
        if (source == null) { connect(); return }
        // Audio arriving before the token reuses the FB20 buffer and is flushed on the socket's open.
        isReconnecting = true
        source.acquire { token ->
            handler.post {
                if (!isSessionActive || this.listener !== listener) return@post
                if (token == null) {
                    creditsFallbackAllowed = com.dashieapp.Dashie.halite.voice.KeyFaultPolicy
                        .mintFailureMayUseCredits(source.lastFailure)
                    telemetry.endReason = "byok_no_token"
                    listener.onError("byok_token_unavailable", isRecoverable = true)
                    endSession()
                } else {
                    liveToken = token
                    connect()
                }
            }
        }
    }

    /** Open (or reopen) the edge-proxy WebSocket. Shared by the initial connect and the FB20
     *  silent reconnect. */
    private fun connect() {
        isEdgeFunctionReady = false
        // Auth: the account JWT (logged-in) or a minted STT token (anonymous kiosk), resolved at
        // connect time; falls back to the anon key when no credential is available yet (legacy —
        // only accepted while the proxy's stt_auth_enforce flag is OFF). apikey stays the anon key
        // (the Supabase platform gateway header). Build plan §3.2 (WS2).
        val bearer = credentialProvider?.invoke() ?: SUPABASE_ANON_KEY
        val request = Request.Builder()
            .url(edgeUrlOverride ?: EDGE_FUNCTION_URL)
            .addHeader("Authorization", "Bearer $bearer")
            .addHeader("apikey", SUPABASE_ANON_KEY)
            .addHeader("X-Utterance-End-Ms", utteranceEndMs.toString())
            .addHeader("X-Endpointing-Ms", endpointingMs.toString())
            .apply { liveToken?.let { addHeader(LiveTokenClient.HEADER, it) } }
            .build()
        webSocket = okHttpClient.newWebSocket(request, DeepgramWebSocketListener())
    }

    override fun streamAudio(audioData: ByteArray) {
        if (!isSessionActive) {
            return
        }

        // Reset silence watchdog when we send audio
        resetSilenceWatchdog()

        // FB20: while reconnecting, buffer audio (bounded) to flush on the new socket's open —
        // don't send to the dead socket (it would be lost).
        if (isReconnecting) {
            synchronized(reconnectBuffer) {
                if (reconnectBuffer.size < reconnectCap) reconnectBuffer.add(audioData)
            }
            return
        }

        // Send audio as binary
        if (webSocket?.send(audioData.toByteString()) == true) {
            telemetry.addSent(audioData.size)
            if (liveTokenSource != null) retry.record(audioData)
        }
    }

    override fun endAudioStream() {
        if (!isSessionActive) {
            return
        }

        Log.d(TAG, "End of audio stream signaled")

        // Force a final NOW: the proxy handles {"type":"Finalize"} by closing the
        // Deepgram session, which flushes the pending final transcript. (Sending
        // empty bytes did NOT finalize, so end-of-speech fell through to the ~3s
        // watchdog — the "VAD waits 3s" bug.)
        finalizeSent = true
        // The retry has no live session yet: Finalize goes out at its `ready` (after the replayed audio), and the
        // user's wait starts NOW, so the deadline does too.
        if (retry.active) { retry.armDeadline { retryFailed("timed out") }; return }
        // A (re)connecting socket: sending now would put Finalize AHEAD of the buffered audio (or nowhere, before the
        // token). onOpen sends it after the flush.
        if (!isReconnecting) webSocket?.send("{\"type\":\"Finalize\"}")

        // Backup watchdog if the final still doesn't arrive.
        startFinalResultWatchdog()
    }

    /** The socket died after `ready`: one more socket on the household key, never credits. Main thread. */
    private fun startRetry(why: String?) {
        val source = liveTokenSource ?: return
        if (!isSessionActive) return
        val replayed = retry.begin()
        PersistentLog.warn(TAG, "BYOK_RETRY: socket died after ready ($why) → one retry on the household key, " +
            "replaying ${replayed.size} chunk(s), no credits (John 10-12 \"Retry the key first\")")
        cancelSilenceWatchdog(); cancelFinalResultWatchdog()
        lastInterimText = ""        // the replay re-produces it
        webSocket = null            // the dead socket is stale from here (isStale)
        isEdgeFunctionReady = false
        synchronized(reconnectBuffer) { reconnectBuffer.addAll(0, replayed); reconnectCap = MAX_RECONNECT_BUFFER + replayed.size }
        if (finalizeSent) retry.armDeadline { retryFailed("timed out") }
        val l = listener
        source.acquire { token ->
            handler.post {
                if (!isSessionActive || listener !== l || !retry.active) return@post
                if (token == null) {
                    creditsFallbackAllowed = com.dashieapp.Dashie.halite.voice.KeyFaultPolicy
                        .mintFailureMayUseCredits(source.lastFailure)
                    retryFailed("got no token")
                } else { liveToken = token; connect() }
            }
        }
    }

    /** The one path John's ruling accepts: the key failed twice. Loud, and it names where the turn went. */
    private fun retryFailed(how: String) {
        if (!isSessionActive) return
        retry.cancelDeadline()
        PersistentLog.warn(TAG, "DROP: STT-BYOK: household key failed twice (socket died after ready; retry $how) → " +
            (if (creditsFallbackAllowed) "credits (the mint says the KEY is at fault)" else "turn ended, no credits") +
            " (\"Yes - A\", \"Retry the key first\")")
        telemetry.endReason = "byok_retry_failed"
        listener?.onError("Connection error: retry $how", isRecoverable = true)
        endSession()
    }

    override fun cancelSession() {
        if (!isSessionActive) {
            return
        }

        Log.d(TAG, "Cancelling session")
        telemetry.endReason = "cancel"
        endSession(notifyListener = false)
    }

    override fun release() {
        cancelSession()
        okHttpClient.dispatcher.executorService.shutdown()
    }

    // Note: Edge function handles all Deepgram configuration (model, language, etc.)
    // No need to build URL params - just send audio and receive transcripts

    private fun endSession(notifyListener: Boolean = true) {
        if (isSessionActive) {
            telemetry.logEnd(finalizeSent, endpointingMs)
        }
        isSessionActive = false
        cancelSilenceWatchdog()
        cancelFinalResultWatchdog()
        retry.cancelDeadline()

        // Close WebSocket
        webSocket?.close(1000, "Session ended")
        webSocket = null

        if (notifyListener) {
            handler.post {
                listener?.onSessionEnded()
                listener = null
            }
        } else {
            listener = null
        }
    }

    private fun resetSilenceWatchdog() {
        // Only start watchdog after we've received some speech
        if (lastInterimText.isEmpty()) {
            return
        }

        watchdogs.resetSilence {
            if (isSessionActive && !hasReceivedFinalResult && buildFinalTranscript().isNotEmpty()) {
                Log.d(TAG, "Silence watchdog triggered - finalizing accumulated + interim")
                telemetry.endReason = "silence_watchdog"
                handleFinalResult(buildFinalTranscript())
            }
        }
    }

    private fun cancelSilenceWatchdog() = watchdogs.cancelSilence()

    private fun startFinalResultWatchdog() {
        watchdogs.startFinalResult {
            if (isSessionActive && !hasReceivedFinalResult) {
                Log.w(TAG, "Final result watchdog triggered")
                val text = buildFinalTranscript()
                if (text.isNotEmpty()) {
                    telemetry.endReason = "final_watchdog"
                    handleFinalResult(text)
                } else {
                    telemetry.endReason = "final_watchdog_empty"
                    handler.post {
                        listener?.onNoSpeechDetected()
                        endSession()
                    }
                }
            }
        }
    }

    private fun cancelFinalResultWatchdog() = watchdogs.cancelFinalResult()

    /**
     * The complete utterance = every finalized segment (accumulatedTranscript) PLUS any pending
     * interim that Deepgram hasn't finalized yet (lastInterimText, cleared on each is_final so it
     * only ever holds words BEYOND the last final). Finalizing off accumulatedTranscript alone
     * dropped that tail — in dialog mode endpointing(1000ms) ties utterance_end_ms(1000ms), so
     * UtteranceEnd routinely fired before speech_final, taking the finals and losing the last
     * interim words (~50% tail-drop). Combine them so no finalize path loses the tail.
     */
    private fun buildFinalTranscript(): String {
        val sb = StringBuilder(accumulatedTranscript)
        if (lastInterimText.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append(" ")
            sb.append(lastInterimText)
        }
        return sb.toString().trim()
    }

    private fun handleFinalResult(text: String) {
        if (hasReceivedFinalResult) {
            return
        }

        hasReceivedFinalResult = true
        telemetry.endWords = text.split(' ').count { it.isNotBlank() }
        cancelSilenceWatchdog()
        cancelFinalResultWatchdog()

        handler.post {
            listener?.onFinalResult(text)
            endSession()
        }
    }

    /**
     * WebSocket listener for edge function proxy
     */
    private inner class DeepgramWebSocketListener : WebSocketListener() {
        // Socket-identity guard: sessions cycle back-to-back (the cascade Dialog re-listens
        // every turn), and `isSessionActive` is already true again for the NEXT session when a
        // late onFailure/onClosed from the PREVIOUS socket arrives — which killed the new
        // session or promoted the previous turn's transcript as its final result. Every
        // callback bails unless it belongs to the CURRENT socket. (Master plan WS-A.3.)
        private fun isStale(webSocket: WebSocket): Boolean {
            val stale = webSocket !== this@DeepgramSttProvider.webSocket
            if (stale) Log.d(TAG, "Ignoring event from stale WebSocket")
            return stale
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (isStale(webSocket)) return
            Log.i(TAG, "WebSocket connected to edge function proxy")
            // FB20: after a silent reconnect, flush the audio buffered during the gap so nothing
            // is lost, then resume live streaming. (The edge queues it until Deepgram is ready.)
            if (isReconnecting) {
                synchronized(reconnectBuffer) {
                    if (reconnectBuffer.isNotEmpty()) {
                        Log.i(TAG, "FB20: flushing ${reconnectBuffer.size} buffered audio chunk(s) on reconnect")
                        reconnectBuffer.forEach {
                            try { if (webSocket.send(it.toByteString())) telemetry.addSent(it.size) } catch (_: Exception) {}
                        }
                        reconnectBuffer.clear()
                    }
                }
                isReconnecting = false
                // FB20: Finalize deferred by endAudioStream goes out AFTER the flushed audio. (A retry sends it at `ready`.)
                if (finalizeSent && !retry.active) webSocket.send("{\"type\":\"Finalize\"}")
            }
            // Don't call onSessionStarted yet - wait for 'ready' message from edge function
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (isStale(webSocket)) return
            try {
                parseDeepgramResponse(text)
            } catch (e: Exception) {
                Log.e(TAG, "Error parsing Deepgram response: ${e.message}")
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (isStale(webSocket)) return
            Log.w(TAG, "WebSocket error: ${t.message}")
            if (!isSessionActive) return
            // "Retry the key first" (John 10-12): a BYOK socket that dies AFTER `ready` gets ONE more socket on the
            // household key. Buffer from now; the retry itself starts on the main thread.
            if (ByokMidTurnRetry.shouldRetry(liveTokenSource != null, isEdgeFunctionReady, hasReceivedFinalResult, retry.used)) {
                isReconnecting = true
                handler.post { startRetry(t.message) }
                return
            }
            if (retry.used) { handler.post { retryFailed("died too (${t.message})") }; return }
            // FB20: swallow a transient early-connect drop (before 'ready', before any transcript)
            // by reconnecting silently ONCE. Audio keeps buffering (streamAudio) while
            // isReconnecting, and flushes on the new socket's onOpen — nothing lost, no
            // connecting/error flash. A later or repeated failure surfaces the error normally.
            if (!isEdgeFunctionReady && !hasReceivedFinalResult && reconnectAttempts < MAX_RECONNECTS && !retry.used) {
                reconnectAttempts++
                isReconnecting = true
                Log.i(TAG, "FB20: transient early WS failure — silent reconnect #$reconnectAttempts")
                handler.post { if (isSessionActive) connect() }
                return
            }
            telemetry.endReason = "socket_error"
            handler.post {
                listener?.onError("Connection error: ${t.message}", isRecoverable = true)
                endSession()
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (isStale(webSocket)) return
            Log.d(TAG, "WebSocket closed: $code - $reason")
            if (isSessionActive && !hasReceivedFinalResult) {
                // Connection closed before we got a result
                val text = buildFinalTranscript()
                telemetry.endReason = if (text.isNotEmpty()) "socket_closed" else "socket_closed_empty"
                if (text.isNotEmpty()) {
                    handleFinalResult(text)
                } else {
                    handler.post {
                        listener?.onNoSpeechDetected()
                        endSession()
                    }
                }
            }
        }
    }

    /**
     * Parse response from edge function proxy
     *
     * Edge function messages:
     * - { "type": "ready" } - Deepgram connection established
     * - { "type": "error", "message": "..." } - Error from edge function
     * - { "type": "SpeechStarted" } - VAD detected speech
     * - { "type": "UtteranceEnd" } - Utterance ended
     * - { "channel": {...} } - Deepgram transcript results
     */
    private fun parseDeepgramResponse(json: String) {
        val response = JSONObject(json)
        val type = response.optString("type", "")

        when (type) {
            "ready" -> {
                // Edge function confirms Deepgram connection is ready
                Log.i(TAG, "Edge function ready - Deepgram streaming active")
                telemetry.logReady()
                isEdgeFunctionReady = true
                val ws = webSocket
                handler.post {
                    if (retry.active) {
                        // The retry is live. The coordinator already has its session (no second onSessionStarted, which
                        // would restart the audio pump); a Finalize the user already gave goes out after the replay.
                        PersistentLog.info(TAG, "BYOK_RETRY: ready after ${retry.onReady()}ms on the household key")
                        if (finalizeSent) { ws?.send("{\"type\":\"Finalize\"}"); startFinalResultWatchdog() }
                    } else listener?.onSessionStarted()
                    if (com.dashieapp.Dashie.BuildConfig.DEBUG && liveTokenSource != null) ByokMidTurnRetry.debugOnByokReady?.invoke {
                        (isSessionActive && ws != null && webSocket === ws).also { if (it) ws!!.cancel() }
                    }
                }
            }

            "error" -> {
                val message = response.optString("message", "Unknown error")
                val code = response.optString("code", "")
                Log.e(TAG, "Edge function error: $message (code=$code)")
                // A credit reject (deepgram-stt-stream gate) is TERMINAL — mark it
                // non-recoverable so SttProviderManager does NOT fall back to HA-Assist
                // (a silent degrade whose auth failure also masks the real cause, FB21),
                // and pass the code straight through so the coordinator shows the clean
                // out-of-credits prompt instead of a generic red error.
                val terminal = code == "insufficient_credits"
                telemetry.endReason = "server_error"
                handler.post {
                    listener?.onError(
                        if (terminal) "insufficient_credits" else "Deepgram error: $message",
                        isRecoverable = !terminal
                    )
                    endSession()
                }
            }

            "SpeechStarted" -> {
                Log.d(TAG, "Speech started")
            }

            "UtteranceEnd" -> {
                // Combine finals + pending interim — do NOT take accumulatedTranscript alone
                // (that dropped the tail when UtteranceEnd raced ahead of speech_final).
                val combined = buildFinalTranscript()
                Log.d(TAG, "Utterance end — final='$combined' (accum='${accumulatedTranscript.toString().trim()}' + interim='$lastInterimText')")
                if (combined.isNotEmpty()) {
                    telemetry.endReason = "utterance_end"
                    handleFinalResult(combined)
                }
            }

            "Metadata" -> {
                val requestId = response.optString("request_id", "")
                Log.d(TAG, "Session metadata: requestId=$requestId")
            }

            else -> {
                // Check for Deepgram transcript results (has "channel" field)
                if (response.has("channel")) {
                    parseTranscriptResult(response)
                } else if (type.isNotEmpty()) {
                    Log.d(TAG, "Unknown message type: $type")
                }
            }
        }
    }

    /**
     * Parse Deepgram transcript result
     */
    private fun parseTranscriptResult(response: JSONObject) {
        val channel = response.optJSONObject("channel") ?: return
        val alternatives = channel.optJSONArray("alternatives") ?: return

        if (alternatives.length() == 0) return

        val firstAlt = alternatives.getJSONObject(0)
        val transcript = firstAlt.optString("transcript", "")

        if (transcript.isEmpty()) return

        val isFinal = response.optBoolean("is_final", false)
        val speechFinal = response.optBoolean("speech_final", false)
        // Deepgram's explicit marker for "this is the Finalize flush you asked for".
        val fromFinalize = response.optBoolean("from_finalize", false)

        Log.d(TAG, "Transcript: '$transcript' (final=$isFinal, speechFinal=$speechFinal" +
            (if (fromFinalize) ", fromFinalize=true" else "") + ")")

        telemetry.logResult(response.optDouble("start", 0.0), response.optDouble("duration", 0.0),
            isFinal, speechFinal, transcript)

        if (isFinal) {
            // Accumulate final results (Deepgram sends multiple finals for long speech)
            if (accumulatedTranscript.isNotEmpty()) {
                accumulatedTranscript.append(" ")
            }
            accumulatedTranscript.append(transcript)
            retry.clearOnFinal()     // the audio behind this text is no longer needed for a replay
            // This segment is now finalized — the interim that was building it is redundant.
            // Clear it so buildFinalTranscript() only ever appends a GENUINELY-pending tail
            // (words spoken after this final), never a duplicate of what we just accumulated.
            lastInterimText = ""

            // End of utterance on ANY of three signals, not just speech_final:
            //   speechFinal  — Deepgram's VAD saw end-of-speech (the natural case)
            //   fromFinalize — this IS the flush answering our Finalize
            //   finalizeSent — we asked to finalize and a final came back; some
            //                  responses omit from_finalize, and waiting for a
            //                  speech_final that will never arrive costs the full
            //                  1200 ms watchdog for a transcript already in hand.
            if (speechFinal || fromFinalize || finalizeSent) {
                // natural_final = the ENGINE ended the turn (Gemini silenceDurationMs / Deepgram
                // endpointing, timer #1). finalize_answer = it answered OUR Finalize (device VAD, #2).
                telemetry.endReason = if (speechFinal && !finalizeSent) "natural_final" else "finalize_answer"
                handleFinalResult(buildFinalTranscript())
            }
        } else {
            // Interim result
            lastInterimText = transcript
            handler.post {
                listener?.onInterimResult(transcript)
            }
        }
    }
}
