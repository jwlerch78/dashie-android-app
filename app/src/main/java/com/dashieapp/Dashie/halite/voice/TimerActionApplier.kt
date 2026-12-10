package com.dashieapp.Dashie.halite.voice

import android.util.Log
import android.webkit.WebView
import org.json.JSONObject

/**
 * Native application of the brain's `timer` action — the 1x implementation for BOTH Android modes,
 * and a sibling of [PersonalityActionApplier].
 *
 * 🔴 WHY IT EXISTS (John, 2026-09-23: *"Yes - should start immediately and needs to be in both
 * places."*). Saying "2-minute timer" reached the AI and came back as a *reminder*. The NLP half of
 * that was fixed separately; this is the other half — the brain can now emit a `timer` action, and
 * something has to apply it. Declaring the category without an applier would make kiosk strictly
 * WORSE than before: the device would speak "Okay, 2-minute timer" and then silently drop it,
 * because the JS action registry's entry point (`executeVoiceAction`) is not in any kiosk bundle.
 *
 * ⚠️ THE PARAMETER NAMES ARE A REAL CONTRACT WITH THE PROMPT, NOT A GUESS. The prompt
 * (`js/ai/prompts/response-format.md` and its console/edge copies) tells the model to send
 * `{duration_hours?, duration_minutes?, duration_seconds?, description?}` and the command
 * `start_timer`. The overlay wants ONE `durationSeconds`. That conversion is this file's real job,
 * and it is the thing most likely to drift if the prompt is ever reworded — [TimerActionApplierTest]
 * pins every field.
 *
 * 🔑 It deliberately does NOT go through `HaliteVoiceController.onTimerCommand`, which would look
 * like the obvious reuse. That callback also fires `cancelHaShadowTimer`, which exists because the
 * LOCAL intercept races Home Assistant's own Assist pipeline and has to cancel the duplicate HA
 * creates. A brain turn never went to HA, so there is no shadow timer — and sending that cancel
 * anyway would tell HA to stop the user's most recently created timer, which may be a real one.
 */
object TimerActionApplier {

    private const val TAG = "VoicePipeline"

    /**
     * True = the action was a timer and was handled here (do NOT also forward it to the JS lane —
     * forwarding would double-apply in full mode, i.e. two timers for one sentence).
     */
    /**
     * What a brain action translates into: the overlay command plus its parameters.
     *
     * [sendable] false = the action WAS a timer (so it is ours and must not be forwarded) but
     * produced nothing safe to send. Carried as a field rather than re-derived by the caller from
     * the command name, because that list would be a second copy of knowledge this file owns.
     */
    data class Plan(val command: String, val params: Map<String, Any?>, val sendable: Boolean = true)

    /**
     * The prompt→overlay translation, with no WebView in it so it can be tested directly.
     *
     * Returns null when the action is not a timer at all (the caller should go on and try the
     * other appliers). A timer action that cannot be carried out comes back with
     * [Plan.sendable] false.
     */
    fun plan(action: JSONObject): Plan? {
        if (action.optString("category") != "timer") return null

        val command = action.optString("command").ifEmpty { "start_timer" }
        val params = action.optJSONObject("parameters") ?: JSONObject()
        val overlayParams = mutableMapOf<String, Any?>()

        if (command == "start_timer" || command == "create") {
            val seconds = durationSeconds(params)
            if (seconds <= 0) {
                // A timer with no duration is not a timer. Dropping loudly beats starting a 0s one
                // that rings instantly, and beats forwarding to a lane kiosk does not have.
                Log.w(TAG, "DROP: brain timer action with no usable duration — parameters=$params")
                return Plan(command, emptyMap(), sendable = false)
            }
            overlayParams["durationSeconds"] = seconds
        }

        params.optString("description").takeIf { it.isNotEmpty() }?.let { overlayParams["description"] = it }
        params.opt("timerSlot")?.let { overlayParams["timerSlot"] = it }
        params.optString("timerName").takeIf { it.isNotEmpty() }?.let { overlayParams["timerName"] = it }

        return Plan(command, overlayParams)
    }

    fun tryApply(webViewProvider: () -> WebView, action: JSONObject): Boolean {
        val plan = plan(action) ?: return false
        // Consumed, not forwarded, even when nothing is sent: the JS lane it would forward to does
        // not exist on kiosk, so forwarding would turn plan()'s loud DROP into a silent one.
        if (!plan.sendable) return true
        Log.i(TAG, "⏱️ timer applied natively: command=${plan.command} params=${plan.params}")
        TimerOverlayCommand.send(webViewProvider(), plan.command, plan.params)
        return true
    }

    /**
     * The prompt's three duration fields, summed. "an hour and a half" arrives as
     * `duration_hours: 1, duration_minutes: 30`, so they ADD rather than override one another.
     *
     * `optDouble` rather than `optInt`: a model that answers `duration_minutes: 2.5` should get a
     * 150-second timer, not a dropped one — [optInt] would read that as 0 and the timer would
     * vanish for a phrasing a person would consider perfectly ordinary.
     */
    private fun durationSeconds(params: JSONObject): Long {
        val hours = params.optDouble("duration_hours", 0.0).takeIf { !it.isNaN() } ?: 0.0
        val minutes = params.optDouble("duration_minutes", 0.0).takeIf { !it.isNaN() } ?: 0.0
        val seconds = params.optDouble("duration_seconds", 0.0).takeIf { !it.isNaN() } ?: 0.0
        // durationSeconds is the overlay's own name and is accepted too, for a caller that already
        // speaks the overlay's dialect (the local intercept's params reach the same builder).
        val direct = params.optDouble("durationSeconds", 0.0).takeIf { !it.isNaN() } ?: 0.0
        return (hours * 3600 + minutes * 60 + seconds + direct).toLong()
    }
}
