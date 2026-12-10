package com.dashieapp.Dashie.halite.overlay

import android.view.View
import android.view.ViewGroup

/**
 * One thing that wants the centre of the screen: a fired reminder, an announcement, a finished
 * timer's alarm. Implementations describe themselves to [CenterStageHost]; the host decides who is
 * visible, who waits, and who gets bumped.
 *
 * ## Why this interface exists (board row 63)
 *
 * `ScheduledActionExecutor` already owned a full centre-stage policy — a queue, "alarms preempt a
 * non-alarm card and it is re-queued at the FRONT", a `+N more` badge, a 45 s demote-to-corner, and
 * an alarms-are-exempt-from-demotion carve-out. The timer alarm is a **second** centre-stage modal
 * at the same elevation.
 *
 * 🔴 Built standalone it would be a second owner of "who holds the centre", and two modals could
 * occupy it at once — each correct in its own file, neither aware of the other. That is the
 * seam rule's case exactly: **share the first rather than write the second.** So the arbitration
 * moved here unchanged and the reminder path became its first caller, rather than the timer
 * growing a parallel copy of a policy that already worked.
 */
interface StageCard {

    /**
     * An alarm makes a noise that only its own Dismiss button stops, so it may bump a quieter card
     * off the stage and is never demoted out from under the user.
     */
    val isAlarm: Boolean

    /**
     * How long this card may hold the stage before it demotes to a corner card, or null to hold
     * until the user dismisses it. Alarms return null.
     */
    val demoteAfterMs: Long?

    /** Build the view. Return null to decline the stage (the host then drains the queue). */
    fun createView(container: ViewGroup, onDismiss: () -> Unit): View?

    /**
     * The card is now visible.
     *
     * @param replayed true when this card has been on the stage before — it was bumped by an alarm
     *        and is now coming back. Sound and speech are first-showing only; replaying them would
     *        make an interruption sound like a second event.
     */
    fun onPresented(replayed: Boolean) {}

    /** How many cards are waiting behind this one, for a "+N more" style badge. */
    fun onQueueDepthChanged(waiting: Int) {}

    /** The stage was given up because [demoteAfterMs] elapsed — leave a trace somewhere quieter. */
    fun onDemoted() {}

    /** The card left the stage for any reason. Stop sounds, release listeners. */
    fun onDismissed() {}
}
