package com.dashieapp.Dashie.halite.voice

/**
 * WHY a voice turn is being torn down — because a barge is not an end.
 *
 * ## 🔴 The defect this makes unrepresentable (2026-08-28 rows-4/6 audit, source-derived)
 * A wake word that interrupts an in-flight turn reuses the ordinary teardown
 * ([HaVoiceService.stopVoiceInteraction]) — the right call, one holder. But that teardown
 * *announces* an end: it publishes `IDLE` to `onStateChanged`, and every listener that reads
 * `IDLE` as "the interaction finished" then acts — **inside the turn that is already starting.**
 *
 * The listener that bites is the music unduck. The barge sequence runs on the wake detector's
 * `THREAD_PRIORITY_URGENT_AUDIO` executor, not main:
 *
 * ```
 * bg:   stopVoiceInteraction()          → setState(IDLE) → handler.post(P1)
 * bg:   onWakeWordAccepted()            → handleWakeWordAccepted()
 * bg:                                   → duckForVoiceInteraction()   ← INLINE, ducks now
 * main: P1 → onStateChanged(IDLE)       → "interaction complete" → UNDUCK   ← the new turn's duck
 * ```
 *
 * So a barge restores the music the turn it just started had already quieted, and does it for
 * the whole of that turn's STT. Worse than a bounce: the unduck nulls `preDuckMaVolume`, so the
 * end-of-turn unduck has nothing to restore and nothing re-ducks. Ducking exists so STT can hear
 * over music; a barge is exactly the moment a user is talking over playing audio.
 *
 * ⚠️ **Silent unless music is actually playing** — `onDuckMusic` only records a pre-duck volume
 * for a player that is playing above 5 %. That is why this has never been reported, and it is
 * also the bound on this fix's evidence: nothing on a quiet bench device exhibits it.
 *
 * ## Why an enum and not the boolean it replaces
 * The parameter was `resumeWakeWord: Boolean`, and its one `false` caller was the barge — so the
 * flag already *meant* "this is a barge", stated as one of its consequences. Two consequences now
 * hang off the one fact instead of two independent booleans that a third caller could set
 * inconsistently: a barge neither re-arms the detector (the restart would fire mid-LISTENING on
 * the new turn) nor publishes `IDLE` (the announcement above). Same shape as
 * [HaWakeRearmPolicy] — name the fact, derive the rules, test them apart from the service.
 *
 * 📌 **Fourth appearance of one class in three days** — a callback or timer posted by turn N
 * acting inside turn N+1: the stale wake restart ([WakeRestartScheduler]), the watchdog that
 * would fire blind ([StateWatchdog]), the swallowed transcript ([TurnGuard]), and now the
 * released duck. *"Is this still my turn?"* is the standing question; the previous three were
 * fixed by stamping identity onto a callback, and this one by not making the announcement that
 * misleads the listener in the first place.
 */
enum class TurnEnd {
    /** The turn genuinely finished (completed, cancelled, watchdog, voice disabled). */
    COMPLETED,

    /** A wake word interrupted it and a NEW turn is starting in the same breath. */
    BARGE;

    /**
     * May the teardown re-arm the wake detector? Not on a barge: the restart posts 500 ms out
     * and would land mid-`LISTENING` on the new turn, self-triggering on the user's own command
     * audio — the guard in `onWakeWordDetected` prevents that one layer up, and this prevents
     * it being armed at all.
     */
    val resumesWakeWord: Boolean get() = this == COMPLETED

    /**
     * May the teardown publish `IDLE` to state listeners? Not on a barge — the interaction is
     * not over, and the announcement is what the unduck (and any future end-of-turn listener)
     * acts on. The state machine still transitions internally; only the announcement is withheld.
     */
    val publishesIdle: Boolean get() = this == COMPLETED
}
