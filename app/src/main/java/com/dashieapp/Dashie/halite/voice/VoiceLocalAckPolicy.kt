package com.dashieapp.Dashie.halite.voice

import org.json.JSONObject

/**
 * Which locally-handled voice results already put their OWN surface on screen, and must therefore
 * not also get the conversation reply card.
 *
 * Extracted from [VoicePipelineCoordinator]'s result dispatch for one reason: this predicate is
 * the whole of the blast radius. It decides, per result, whether a card is drawn — so getting it
 * wrong is either a double notification (too narrow) or a *missing* confirmation (too wide), and
 * neither throws. Inline in a private lambda it could not be tested; here it can.
 */
object VoiceLocalAckPolicy {

    /**
     * Did this result start a timer, such that the native "TIMER STARTED" card is the
     * notification? Board row 63 — John, 2026-09-14: *"One notification, not two."*
     *
     * 🔴 **KIOSK-ONLY BY CONSTRUCTION, not by a mode check, and that is the load-bearing fact.**
     * Only the kiosk lane returns an `action` at all. Full mode's
     * `window.dashie.processVoiceCommand` sets `ai_lane`, `calendarEvents`, `end_dialog`,
     * `silent` and `structured_data` — and never `action` (measured 2026-09-23, with a control
     * listing what it does set). So a null action means full mode, which already drops its own
     * card in `_emitCommandExecuted`, and must keep the behaviour it has.
     *
     * ⚠️ Deliberately narrow to `create`. Pause/resume/cancel return no `action` today, so they
     * would fall through anyway — but naming the command means a future timer action added to the
     * kiosk lane does not silently lose its confirmation card by inheriting this rule.
     */
    fun timerStartDrawsOwnCard(action: JSONObject?): Boolean =
        action != null &&
            action.optString("category") == "timer" &&
            action.optString("command") == "create"

    /**
     * The same question for the BRAIN's action, which is a different object on a different path.
     *
     * 🔴 WHY A SECOND PREDICATE AND NOT A REUSE OF THE FIRST (2026-09-23). [timerStartDrawsOwnCard]
     * is consulted once, against the JS lane's `response.action` inside `processVoiceCommandWithTts`.
     * A brain turn's `result.action` never reaches it — so when the brain gained the ability to
     * start a timer, the existing guard did not extend to cover it and the double notification John
     * ruled against in row 63 would have come straight back on the AI path. "There is a guard" is
     * not "the guard covers this path".
     *
     * ⚠️ The two differ in more than their source, which is why sharing one predicate would be
     * wrong rather than merely awkward: the kiosk JS lane emits the overlay's own `create`, while
     * the brain emits the prompt's `start_timer` (`js/ai/prompts/response-format.md`). Both are
     * accepted here; the JS-lane predicate deliberately stays narrow to `create`, because widening
     * it would change behavior on a path this has nothing to do with.
     */
    fun brainTimerDrawsOwnCard(action: JSONObject?): Boolean =
        action != null &&
            action.optString("category") == "timer" &&
            action.optString("command").let { it == "create" || it == "start_timer" || it.isEmpty() }
}
