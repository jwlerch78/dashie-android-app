package com.dashieapp.Dashie.halite.voice

import android.util.Log
import com.dashieapp.Dashie.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A bench-only affordance that lets the silent-turn early close **skip its session cancel**, so
 * the stale-callback defect [TurnGuard] guards against can be reproduced ON PURPOSE.
 *
 * ## 🔴 Why a defense needs a way to be exercised
 * T's argument, adopted (s179 cont.13): `TurnGuard` (layer 2) exists to catch a straggler from
 * **a cause nobody has thought of yet**. Layer 1 — cancelling the provider session at the early
 * close — removed today's known source, so the day layer 2 matters is the day a future change
 * reintroduces a straggler somewhere else, *and by then nobody will remember it was never
 * exercised.* T's certification round measured **0 swallows AND 0 `stale STT` markers across ~60
 * turns**, and scored layer 2 **UNEXERCISED** rather than green — the honest tier, since a guard
 * that never fires cannot be distinguished from a guard that does not work.
 *
 * > **A defense you cannot exercise is a defense that rots** — and identity-stamping rots
 * > *silently* (a missed stamp site, a counter that stops incrementing).
 *
 * ## What it does, and why this shape rather than a synthetic delay
 * It re-creates the **real** mechanism instead of simulating one: with the probe armed, the early
 * close stops the pump and delivers but leaves the provider session LIVE, exactly as it did at
 * vc193. The provider's own asynchronous teardown then lands inside the next turn on its own
 * schedule — the same straggler, from the same source, with the same timing. A `Thread.sleep`
 * would have proven only that a delay can be inserted.
 *
 * ## T's acceptance spec, recorded so it survives this file's author
 * *With the hook armed: the swallow's CAUSE reproduces (a stale callback lands in turn N+1) **and**
 * `DROP: stale STT` fires **and** the transcript is still delivered.* That combination is what
 * proves layer 2 catches what layer 1 would otherwise have had to.
 * ⚠️ Note the third clause: a run where the transcript is swallowed is a **FAIL**, not a
 * successful reproduction. The probe removes layer 1, not layer 2.
 *
 * ## Safety
 * - **ONE-SHOT.** [consumeSkipCancel] clears the latch, so a forgotten arm cannot leave the lane
 *   permanently defective — it costs exactly one early close.
 * - **In memory only.** No pref, no persistence; a process restart disarms it.
 * - **DEBUG builds only**, self-guarded here rather than only at the caller, because this
 *   deliberately reintroduces a defect that shipped. `build-install.sh` builds
 *   `assembleStagingDebug`, so the bench APKs T drives reach it and no store artifact does.
 * - **Loud at both ends** (standing rule 2): arming logs, and taking effect logs.
 */
object SttTeardownProbe {

    private const val TAG = "SttTeardownProbe"

    private val armed = AtomicBoolean(false)

    /**
     * Overridable ONLY by tests — the release-refusal leg is otherwise unreachable from a unit
     * test, since tests run against `stagingDebug` where `BuildConfig.DEBUG` is true. A branch
     * that cannot be exercised is exactly what this whole object exists to complain about.
     */
    internal var debugBuild: Boolean = BuildConfig.DEBUG

    /**
     * Arm the next early close to skip its session cancel. Returns false (and arms nothing) on a
     * non-debug build.
     */
    fun arm(): Boolean {
        if (!debugBuild) {
            Log.w(TAG, "DROP: refusing to arm the teardown probe on a non-debug build — " +
                "it deliberately reintroduces the vc193 swallow")
            return false
        }
        armed.set(true)
        Log.w(TAG, "ARMED: the next silent-turn early close will NOT cancel its STT session. " +
            "Expect a stale callback in the following turn, and expect TurnGuard to DROP it.")
        return true
    }

    /**
     * Called by the early close. True means "leave the session live this once" — and clears the
     * latch in the same operation, so it can never fire twice from one arm.
     */
    fun consumeSkipCancel(): Boolean {
        if (!armed.getAndSet(false)) return false
        Log.w(TAG, "PROBE: skipping the early-close session cancel (layer 1) ON PURPOSE — " +
            "TurnGuard (layer 2) is now the only thing standing between the straggler and the " +
            "next turn's transcript")
        return true
    }

    /** For a bench that wants to abandon a run without spending the arm. */
    fun disarm() {
        if (armed.getAndSet(false)) Log.w(TAG, "PROBE: disarmed without firing")
    }

    /** Inspection only — never gate behaviour on this; [consumeSkipCancel] is the decision. */
    fun isArmed(): Boolean = armed.get()
}
