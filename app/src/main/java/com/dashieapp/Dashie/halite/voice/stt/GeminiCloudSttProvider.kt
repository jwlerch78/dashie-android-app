package com.dashieapp.Dashie.halite.voice.stt

import android.content.Context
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
 * Dashie-cloud Gemini STT (D5(i)): one buffered utterance → `POST /functions/v1/gemini-stt` → Google on
 * DASHIE'S key, metered in credits. NOT in any resolved chain (BACKLOG 222): the cloud vendor behind the "Cloud
 * STT" row is chosen on the SERVER, which serves Gemini behind deepgram-stt-stream. Reachable only by forcing the
 * engine (sttBench).
 *
 * Credential: the SAME bearer Deepgram uses ([SttCredentialProvider] — account JWT, or a minted voice token
 * on an anonymous kiosk), so the server identifies and bills the same account.
 *
 * Not the household-key lane: that is [GeminiViaHaSttProvider] (`gemini` row, HA edition).
 */
class GeminiCloudSttProvider(private val context: Context?) : BufferedPostSttProvider() {
    companion object {
        private const val TAG = "GeminiCloudStt"
        private val WAV = "audio/wav".toMediaType()
        private val ENDPOINT =
            com.dashieapp.Dashie.BuildConfig.SUPABASE_URL.takeIf { it.isNotBlank() }
                ?.let { it.trimEnd('/') + "/functions/v1/gemini-stt" } ?: ""
        private val SUPABASE_ANON_KEY = com.dashieapp.Dashie.BuildConfig.SUPABASE_ANON_KEY
    }

    override val providerId = "gemini_cloud"
    override val displayName = "Gemini (Cloud)"

    /** Same contract as [DeepgramSttProvider.credentialProvider]: null → the legacy anon-key fallback. */
    var credentialProvider: (() -> String?)? = null

    private val http = LocalHostsTrustingHttpClient.builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    override fun isAvailable(): Boolean = ENDPOINT.isNotEmpty()

    override fun onInitialize(config: SttConfig): Boolean = isAvailable()

    override fun createEndpointer(config: SttConfig): SpeechEndpointer {
        val vad = context?.let { SherpaEngineLoader.sileroVad(it) }
        return if (vad != null) SileroSpeechEndpointer(vad) else super.createEndpointer(config)
    }

    override fun transcribe(pcm: ByteArray, onText: (String?) -> Unit, onError: (String) -> Unit) {
        val req = Request.Builder()
            .url(ENDPOINT)
            .addHeader("apikey", SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer ${credentialProvider?.invoke() ?: SUPABASE_ANON_KEY}")
            .post(pcmToWav(pcm).toRequestBody(WAV))
            .build()
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = onError("Gemini cloud STT request failed: ${e.message}")
            override fun onResponse(call: Call, response: Response) {
                val body = try { response.body?.string() } catch (_: Exception) { null }
                val code = response.code
                runCatching { response.close() }
                val json = body?.let { runCatching { JSONObject(it) }.getOrNull() }
                if (code !in 200..299 || json == null) {
                    // 402 = out of credits (same signal deepgram-stt-stream sends as a structured close).
                    val err = json?.optString("error").orEmpty()
                    Log.w(TAG, "DROP: gemini-cloud-stt HTTP $code ${err.ifEmpty { "" }}")
                    onError(if (err.isNotEmpty()) err else "Gemini cloud STT HTTP $code")
                    return
                }
                onText(json.optString("transcript"))
            }
        })
    }
}
