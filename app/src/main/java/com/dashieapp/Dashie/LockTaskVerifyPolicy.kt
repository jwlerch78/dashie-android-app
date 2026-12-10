package com.dashieapp.Dashie

/**
 * Did screen pinning actually engage? Decided by polling over a window, never by one timed read.
 *
 * ## Why (board D-084)
 *
 * `MainKioskController` used to read `lockTaskModeState` ONCE, 750 ms after `startLockTask()`,
 * and treat `NONE` as "this ROM cannot pin". On a Samsung the pin does not engage until the user
 * taps OK on the system's "App is pinned" confirmation, so that read was NONE on every re-pin —
 * including every return from a launched app — and produced three false outputs from one read:
 * the toast, a `DROP:` claiming the shade is not blocked, and a durable `PersistentLog` line
 * recording the device as unable to pin, which is what a later diagnosis would trust.
 *
 * ## The rule
 *
 * - Engaged at any check → done, and record HOW LONG it took (useful fleet data: a device-owner
 *   pin is immediate, a confirmation pin takes as long as the user takes).
 * - Not engaged → keep checking every [POLL_INTERVAL_MS] until [GIVE_UP_AFTER_MS].
 * - Still not engaged at the end → give up, saying only what we know. "The user declined the
 *   confirmation" and "the ROM has no pinning" look identical from here, so the message must not
 *   claim either one ([TOAST_TEXT]).
 * - No toast when Dashie is not in front: an app launched in the meantime unpins us, and a toast
 *   saying pinning failed on top of that app would be both confusing and wrong.
 */
object LockTaskVerifyPolicy {
    /** The transition is asynchronous; an immediate read races it. */
    const val FIRST_CHECK_MS = 750L
    const val POLL_INTERVAL_MS = 1_000L
    /** Long enough for a person to read and accept the confirmation. */
    const val GIVE_UP_AFTER_MS = 30_000L

    const val TOAST_TEXT = "App Lock: screen pinning didn't turn on — using fullscreen only."

    sealed interface Decision {
        data class Engaged(val afterMs: Long) : Decision
        data class KeepWaiting(val nextCheckInMs: Long) : Decision
        data class GaveUp(val showToast: Boolean) : Decision
    }

    fun decide(elapsedMs: Long, engaged: Boolean, hostInFront: Boolean): Decision = when {
        engaged -> Decision.Engaged(elapsedMs)
        elapsedMs < GIVE_UP_AFTER_MS -> Decision.KeepWaiting(POLL_INTERVAL_MS)
        else -> Decision.GaveUp(showToast = hostInFront)
    }
}
