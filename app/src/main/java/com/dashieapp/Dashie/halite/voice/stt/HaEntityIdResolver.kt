package com.dashieapp.Dashie.halite.voice.stt

import android.util.Log
import com.dashieapp.Dashie.util.LocalHostsTrustingHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Finds an HA entity's CURRENT entity_id from its integration platform + unique_id (D5).
 *
 * Why not the entity_id: a user can rename it, and a renamed entity is exactly the household that
 * customises things. The unique_id is the integration's own stable key
 * (`dashie_voice` `const.py` `UNIQUE_ID_STT_GEMINI`; dashie-voice-integration CONTRACTS.md).
 *
 * Chain, in order (O, 2026-10-08):
 *  1. `config/entity_registry/list` over the HA WebSocket, matched on platform + unique_id. The command
 *     is not `@require_admin` (HA 2026.10 `components/config/entity_registry.py`), so the device's
 *     own HA token may call it.
 *  2. ONLY if that command itself fails (error or unreachable): [defaultEntityId].
 *  3. Otherwise null. A registry that answered without our entity is authoritative: the integration
 *     is missing or too old, and the default id would not exist either.
 *
 * One-shot like [com.dashieapp.Dashie.halite.voice.tts.PiperVoiceProbe]: opens, resolves, closes.
 * [onResult] fires exactly once, on an OkHttp thread.
 */
class HaEntityIdResolver(
    private val platform: String,
    private val uniqueId: String,
    private val defaultEntityId: String,
) {
    companion object {
        private const val TAG = "HaEntityIdResolver"

        /** The entity_id in a `config/entity_registry/list` result for [platform] + [uniqueId], or null. */
        fun findEntityId(entries: JSONArray?, platform: String, uniqueId: String): String? {
            if (entries == null) return null
            for (i in 0 until entries.length()) {
                val e = entries.optJSONObject(i) ?: continue
                if (e.optString("platform") == platform && e.optString("unique_id") == uniqueId) {
                    return e.optString("entity_id").takeIf { it.isNotBlank() }
                }
            }
            return null
        }
    }

    /** How the id was found, for the log line that proves which rung answered. */
    enum class Source { REGISTRY, DEFAULT_AFTER_REGISTRY_FAILED, NONE }

    private val http = LocalHostsTrustingHttpClient.builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun resolve(haOrigin: String, token: String, onResult: (String?, Source) -> Unit) {
        val fired = AtomicBoolean(false)
        var ws: WebSocket? = null
        fun finish(id: String?, source: Source) {
            if (!fired.compareAndSet(false, true)) return
            ws?.close(1000, null)
            onResult(id, source)
        }
        // Rung 2: the registry COMMAND failed, not "answered without us".
        fun registryFailed(why: String) {
            Log.w(TAG, "entity registry lookup failed ($why) — trying the default id $defaultEntityId")
            finish(defaultEntityId, Source.DEFAULT_AFTER_REGISTRY_FAILED)
        }
        if (haOrigin.isBlank() || token.isBlank()) { finish(null, Source.NONE); return }
        val wsUrl = haOrigin.trimEnd('/').replaceFirst("http", "ws") + "/api/websocket"
        ws = http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val o = JSONObject(text)
                    when (o.optString("type")) {
                        "auth_required" -> webSocket.send(JSONObject().put("type", "auth").put("access_token", token).toString())
                        // Auth failing is not a registry failure: the default id would fail the same way.
                        "auth_invalid" -> finish(null, Source.NONE)
                        "auth_ok" -> webSocket.send(JSONObject().put("id", 1).put("type", "config/entity_registry/list").toString())
                        "result" -> {
                            if (!o.optBoolean("success", false)) {
                                registryFailed(o.optJSONObject("error")?.optString("code") ?: "not success"); return
                            }
                            val id = findEntityId(o.optJSONArray("result"), platform, uniqueId)
                            finish(id, if (id != null) Source.REGISTRY else Source.NONE)
                        }
                    }
                } catch (e: Exception) { registryFailed("parse: ${e.message}") }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                registryFailed("unreachable: ${t.message}")
            }
        })
    }
}
