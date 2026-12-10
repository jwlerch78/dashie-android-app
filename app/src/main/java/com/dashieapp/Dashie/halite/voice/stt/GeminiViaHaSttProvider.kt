package com.dashieapp.Dashie.halite.voice.stt

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.util.LocalHostsTrustingHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * BYOK Gemini speech-to-text, through the household's Home Assistant (D5: Gemini replaces Deepgram
 * in the HA edition's console + APK release).
 *
 * Path (S2, since HV's relay `dd315c4`): `POST {ha}/api/dashie_voice/voice/stt-relay` first ([GeminiSttRelay]),
 * which passes the add-on's status and reason through. On an older dashie_voice (404 with no relay header) it falls
 * back, once per process, to the original path below, whose failures arrive flattened.
 *
 * Original path: device → `POST {ha}/api/stt/<Dashie Voice STT (Gemini) entity>` with the device's OWN HA
 * token (the exact request [HaSttEngineDirectProvider] sends) → the dashie_voice integration →
 * the add-on with the bridge secret, `?engine=gemini` → Google, on the key stored on the box.
 * So the raw Gemini key and the bridge secret never reach this device. Not an Assist pipeline,
 * so there is no intent stage (BACKLOG row 191 does not apply to this row).
 *
 * 🔴 NO SILENT FALLBACK (O, condition 2): if the entity cannot be found, or HA/the add-on refuses,
 * this reports an error. It never transcribes through `ha_engine`'s entity or anything else. It is the
 * LAST rung of the S2 `gemini` chain and LEADS it when signed out ([SttProviderFactory.resolvePriority]).
 */
class GeminiViaHaSttProvider(private val context: Context?) : HaSttEngineDirectProvider() {
    companion object {
        private const val TAG = "GeminiViaHaStt"
        /** dashie-voice-integration `const.py` — cross-repo contract, see its CONTRACTS.md. */
        const val PLATFORM = "dashie_voice"
        const val UNIQUE_ID = "dashie_voice_stt_gemini"
        /** HA's name-derived id for "Dashie Voice STT (Gemini)"; only a fallback rung. */
        const val DEFAULT_ENTITY_ID = "stt.dashie_voice_stt_gemini"
        private val WAV = "audio/wav".toMediaType()
        /** Detected once per PROCESS (O: per-turn re-probing makes the fallback's cost scale with use). An update of
         *  dashie_voice is seen on the next app start. */
        @Volatile internal var relayMissing = false
    }

    // The relay waits on the add-on, which waits on Google: allow the add-on's own 60 s budget plus margin.
    private val relayHttp = LocalHostsTrustingHttpClient.builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    override val providerId = "gemini"
    override val displayName = "Gemini (via Home Assistant)"

    private val resolver = HaEntityIdResolver(PLATFORM, UNIQUE_ID, DEFAULT_ENTITY_ID)
    @Volatile private var cachedEntityId: String? = null

    /** HA reachable is all this side can know; whether a Gemini key is stored, the add-on says (503). */
    override fun isAvailable(): Boolean = haOrigin.isNotEmpty() && currentToken().isNotEmpty() &&
        // S2 debug window: never reach HA while it is armed (a credits-leg proof on a tablet whose HA is excluded).
        !com.dashieapp.Dashie.halite.voice.SttProviderFactory.sttKeyPathSkipped()

    override fun onInitialize(config: SttConfig): Boolean {
        super.onInitialize(config)   // origin + token; the inherited engine id is ignored here
        Log.i(TAG, "Initialized (origin=${haOrigin.ifBlank { "none" }})")
        return isAvailable()
    }

    // Device-side silero endpointing (~500 ms close) where the APK bundles it, as Sherpa does, to
    // offset the round trip; falls back to the base endpointer otherwise.
    override fun createEndpointer(config: SttConfig): SpeechEndpointer {
        val vad = context?.let { SherpaEngineLoader.sileroVad(it) }
        return if (vad != null) SileroSpeechEndpointer(vad) else super.createEndpointer(config)
    }

    override fun transcribe(pcm: ByteArray, onText: (String?) -> Unit, onError: (String) -> Unit) {
        if (relayMissing) viaEntity(pcm, onText, onError) else viaRelay(pcm, onText, onError)
    }

    /** HV's relay (GeminiSttRelay): the add-on's own status and reason, so a failure can say WHY. */
    private fun viaRelay(pcm: ByteArray, onText: (String?) -> Unit, onError: (String) -> Unit) {
        val req = Request.Builder()
            .url("$haOrigin${GeminiSttRelay.PATH}")
            .addHeader("Authorization", "Bearer ${currentToken()}")
            .post(pcmToWav(pcm).toRequestBody(WAV))
            .build()
        relayHttp.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // HA itself unreachable or the read timed out. Terminal: the relay may have reached the add-on.
                drop("gemini-stt-relay-io", "${e.message}")
                failTerminal("Gemini speech-to-text: Home Assistant didn't answer")
            }
            override fun onResponse(call: Call, response: Response) {
                val body = try { response.body?.string() } catch (_: Exception) { null }
                val code = response.code
                val header = response.header(GeminiSttRelay.HEADER) != null
                runCatching { response.close() }
                when (val out = GeminiSttRelay.classify(code, header, body)) {
                    is GeminiSttRelay.Outcome.Text -> onText(out.text)
                    GeminiSttRelay.Outcome.RelayMissing -> {
                        relayMissing = true
                        drop("gemini-stt-relay-missing", "older dashie_voice (404, no ${GeminiSttRelay.HEADER}); " +
                            "using the STT entity for this process (reasons unavailable there)")
                        viaEntity(pcm, onText, onError)
                    }
                    // 🔴 NEVER retried (no fallback, no second call): an `addon_outcome_unknown` may already be billed.
                    is GeminiSttRelay.Outcome.Fail -> {
                        drop("gemini-stt-relay-${out.code}", "HTTP $code")
                        failTerminal(out.message)
                    }
                }
            }
        })
    }

    private fun drop(marker: String, detail: String) {
        val msg = "DROP: $marker — $detail"
        Log.w(TAG, msg)
        PersistentLog.warn(TAG, msg)
    }

    /** The pre-relay path: HA's STT entity. Its failures arrive flattened (result=error), reason only in the HA log. */
    private fun viaEntity(pcm: ByteArray, onText: (String?) -> Unit, onError: (String) -> Unit) {
        val cached = cachedEntityId
        if (cached != null) { post(cached, pcm, onText, onError); return }
        resolver.resolve(haOrigin, currentToken()) { id, source ->
            if (id == null) {
                val msg = "DROP: gemini-stt-no-entity — no '$UNIQUE_ID' entity on this Home Assistant " +
                    "(dashie_voice integration missing or older than D5); not falling back to another engine"
                Log.w(TAG, msg)
                PersistentLog.warn(TAG, msg)
                onError("Gemini speech-to-text is not set up on your Home Assistant")
                return@resolve
            }
            Log.i(TAG, "Gemini STT entity resolved: $id (via $source)")
            cachedEntityId = id
            post(id, pcm, onText, onError)
        }
    }

    private fun post(entityId: String, pcm: ByteArray, onText: (String?) -> Unit, onError: (String) -> Unit) =
        postToEngine(entityId, pcm, onText, onError,
            onHttpError = { code ->
                // 404 = the entity is gone or was renamed since we cached it: re-resolve next turn.
                if (code == 404) cachedEntityId = null
                Log.w(TAG, "DROP: gemini-stt-http-$code via $entityId — not falling back to another engine")
            },
            // The integration flattens EVERY add-on failure (no payer 503, 402, 502, unavailable, timeout) into
            // HA's 200 `result: error` (HaSttFlattenedErrorTest). Read as text it said "you said nothing"; it is an
            // ERROR whose reason exists only in the HA log (O 2026-10-12: visible failed turn, loud marker).
            onResultError = {
                val msg = "DROP: gemini-stt-via-ha result=error via $entityId — reason only in the Home Assistant log " +
                    "(\"DROP: Dashie Voice STT\"); last rung, nothing runs after it"
                Log.w(TAG, msg)
                PersistentLog.warn(TAG, msg)
                onError("Gemini speech-to-text failed on Home Assistant")
            },
        )
}
