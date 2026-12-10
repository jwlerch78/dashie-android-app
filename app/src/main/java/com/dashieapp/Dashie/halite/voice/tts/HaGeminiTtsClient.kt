package com.dashieapp.Dashie.halite.voice.tts

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * A voice on the HOUSEHOLD'S OWN KEY (Gemini, and since 2026-10-15 ElevenLabs: [speakViaHa]'s voiceProvider): the tablet → its HA → the dashie_voice relay (HV's piece K,
 * dashie-voice-integration 07f19c5) → the add-on → Google. Same raw pcm_24000 stream as the credits
 * source, so playback, AEC and the generation contract are [CloudTtsClient]'s, not a copy.
 *
 * The add-on is the ONE decider of key-vs-credits (byok-tts.js resolveProvider). This client only obeys
 * it: 200 = the key paid; ANY other answer is a [Decline] and the caller pays with credits (or the device
 * voice when credits are exhausted). Structure: .reference/threads/VH-gemini-tts-tablets-structure-20261011.md.
 */
class HaGeminiTtsClient(context: Context) : CloudTtsClient(context, TtsVendor.GEMINI) {

    /** Short timeouts: an unreachable HA must fall to credits in ~2 s, not hang the reply. */
    override val http: OkHttpClient by lazy {
        super.http.newBuilder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
    }

    /**
     * [voiceProvider] null = the Gemini voice (the add-on's default lane, as every tablet asked before 2026-10-15);
     * otherwise the brain's voice_provider value (TtsLadder.PROVIDER_*), and the answer must carry
     * `X-Tts-Provider: <it>` or it is refused as `provider_mismatch` (an older add-on or integration ignores
     * voice_provider and would speak the reply in the Gemini voice).
     */
    fun speakViaHa(
        text: String, voiceName: String, haOrigin: String, haToken: String,
        onStart: () -> Unit, onDone: () -> Unit, onDecline: (Decline) -> Unit,
        voiceProvider: String? = null,
    ) {
        val body = JSONObject().put("text", text).apply {
            voiceName.takeIf { it.isNotBlank() }?.let { put("voice", it) }
            voiceProvider?.let { put("voice_provider", it) }
        }
        val req = Request.Builder()
            .url(haOrigin.trimEnd('/') + PATH)
            .addHeader("Authorization", "Bearer $haToken")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        speakRequest(req, onStart, done = onDone, onFail = { code, err -> onDecline(parseDecline(code, err)) },
            refuse = voiceProvider?.let { want -> { r -> refusal(want, r.header(PROVIDER_HEADER)) } })
    }

    /** Why the key path did not speak. [reason] is the relay's word, or our own for transport failures. */
    data class Decline(val reason: String, val provider: String? = null, val status: String? = null, val httpCode: Int) {
        /** The add-on already wrote the account-side key_health row when it said this (row-before-409),
         *  so a forced balance read now shows the "Voice key error" pill on THIS turn. */
        val keyFailed: Boolean get() = reason == "key_failed"
        /** The relay/add-on cannot serve this vendor (too old): skip the key path a while, like relay_missing. */
        val routeMissing: Boolean get() = reason in setOf("unreachable", "relay_missing", "addon_unavailable", "provider_mismatch")
        /** An expected route (keyless household), not a fault. */
        val expected: Boolean get() = reason == "no_key"
        /** John 10-12 "Yes - A": Google failed but NOT the key, so credits must NOT pay. The new add-on (HV
         *  `8f151ac`) says `provider_failed`; an older one says `key_failed` for every failure, so its status
         *  decides, and a missing status is never a key fault ([com.dashieapp.Dashie.halite.voice.KeyFaultPolicy]).
         *  Routing/transport declines (no_key, unreachable, relay_missing, addon_unavailable, http_*) are not
         *  key results and keep paying as before. */
        val notTheKeysFault: Boolean get() = reason == "provider_failed" ||
            (keyFailed && !com.dashieapp.Dashie.halite.voice.KeyFaultPolicy.paysWithCredits(status))
    }

    companion object {
        const val PATH = "/api/dashie_voice/voice/tts-stream"
        // 🔴 Load-bearing at BOTH ends: the add-on sets it (dashie-ha server/gemini-tts-lane.js +
        // elevenlabs-tts-lane.js) and HA's relay must pass it through (dashie-voice-integration
        // tts_stream_view.py PASS_HEADERS, HV 010ac10). Drop it from either and every household-key
        // ElevenLabs reply is refused as provider_mismatch: the key never speaks, the ladder moves on.
        const val PROVIDER_HEADER = "X-Tts-Provider"

        /** Pure: null = the answer is in the voice we asked for; else the refusal reason. */
        fun refusal(wanted: String, answered: String?): String? =
            if (answered?.trim()?.lowercase() == wanted.lowercase()) null else "provider_mismatch"

        /** Pure: the relay's non-200 → a [Decline]. Unknown/garbled answers are named, never guessed. */
        fun parseDecline(code: Int, body: String?): Decline {
            val o = runCatching { JSONObject(body ?: "") }.getOrNull()
            val reason = o?.optString("reason")?.takeIf { it.isNotBlank() }
            return when {
                code == -1 -> Decline("unreachable", httpCode = code)
                reason != null -> Decline(reason, o.optString("provider").ifBlank { null }, o.optString("status").ifBlank { null }, code)
                code == 404 -> Decline("relay_missing", httpCode = code)       // integration too old for K
                code == 401 -> Decline("ha_unauthorized", httpCode = code)
                else -> Decline("http_$code", httpCode = code)
            }
        }
    }
}
