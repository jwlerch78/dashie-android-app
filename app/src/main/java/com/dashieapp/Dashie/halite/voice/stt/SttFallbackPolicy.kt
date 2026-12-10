package com.dashieapp.Dashie.halite.voice.stt

/**
 * When a turn's PRIMARY STT produces nothing, may we try the next rung?
 *
 * ## 🔴 The hole S found, and why "errored" is the wrong key
 * `FallbackListener` only ever considered a fallback from `onError(isRecoverable = true)`.
 * **`onNoSpeechDetected` passed straight through**, consulting nothing — and Android's
 * `NO_MATCH` / `SPEECH_TIMEOUT` are routed into it *by design*. So a recogniser that binds
 * successfully and then returns NO_MATCH forever dead-ends the lane **as completely as
 * `ERROR_CLIENT` does, and silently** — no error, no `DROP:`, nothing in the log to find.
 * S's conclusion, adopted: key on **"the first session produced NO RESULT"**, not on "errored".
 * The errored-only shape closes the narrow hole and leaves the wide quiet one open.
 *
 * ## ⚠️ But "no result → fall back" is a trap, and it is the SAME trap as row 81's
 * The overwhelmingly common cause of a turn with no result is that **nobody said anything** —
 * a false wake. Row 76 exists precisely because those are frequent. A policy phrased as "the user
 * got no result, try harder" would therefore fire on ordinary silence, on most false wakes, and
 * would burn a second engine on every one of them. That is exactly the shape T measured and
 * rejected for the built-in-agent fallback (an apologetic success is still a success), one lane
 * over.
 *
 * ⇒ **The discriminator is not the outcome, it is the HISTORY.** A broken provider fails from its
 * very first session and never stops; ordinary silence is intermittent. So a no-result outcome
 * earns a fallback attempt **once, on the first session after registration** — enough to escape a
 * permanent dead-end, impossible to thrash, and costing at most one extra attempt on a device
 * whose first-ever turn happened to be a false wake.
 *
 * 🔻 **Verification bound, stated up front:** NEITHER bench device exhibits the dead-end — S
 * measured the stick's recogniser returning real finals with interims, and the Fire has zero
 * `RecognitionService`s so the provider never registers at all. The defect is **LATENT**. This is
 * therefore structural + fault-injected only, and is NOT device-proven; it must not be reported as
 * if it were.
 */
object SttFallbackPolicy {

    /** How the primary provider ended the turn. */
    enum class Outcome {
        /** `onError(isRecoverable = true)` — the pre-existing fallback trigger. */
        RECOVERABLE_ERROR,
        /** `onError(isRecoverable = false)` — the provider says retrying it is pointless. */
        FATAL_ERROR,
        /** `onNoSpeechDetected` — INCLUDING Android's NO_MATCH / SPEECH_TIMEOUT. */
        NO_RESULT,
    }

    /**
     * @param hadFinalResult a transcript already arrived — never fall back over a real answer.
     * @param alreadyTried one fallback per turn, always (the pre-existing guard).
     * @param isFirstSessionEver this is the first session since the providers were registered.
     */
    fun shouldFallBack(
        hadFinalResult: Boolean,
        alreadyTried: Boolean,
        outcome: Outcome,
        isFirstSessionEver: Boolean,
    ): Boolean {
        if (hadFinalResult || alreadyTried) return false
        return when (outcome) {
            // Unchanged behaviour: a recoverable error has always earned a retry on the next rung.
            Outcome.RECOVERABLE_ERROR -> true
            // The dead-end probe. Gated on the FIRST session, because on any later turn the
            // overwhelmingly likely cause is that nobody spoke.
            Outcome.NO_RESULT, Outcome.FATAL_ERROR -> isFirstSessionEver
        }
    }
}
