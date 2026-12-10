package com.dashieapp.Dashie.halite.voice

/**
 * Which TURN a callback belongs to — so a callback posted by one turn cannot act inside the next.
 *
 * ## 🔴 The defect this exists to make unrepresentable (T, vc193, 5/5 deterministic)
 * `HaLocalSttStage` ends a turn early on a false wake (row 76). The STT provider's teardown is
 * ASYNCHRONOUS, so its callback could land *after* the next turn's `onSessionStarted` had already
 * set `listening = true` and reset `delivered`. The stale callback then called `stopCapture()` on
 * a turn that was genuinely listening: `pump.keepRunning` died, the early-close check became a
 * no-op, and nothing remained to deliver a transcript **the decoder had already produced
 * correctly**. The user waited out the 20 s watchdog and got silence.
 *
 * Severity is what makes this worth a type: the trigger is a FALSE WAKE — the very event row 76
 * exists to make less annoying — so the regression cost a false wake 4 s of dead air *plus* the
 * user's next real command. Worse than the problem it was fixing.
 *
 * 📌 Cancelling at turn start narrows the window but cannot close it: cancelling a session does
 * not un-queue callbacks already in flight. Only identity does.
 *
 * ## The class, not the instance
 * This is the third appearance of one shape in a day — a timer/callback posted by turn N arriving
 * inside turn N+1: the stale wake restart ([WakeRestartScheduler]), the watchdog that would fire
 * blind ([StateWatchdog]'s re-check), and now this. Each was fixed by asking *"is this still my
 * turn?"* before acting. Where a lifecycle can outlive the turn that started it, that question is
 * mandatory rather than defensive.
 */
class TurnGuard {

    private var current = 0

    /** Begin a new turn; the returned generation stamps every callback registered for it. */
    fun beginTurn(): Int = ++current

    /** True when [gen] belongs to a turn that has since been superseded — do not act. */
    fun isStale(gen: Int): Boolean = gen != current

    /** For logging: the turn that is live now. */
    fun currentTurn(): Int = current
}
