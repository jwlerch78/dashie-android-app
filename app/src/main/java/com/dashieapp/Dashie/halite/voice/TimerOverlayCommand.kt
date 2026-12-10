package com.dashieapp.Dashie.halite.voice

import android.util.Log
import android.webkit.WebView
import org.json.JSONObject

/**
 * Builds and sends the `timer-command` message that actually starts, pauses or cancels a timer.
 *
 * 🔴 WHY THIS IS SHARED AND NOT COPIED (2026-09-23). Dashie now has TWO voice paths that need to
 * drive a timer, and they arrive from opposite directions:
 *   • the LOCAL INTERCEPT — `KotlinIntentPatterns` classifies "set a 2 minute timer" on-device and
 *     `VoiceComponentWiring` sends it (the original, and still the common case);
 *   • the BRAIN — an AI turn comes back with a `timer` action, which [TimerActionApplier] applies.
 * Writing the second postMessage by hand is exactly the seam violation standing rule 1 exists to
 * stop, so both go through here.
 *
 * ⚠️ DESPITE THE NAME, THIS IS NOT A NATIVE TIMER CALL — it is a postMessage into JS, and knowing
 * that matters when you reason about kiosk. The receiver is the `dashie-parent` / `timer-command`
 * listener that ships INSIDE the APK in `kiosk-services.bundle.js` (measured 2026-09-23: the
 * listener and its `case "create" → createTimer` branch are present; `executeVoiceAction`, the JS
 * action-registry entry point, reads 0 in the same bundle). That asymmetry is the whole reason a
 * timer can be applied on a kiosk device while a generic brain action cannot.
 *
 * 🔑 The payload is built with [JSONObject], not string concatenation. The hand-rolled version this
 * was extracted from escaped `'` and nothing else, so a timer named with a backslash or a newline
 * emitted broken JavaScript and the command vanished with no error anywhere. JSON is valid JS
 * object-literal syntax, so the emitted call is unchanged for every input that already worked.
 */
object TimerOverlayCommand {

    private const val TAG = "VoicePipeline"

    /**
     * Overlay command names, keyed by every name a caller might use.
     *
     * The local intercept speaks `KotlinIntentPatterns` names (`start_timer`); the brain speaks the
     * overlay's own names (`create`). Both are accepted so neither caller has to translate, and
     * anything else is a loud drop rather than a silent no-op.
     */
    private val COMMANDS = mapOf(
        "start_timer" to "create", "create" to "create",
        "pause_timer" to "pause", "pause" to "pause",
        "resume_timer" to "resume", "resume" to "resume",
        "cancel_timer" to "cancel", "cancel" to "cancel",
        // stop_alarm cancels the timer that is currently ringing.
        "stop_alarm" to "cancel",
        "add_time" to "add_time",
        "subtract_time" to "subtract_time"
    )

    /** The duration parameter each command requires; absent = the command needs no duration. */
    private val REQUIRED_SECONDS = mapOf(
        "create" to "durationSeconds",
        "add_time" to "addSeconds",
        "subtract_time" to "subtractSeconds"
    )

    /**
     * The message to post, or null when there is nothing safe to send — an unknown command, or a
     * duration-taking command with no duration. Both log a grep-able `DROP:` (standing rule 2).
     *
     * Pure, so the mapping can be tested without a WebView.
     */
    fun buildPayload(command: String, params: Map<String, Any?>): JSONObject? {
        val overlayCommand = COMMANDS[command] ?: run {
            Log.w(TAG, "DROP: unknown timer command '$command' — nothing sent to the overlay")
            return null
        }

        val payload = JSONObject()
            .put("source", "dashie-parent")
            .put("type", "timer-command")
            .put("command", overlayCommand)

        REQUIRED_SECONDS[overlayCommand]?.let { key ->
            val seconds = params[key] ?: run {
                Log.w(TAG, "DROP: timer '$overlayCommand' with no $key — nothing sent to the overlay")
                return null
            }
            payload.put(key, seconds)
        }

        // Optional: which timer, and what it is called.
        params["description"]?.toString()?.takeIf { it.isNotEmpty() }?.let { payload.put("description", it) }
        params["timerSlot"]?.let { payload.put("timerSlot", it) }
        params["timerName"]?.toString()?.takeIf { it.isNotEmpty() }?.let { payload.put("timerName", it) }

        return payload
    }

