package com.dashieapp.Dashie.halite.voice.stt

import android.util.Log
import com.dashieapp.Dashie.util.LocalHostsTrustingHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * HA engine-direct STT (the `ha_engine` transport) — POSTs the captured utterance
 * straight to a Home Assistant STT *engine* (faster-whisper, or any other), with
 * NO Assist pipeline. The lighter cousin of [HaAssistSttProvider] (which streams
 * over WebSocket through a pipeline).
 *
 * Contract (build plan 20260708 §4.2):
 *   POST {haOrigin}/api/stt/{engineId}
 *   header X-Speech-Content: format=wav; codec=pcm; sample_rate=16000; bit_rate=16; channel=1; language=en
 *   body: raw 16-bit mono PCM @16 kHz  → { "text": "...", "result": "success" }
 *
 * ⚠️ The exact header/body shape is the one part §4.3 could not verify without a
 * live mic capture — confirm on-device. We send RAW PCM (codec=pcm) rather than a
 * WAV container, matching HA's streaming STT contract.
 */
open class HaSttEngineDirectProvider : BufferedPostSttProvider() {
    companion object {
        private const val TAG = "HaSttEngineDirect"
        private val PCM = "application/octet-stream".toMediaType()
    }

    override val providerId = "ha_engine"
    override val displayName = "Home Assistant (engine-direct)"

    protected var haOrigin = ""
    private var haToken = ""
    private var haTokenProvider: (() -> String)? = null
    private var engineId = ""

    // The HA token rotates ~every 30 min — resolve it at REQUEST time via the live
    // provider, never the init-time snapshot ("Invalid access token" ~30 min after
    // every app start, 2026-07-13). Snapshot kept only as a last-resort fallback.
    protected fun currentToken(): String =
        haTokenProvider?.invoke()?.takeIf { it.isNotEmpty() } ?: haToken

    private val http = LocalHostsTrustingHttpClient.builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    override fun isAvailable(): Boolean =
        haOrigin.isNotEmpty() && currentToken().isNotEmpty() && engineId.isNotEmpty()

    override fun onInitialize(config: SttConfig): Boolean {
        haOrigin = (config.haUrl ?: "").trimEnd('/')
        haToken = config.haToken ?: ""
        haTokenProvider = config.haTokenProvider
        engineId = config.haSttEngineId ?: ""
        Log.i(TAG, "Initialized (engine=${engineId.ifBlank { "none" }}, origin=${haOrigin.ifBlank { "none" }})")
        return isAvailable()
    }

    override fun transcribe(pcm: ByteArray, onText: (String?) -> Unit, onError: (String) -> Unit) =
        postToEngine(engineId, pcm, onText, onError)

    /**
     * The one HA `/api/stt/{engine}` request. Shared with [GeminiViaHaSttProvider], which differs
     * only in HOW it finds the engine id (seam rule: share the transport, never copy it).
     * [onHttpError] receives the status code so a subclass can react to a 404 (entity gone).
     */
    protected fun postToEngine(
        engine: String, pcm: ByteArray, onText: (String?) -> Unit, onError: (String) -> Unit,
        onHttpError: ((Int) -> Unit)? = null,
        /** HA answered 200 `result: error` (the entity failed). Null = today's ha_engine behaviour: read as no
         *  speech. GeminiViaHa passes a handler so the failure is an ERROR, not "you said nothing" (S2). */
        onResultError: (() -> Unit)? = null,
    ) {
        val req = Request.Builder()
            .url("$haOrigin/api/stt/$engine")
            .addHeader("Authorization", "Bearer ${currentToken()}")
            .addHeader("X-Speech-Content", "format=wav; codec=pcm; sample_rate=$SAMPLE_RATE; bit_rate=16; channel=1; language=en")
            .post(pcm.toRequestBody(PCM))
            .build()
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                onError("HA STT request failed: ${e.message}")
            }
            override fun onResponse(call: Call, response: Response) {
                val body = try { response.body?.string() } catch (_: Exception) { null }
                val code = response.code
                runCatching { response.close() }
                if (code !in 200..299 || body.isNullOrBlank()) { onHttpError?.invoke(code); onError("HA STT HTTP $code"); return }
                val parsed = try { JSONObject(body) } catch (e: Exception) { null }
                val failed = parsed != null && parsed.optString("result", "success") != "success"
                if (failed && onResultError != null) { onResultError(); return }
                onText(if (parsed == null || failed) "" else parsed.optString("text"))
            }
        })
    }
}
