package com.dashieapp.Dashie.halite.voice.stt

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.dashieapp.Dashie.halite.voice.HaAssistClient

/**
 * One-shot `assist_pipeline/pipeline/list` on its own short-lived HA socket, for a caller that has
 * no per-turn connection to piggyback on: the cascade's [HaAssistSttProvider] has to know whether
 * its pipeline can hear BEFORE the manager offers it as a rung (BACKLOG 221).
 * [com.dashieapp.Dashie.halite.voice.HaVoiceService] does not need this, because it asks on the turn's own socket.
 *
 * It never throws and never blocks. [onResult] runs exactly once: with the list, or with null on any
 * failure or timeout. A null leaves the caller's cache cold, which means "don't block" (see
 * [com.dashieapp.Dashie.halite.voice.HaPipelineCapabilityCache.capsFor]).
 */
class HaPipelineListFetcher(
    private val timeoutMs: Long = 10_000L,
) {
    companion object { private const val TAG = "HaPipelineListFetcher" }

    private val handler = Handler(Looper.getMainLooper())

    fun fetch(haUrl: String, token: String, onResult: (List<HaAssistClient.Pipeline>?) -> Unit) {
        var done = false
        var client: HaAssistClient? = null
        fun finish(result: List<HaAssistClient.Pipeline>?, why: String) {
            if (done) return
            done = true
            if (result == null) Log.w(TAG, "DROP: ha-pipeline-list-unavailable ($why) — rung availability stays unknown")
            try { client?.disconnect() } catch (_: Exception) { /* already gone */ }
            onResult(result)
        }
        val timeout = Runnable { finish(null, "timeout ${timeoutMs}ms") }
        handler.postDelayed(timeout, timeoutMs)
        try {
            client = HaAssistClient(haUrl, token).apply {
                onAuthSuccess = { requestPipelineList() }
                onAuthFailed = { e -> handler.removeCallbacks(timeout); finish(null, "auth: $e") }
                onPipelinesReceived = { list -> handler.removeCallbacks(timeout); finish(list, "ok") }
                onError = { e -> handler.removeCallbacks(timeout); finish(null, "error: $e") }
                onDisconnected = { r -> handler.removeCallbacks(timeout); finish(null, "disconnected: $r") }
            }
            client?.connect()
        } catch (e: Exception) {
            handler.removeCallbacks(timeout)
            finish(null, "threw: ${e.message}")
        }
    }
}