    /**
     * The delivery JS, pure so the ORDER of the two limbs is testable.
     *
     * Extracted because the bug this file was fixed for lived here and not in [buildPayload]:
     * the payload was correct and went to the one target that does not exist in full mode. The
     * mapping had six tests; the delivery had none.
     */
    fun deliveryScript(payload: JSONObject): String = """
        (function() {
            var msg = $payload;
            if (typeof window.dashieTimerCommand === 'function') {
                var p = Object.assign({}, msg);
                delete p.source; delete p.type; delete p.command;
                window.dashieTimerCommand(msg.command, p);
                return 'bridge';
            }
            var overlay = document.getElementById('dashie-overlay');
            if (overlay && overlay.contentWindow) {
                overlay.contentWindow.postMessage(msg, '*');
                return 'iframe';
            }
            return 'none';
        })();
    """.trimIndent()

    /**
     * Build and deliver in one step. No-op (with a logged reason) when [buildPayload] declines.
     *
     * 🔴 TWO TARGETS, AND THEY ARE COMPLEMENTARY — NOT A PREFERENCE AND A SPARE (measured
     * 2026-09-24, after T caught this delivering to one of them):
     *  · **full/linked** — `window.dashieTimerCommand` exists (`js/core/timers/timer-native-bridge.js`);
     *    `#dashie-overlay` does NOT (T, over CDP on a live page, with `document.body` as the control).
     *  · **kiosk** — the reverse: `dashieTimerCommand` reads 0 in both kiosk bundles, and the
     *    `timer-command` listener is in `kiosk-services.bundle.js`.
     * So each mode has exactly one working limb, and trying the bridge first lands correctly in
     * both. `JsBridgeTimerDelegate.createTimer` already had this order; the first cut of this file
     * was extracted from `sendTimerCommandToOverlay`, which is iframe-only because it only ever ran
     * in kiosk — sharing the copy I found first rather than the one that knew more.
     *
     * ⚠️ THE LOG REPORTS WHAT THE PAGE DID, NOT THAT WE ASKED. The first cut logged "sent" from
     * outside the `evaluateJavascript` callback, so it fired even when no target existed — an
     * affirmative false positive, which is worse than a missing DROP: a full-mode device would have
     * logged a delivered timer and started none. Anything that reports delivery it cannot observe
     * belongs nowhere near this file.
     *
     * 📌 THE TWO LIMBS ARE NOT FEATURE-EQUIVALENT, and routing full mode to the bridge makes that
     * reachable for the first time. `timer-native-bridge.js:55` handles `create` with exactly
     * `{durationSeconds, description}`, but targets by `timerId` — it has no `timerSlot`/`timerName`
     * — and has NO case for `add_time`/`subtract_time`, which land on its `DROP:` default. Today
     * that is theory rather than a defect: the brain only emits `start_timer`, and the local
     * intercept that can emit the others runs in kiosk, where the iframe limb wins. It is written
     * down because the day someone routes those through full mode, the symptom is a timer command
     * that logs a DROP on the JS side while Kotlin says it delivered — and that is a two-file hunt.
     */
    fun send(webView: WebView, command: String, params: Map<String, Any?>) {
        val payload = buildPayload(command, params) ?: return
        val name = payload.optString("command")
        webView.post {
            webView.evaluateJavascript(deliveryScript(payload)) { result ->
                when (result?.trim('"')) {
                    "bridge" -> Log.i(TAG, "⏱️ Timer '$name' delivered via window.dashieTimerCommand")
                    "iframe" -> Log.i(TAG, "⏱️ Timer '$name' delivered to the kiosk overlay iframe")
                    else -> Log.w(TAG, "DROP: timer '$name' had NO delivery target " +
                        "(no window.dashieTimerCommand, no #dashie-overlay) — nothing started")
                }
            }
        }
    }
}
