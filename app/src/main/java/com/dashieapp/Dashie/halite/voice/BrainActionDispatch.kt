package com.dashieapp.Dashie.halite.voice

import android.content.Context
import android.webkit.WebView
import org.json.JSONObject

/**
 * Where a brain turn's `action` goes: a native applier if one claims it, otherwise the JS action
 * registry.
 *
 * 🔴 WHY THIS IS NOT THREE LINES INSIDE [VoicePipelineCoordinator]. It was, for one applier. Adding
 * the second made the chain — try, try, else forward, and report back which one won — into logic
 * with its own rules, sitting in a file that is already 3× its size budget and currently under
 * review for exactly that growth. The coordinator now asks one question and gets one answer.
 *
 * ⚠️ ORDER IS NOT ARBITRARY: each applier claims only its own category, so at most one can match,
 * but the FORWARD is the dangerous branch. It hands the action to `executeVoiceAction`, the JS
 * action registry's entry point — which is present in full mode and **in no kiosk bundle**
 * (measured 2026-09-23). So anything reaching the forward on a kiosk device is silently dropped
 * after being spoken. A new category that kiosk must honour needs an applier here, not a forward.
 */
object BrainActionDispatch {

    /**
     * Apply [action] and report whether a TIMER was started — the one outcome the caller has to
     * change its own behavior for, because the native TIMER STARTED card becomes the turn's
     * notification and the conversation card must not also be drawn (row 63; John, 2026-09-14:
     * *"One notification, not two."*).
     */
    fun apply(
        action: JSONObject?,
        webViewProvider: () -> WebView,
        context: Context,
        overlayBridge: VoiceOverlayBridge?
    ): Boolean {
        if (action == null) return false
        if (TimerActionApplier.tryApply(webViewProvider, action)) {
            return VoiceLocalAckPolicy.brainTimerDrawsOwnCard(action)
        }
        if (PersonalityActionApplier.tryApply(context, action)) return false
        overlayBridge?.executeVoiceAction(action)
        return false
    }
}
