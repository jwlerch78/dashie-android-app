package com.dashieapp.Dashie.halite.voice

/**
 * A hang-breaker for ONE voice state: if the turn is still in [armedFor] after [timeoutMs],
 * run [onFire].
 *
 * ## Why this is a parameterised owner and not three functions
 * `HaVoiceService` carried three of these hand-written — CONNECTING, PROCESSING and (since
 * vc190) LISTENING — each ~30 lines of the same four steps: cancel any existing runnable, post a
 * new one, re-check the state at fire time, log both ends. Three copies of one rule.
 *
 * 🔴 **The cost of that was concrete, not theoretical: `LISTENING` had NO watchdog at all until
 * vc190**, while its two neighbours did. A turn that never received a transcript hung
 * indefinitely — John's stuck orange bar, clearable only by force-stop — and it stayed that way
 * because "add a watchdog" meant writing a fourth copy rather than naming a state. With this,
 * adding one is a declaration; forgetting one is visible as an absent declaration rather than as
 * thirty lines nobody wrote.
 *
 * ## The re-check at fire time is load-bearing
 * [onFire] runs only if the state is STILL [armedFor]. A watchdog that fired blind would tear
 * down whatever turn happened to be live when it came due — which is the same class as the stale
 * wake restart in [WakeRestartScheduler]: a timer posted by one turn landing inside the next.
 * Cancelling is still the primary defence; this is the backstop for the paths that forget.
 *
 * Pure: posting/cancelling and the state read are injected, so the behaviour is JVM-testable.
 */
class StateWatchdog<S>(
    private val name: String,
    private val timeoutMs: Long,
    private val armedFor: S,
    private val stateNow: () -> S,
    private val onFire: () -> Unit,
    private val post: (delayMs: Long, action: Runnable) -> Unit,
    private val cancel: (action: Runnable) -> Unit,
    private val log: (String) -> Unit = {},
) {
    private var pending: Runnable? = null

    /** Arm (or re-arm) the watchdog, replacing any run already pending. */
    fun arm() {
        cancel()
        val r = object : Runnable {
            override fun run() {
                if (pending === this) pending = null
                if (stateNow() != armedFor) return   // the turn moved on — nothing to break
                log("DROP: $name watchdog — still $armedFor after ${timeoutMs}ms")
                onFire()
            }
        }
        pending = r
        post(timeoutMs, r)
        log("Started $name watchdog (${timeoutMs}ms)")
    }

    /** Disarm. Safe to call when nothing is pending. */
    fun cancel() {
        pending?.let {
            cancel(it)
            pending = null
            log("Cancelled $name watchdog")
        }
    }

    /** Test seam only. */
    internal fun isArmed(): Boolean = pending != null
}
