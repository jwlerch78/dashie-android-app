package com.dashieapp.Dashie.halite.voice

/**
 * When the configured conversation agent ERRORS on a query, re-ask HA's own built-in agent and
 * say so.
 *
 * Row 81 / need 76, ruled by John 2026-08-28. Evidence: T's need-88 curls against John's box —
 * `conversation.google_ai_conversation` returns `response_type: "error"` for *"what time is it"*
 * **12/12** and *"what is today's date"* **9/10**, while HA's built-in agent answers both
 * correctly on the same box.
 *
 * ## 🔴 The trigger is `response_type == "error"` and NOTHING softer
 * T measured the shape that would have broken a looser predicate: a **control query came back
 * `action_done`, with a conversation_id, and speech *"I'm sorry, I cannot get the current weather
 * information."*** — a **successful agent turn that failed to help**. Any heuristic phrased as
 * "the user got no useful answer" (empty speech, an apology, a short reply) fires on that and on
 * every ordinary apology, and the fallback thrashes. `response_type == "error"` excludes it
 * exactly. That discrimination only appeared because T ran a WORKING query alongside the broken
 * one — the reason this predicate is one field and not a cluster of them.
 *
 * Deliberately NOT used as the trigger, though both correlate:
 *  - `data.code == "unknown"` — a catch-all; fine as a co-signature, wrong as the key.
 *  - `speech.plain.speech == "Unable to get response"` — HA's generic error text, i18n- and
 *    version-fragile. Keying on a user-facing English string is how a fix silently stops working
 *    one HA release later.
 *
 * ## ⚖️ Why there is no retry-first
 * T observed the failure is *mostly* persistent but not strictly deterministic — date answered
 * 1/10 before failing 8/8 — and noted "retry once, then fall back" as defensible. **I am not
 * taking it.** The arithmetic is against it: a retry succeeds rarely (0/12 time, 1/10 date) but
 * costs a full extra round-trip to a cloud LLM on **100 %** of failures, and it is spent while the
 * user is already sitting in silence waiting for an answer that has, at that point, definitively
 * failed once. Paying latency on every failure to occasionally avoid a subtitle is a bad trade —
 * especially when what it avoids is small and visible rather than a real degradation.
 *
 * ## 📣 The announcement is VISUAL ONLY — ruled, not inferred
 * John: the subtitle names the substitute; **spoken output is just the answer**. So [subtitleFor]
 * and the spoken text deliberately DIVERGE, which is the one thing a caller could quietly get
 * wrong by passing the same string to both. It names the SUBSTITUTE, never a diagnosis — the
 * mechanism is opaque (T need 78, HA-side, unexplained), so "Gemini is broken" would be a claim we
 * cannot support.
 * ⚠️ This no-audio choice is **ruled** and is not defect-63's silent-substitution shape: T's
 * must-announce constraint is satisfied visually, plus the [LOG_MARKER] below.
 */
object BuiltInAgentFallback {

    /** HA's own conversation agent — the one T measured answering these queries correctly. */
    const val BUILT_IN_AGENT_ID = "conversation.home_assistant"

    /** HA's `response_type` for a turn the agent could not complete. The whole trigger. */
    const val ERROR_RESPONSE_TYPE = "error"

    /** Grep-able, per the no-silent-drops rule — and it doubles as T's acceptance oracle. */
    const val LOG_MARKER = "FALLBACK:"

    /** Appended to the SUBTITLE only. Never spoken. */
    const val SUBTITLE_SUFFIX = " · answered by HA's built-in assistant"

    /**
     * @param responseType HA's `response.response_type` for the turn that just came back.
     * @param transcript what the user said — without it there is nothing to re-ask.
     */
    fun shouldFallBack(responseType: String, transcript: String?): Boolean =
        responseType == ERROR_RESPONSE_TYPE && !transcript.isNullOrBlank()

    /** The subtitle: the built-in agent's answer, plus the substitution notice. */
    fun subtitleFor(answer: String): String = answer + SUBTITLE_SUFFIX

    /**
     * Is the built-in agent's reply usable? A blank answer means the fallback bought nothing, so
     * the caller must keep the ORIGINAL error handling rather than announce a substitution that
     * produced no content — announcing an empty rescue is worse than not rescuing.
     */
    fun isUsable(answer: String?): Boolean = !answer.isNullOrBlank()
}
