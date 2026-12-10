package com.dashieapp.Dashie.voice.realtime

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.WebView
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Bridges the native conversation/dialog brain turn to the on-device JS HA voice context
 * (`window.dashieHaVoiceContext.build`) — the SAME voice-controllable entity set the JS fast path
 * builds (getVoiceEntityIds honoring the account's entitySource + entitiesForBrain + device area).
 *
 * 2026-09-06 (V's Unit A, row 174): the utterance is now PASSED. It used to be called with no
 * arguments on all three frames, so the native conversation path — the largest un-narrowed
 * runtime — got the whole entity set on every turn while the JS lane got the room-scoped one.
 *
 * ## Two callers, and only ONE passes the utterance — on purpose
 *
 * `VoicePipelineCoordinator` calls this twice, and the difference is what the result is FOR:
 *  - `converseBrain` → **passes the transcript.** The result is context handed to the LLM, so
 *    narrowing it is a context-size change: V measured 33 % fewer entities, 6.7 % fewer tokens,
 *    no measurable latency.
 *  - the HA fast-path gate (`tryHaFastPath`) → **deliberately does not.** Its result feeds a
 *    ROUTING decision (`HaEntityMatcher.shouldRouteToAssist`), and narrowing a routing input by
 *    the very utterance being routed is circular: any entity the selector's heuristic drops is
 *    an entity the matcher can no longer claim, so the turn falls through to the brain —
 *    slower, and it spends credits. That is a routing regression nobody measured, hiding inside
 *    a change measured for token count. If that path should narrow, it is its own unit with its
 *    own before/after on fast-path hit rate.
 *
 * ⚠️ So "finish the job by passing it at both call sites" is the wrong instinct here, and the
 * gate site says so at the line rather than only here.
 *
 * Why this exists (20260717): converseBrain sent the brain only calendar context, never the HA
 * entity list, so a device command ("turn on the string lights") that fell through the on-device
 * fast path reached the LLM with nothing to act on → "Sorry, I couldn't get an answer right now".
 * We fetch the list here and attach it as provided_context.ha_entities (+ device_area).
 *
 * Self-contained (mirrors [RealtimeCalendarBridge]): NO new @JavascriptInterface, NO MainActivity
 * wiring. Called OFF the main thread (runBrainTurn's pre-flight executor blocks on the WebView
 * round-trips); evaluateJavascript itself is posted to `main` and the caller waits on a latch.
 */
class RealtimeHaEntitiesBridge(private val webViewProvider: () -> WebView?) {

    private val main = Handler(Looper.getMainLooper())
    private val seq = AtomicLong(0)

    /**
     * Run `window.dashieHaVoiceContext.build(utterance)` and return its
     * `{ ha_entities, device_area }` JSON, or null (no webview / empty / timeout / failure) —
     * null means "proceed without HA context", exactly like the calendar pre-flight. Blocks the
     * calling (background) thread.
     *
     * @param utterance the transcript this turn is about. The JS selector uses it to scope the
     *   entity set to the rooms/devices the user actually named (V's row 174: 33 % fewer
     *   entities, 6.7 % fewer tokens, no measurable latency). Optional — omitting it is the old
     *   unnarrowed behaviour, not a failure, which is what makes this compat-safe in both
     *   directions.
     */
    fun build(utterance: String? = null, timeoutMs: Long = 3000L): JSONObject? {
        val wv = webViewProvider()
        if (wv == null) { Log.w(TAG, "build: no webview"); return null }
        val id = seq.incrementAndGet()

        main.post { runCatching { wv.evaluateJavascript(kickoffScript(id, utterance), null) } }

        val poll = "(function(){var m=window.__dashieHaCtx||{};var v=m[$id];if(v){delete m[$id];}return v||'';})()"
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val unwrapped = unwrap(evalOnce(wv, poll))
            if (unwrapped != null) {
                if (unwrapped == "null") return null   // failure / no context — proceed without
                val json = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return null
                // Don't log entity ids (could reveal the home's layout) — just the count.
                val n = json.optJSONArray("ha_entities")?.length() ?: 0
                Log.i(TAG, "context: ha_entities=$n area=${json.optString("device_area")}")
                return json
            }
            Thread.sleep(60)
        }
        Log.i(TAG, "ha context: build timed out (${timeoutMs}ms) — proceeding without")
        return null
    }


    /** One evaluateJavascript round-trip, blocking briefly for its callback value. */
    private fun evalOnce(wv: WebView, script: String): String? {
        val latch = CountDownLatch(1)
        val holder = arrayOfNulls<String>(1)
        main.post {
            runCatching { wv.evaluateJavascript(script) { v -> holder[0] = v; latch.countDown() } }
                .onFailure { latch.countDown() }
        }
        latch.await(500, TimeUnit.MILLISECONDS)
        return holder[0]
    }

    /** evaluateJavascript returns the value JSON-ENCODED; '', null, "null" all mean
     *  not-ready-yet. Otherwise unwrap the outer encoding to the inner JSON string. */
    private fun unwrap(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null" || raw == "\"\"") return null
        return runCatching { JSONTokener(raw).nextValue() as? String }
            .getOrNull()?.takeIf { it.isNotBlank() }
    }

    companion object {
        private const val TAG = "RtHaEntitiesBridge"

        /**
         * The kickoff script, extracted so the ONE property that matters can be asserted without a
         * WebView: that **all three frames** carry the utterance. Three near-identical call sites in
         * one string literal is precisely the shape where a fix lands on two of them (V's own module
         * comment in `ha-voice-context.js` says the native path was unnarrowed on all three, and a
         * partial fix would be indistinguishable from the whole one on any single device).
         *
         * Three frames, three paths — this evaluateJavascript runs in the MAIN WebView frame:
         *  1. WEBAPP with the global already imported → call it directly.
         *  2. KIOSK: window.dashieHaVoiceContext lives in the `dashie-overlay` SERVICES IFRAME, NOT
         *     this frame (a raw '/js/core/voice/…' import would 404 — HA serves only the bundle). So
         *     relay via postMessage exactly like VoiceOverlayBridge.processVoiceCommand does
         *     (dashie-call → overlay → response back), stashing the reply by id for the poll below.
         *     The overlay's relay reads `args[0]` (kiosk-services.js:705).
         *  3. WEBAPP first turn (no global, no overlay) → dynamically import the module, then build.
         *
         * Compat: an OLD kiosk bundle whose relay ignores `args` simply builds unnarrowed, as it
         * does today — an extra argument is inert in JS, in both directions. Nothing here needs the
         * bundle and the APK to move together.
         *
         * The utterance is embedded with [JSONObject.quote], not string-concatenated: it is
         * user-spoken text going into a script, so an apostrophe or a quote in a transcript must not
         * be able to end the literal.
         */
        internal fun kickoffScript(id: Long, utterance: String?): String {
            val utt = JSONObject.quote(utterance ?: "")
            return "(function(){window.__dashieHaCtx=window.__dashieHaCtx||{};" +
                "if(window.dashieHaVoiceContext){try{window.dashieHaVoiceContext.build($utt)" +
                ".then(function(r){window.__dashieHaCtx[$id]=JSON.stringify(r||null);})" +
                ".catch(function(e){window.__dashieHaCtx[$id]='null';});}catch(e){window.__dashieHaCtx[$id]='null';}return;}" +
                "var ov=document.getElementById('dashie-overlay');" +
                "if(ov&&ov.contentWindow){" +
                "var h=function(e){var d=e&&e.data;if(d&&d.source==='dashie-overlay'&&d.type==='ha-voice-context-response'&&d.requestId==='$id'){" +
                "window.removeEventListener('message',h);window.__dashieHaCtx[$id]=JSON.stringify(d.result||null);}};" +
                "window.addEventListener('message',h);" +
                "ov.contentWindow.postMessage({source:'dashie-parent',type:'dashie-call',method:'buildHaVoiceContext',args:[$utt],callbackId:'$id'},'*');return;}" +
                // The last resort is a computed import, which the Kids store build answers 404 (D-378): say so, not 'null' alone.
                "var miss=function(e){console.warn('DROP: HA voice context unavailable - ha-voice-context.js did not load: '+" +
                "(e&&e.message||e));window.__dashieHaCtx[$id]='null';};" +
                "try{import(window.location.origin+'/js/core/voice/ha-voice-context.js')" +
                ".then(function(){return window.dashieHaVoiceContext.build($utt);})" +
                ".then(function(r){window.__dashieHaCtx[$id]=JSON.stringify(r||null);})" +
                ".catch(miss);}" +
                "catch(e){miss(e);}})()"
        }
    }
}
