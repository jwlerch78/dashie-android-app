package com.dashieapp.Dashie.halite.voice

/**
 * The ONE owner of "restart the wake-word detector" on the HA-Assist lane.
 *
 * ## 🔴 Why this exists: `start()` is DESTRUCTIVE, and four call sites assumed it wasn't
 * `DualEngineDetector.start()` calls `clearDetectionState()`, which wipes
 * `eiConfidence` / `eiDetectionTime` / `mwwConfidence` / `mwwDetectionTime` — **the slots a
 * detection sits in while it waits for the other engine to corroborate it.** Calling `start()`
 * on a detector that is already running therefore does not "re-arm" it; it silently discards
 * whatever detection is mid-corroboration.
 *
 * 📌 That is the mechanism behind T's #43, and it explains its discriminator exactly.
 * `handleVoiceInteractionComplete` posted an unconditional restart **+500 ms** out, while
 * `rearmWakeIfListeningIsOver` had already re-armed the detector on leaving `LISTENING` — so the
 * detector was live and the restart's only effect was the wipe. A wake whose EI fire landed at
 * +0.46 s was still awaiting corroboration when the wipe ran at +0.50 s and died; one at +0.60 s
 * landed after the wipe and lived. **Measured: 2/2 dropped at EI 67 % and 80 %, 15/15 honoured
 * from +0.60 s including EI 44 %** — an 80 % wake discarded 0.13 s before a 44 % one was
 * accepted. Position, not signal strength, which is what a threshold theory could never explain.
 *
 * ## And the same posted restart is #56
 * It was never cancellable, so when a new turn started inside those 500 ms the stale restart
 * fired **into** it — T measured it landing 33 ms into the next turn's `CONNECTING`, i.e. inside
 * the recording window that is supposed to be detector-free, where it can self-trigger on the
 * user's own command audio. `stopVoiceInteraction(TurnEnd.BARGE)` (`resumeWakeWord = false` when
 * this was written; the flag became [TurnEnd] on 2026-08-28) was added at vc189 to
 * dodge exactly this on the interrupt path; cancelling generalises that fix to every path
 * instead of repeating it per caller.
 *
 * ⇒ **#43 and #56 are one defect** — an uncancelled, unguarded restart — and they close together.
 *
 * ## The shape, and why it is a holder rather than a fourth guard
 * There were FOUR sites that restart the detector and only ONE of them checked `isDetecting()`
 * first (`rearmWakeIfListeningIsOver`). Three hand-written copies of one rule, one of which had
 * the guard: the same shape as the `stopAllSpeech` defect (four stop-sites, each covering a
 * different subset of six owners). Adding a fourth copy of the guard would have fixed the
 * instance and left the class, so every site routes through here instead.
 *
 * Pure: the caller supplies posting/cancelling and the detector predicate, so the decision is
 * JVM-testable without Android.
 */
class WakeRestartScheduler(
    private val isDetecting: () -> Boolean,
    private val startDetector: () -> Unit,
    private val post: (delayMs: Long, action: Runnable) -> Unit,
    private val cancel: (action: Runnable) -> Unit,
    private val log: (String) -> Unit = {},
) {
    private var pending: Runnable? = null

    /**
     * Restart NOW if the detector is actually down.
     *
     * 🔴 The `isDetecting` skip is the #43 fix and is not an optimisation: calling `start()` on a
     * live detector destroys in-flight detection state (see the class doc). "Already detecting"
     * is the success case, not a reason to try harder.
     */
    fun restartNow(reason: String) {
        if (isDetecting()) {
            log("Wake restart ($reason) skipped — already detecting; start() would clear pending detection state")
            return
        }
        log("Wake restart ($reason)")
        startDetector()
    }

    /**
     * Restart after [delayMs], replacing any restart already pending.
     *
     * Replacing rather than stacking matters: two overlapping restarts mean two wipes at two
     * unpredictable moments, which is a wider dead window than either alone.
     */
    fun schedule(delayMs: Long, reason: String) {
        cancelPending()
        val r = object : Runnable {
            override fun run() {
                if (pending === this) pending = null
                restartNow(reason)
            }
        }
        pending = r
        post(delayMs, r)
    }

    /**
     * Drop a pending restart — the #56 fix.
     *
     * 🔴 Call this whenever the detector is deliberately stopped for a recording window. A
     * restart posted by the PREVIOUS turn does not know a new turn began, and firing inside it
     * re-arms the detector on the user's own command audio.
     */
    fun cancelPending() {
        pending?.let { cancel(it) }
        pending = null
    }

    /** Test seam only — is a restart currently queued? */
    internal fun hasPending(): Boolean = pending != null
}
