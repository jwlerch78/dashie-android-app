package com.dashieapp.Dashie.halite

import kotlin.math.abs

/**
 * The one definition of "how much has the light changed, and is that enough to wake".
 *
 * ## Why this is shared and not written twice (board D-027)
 *
 * Two places need the same answer: [MotionWakeManager], which decides whether to wake, and
 * [com.dashieapp.Dashie.halite.sidebar.LightWakeCalibrationDialog], which draws the user a live
 * graph so they can pick the threshold.
 *
 * 🔴 **The graph is only useful if it plots the number the wake rule actually compares.** If the
 * dialog computed its own delta — a rolling average, say, while the manager kept using the first
 * sample as the resting level — the picture would stay entirely plausible and the user would be
 * calibrating against a quantity nothing tests. Nothing would throw, nothing would log, and the
 * only symptom would be a threshold that does not behave the way the graph promised.
 *
 * `lint:discovery` flagged the first draft, where the dialog re-implemented this with a comment
 * saying it "mirrors MotionWakeManager". That comment was accurate, which is exactly why it was
 * the wrong solution: it documented a duplication instead of removing one. Eliminating beats
 * declaring (CLAUDE.md seam rule, tier 1).
 */
object LightWakeRule {

    /** No resting level has been observed yet. The first reading establishes it. */
    const val NO_BASELINE = -1f

    /**
     * How far the current reading sits from the room's settled level, in lux.
     *
     * A DELTA, never an absolute: a bright room and a dark one both rest at zero here, which is
     * why the threshold means "how much must change" rather than "how bright must it get".
     */
    fun delta(lux: Float, restingLux: Float): Float = abs(lux - restingLux)

    /**
     * Does [delta] clear the wake bar? Strictly greater, matching the original
     * `lightChange > lightChangeThreshold` — a change exactly equal to the threshold does NOT
     * wake, and that boundary is preserved deliberately so an existing install's behaviour is
     * unchanged by this refactor.
     */
    fun wakes(delta: Float, thresholdLux: Float): Boolean = delta > thresholdLux

    /** One sample's answer: how far from resting, and whether that clears the bar. */
    data class Reading(val delta: Float, val crossed: Boolean)

    /**
     * The resting level and its RE-ANCHOR rule — the half of this contract that sharing
     * [delta]/[wakes] did not cover.
     *
     * 🔴 **WHY THIS EXISTS (John, on-device, 2026-09-22: *"now it's level below the 5 lux level.
     * right below it. not sure what changed?"*).** The formula was shared; the baseline lifecycle
     * was still written twice, and the two copies disagreed. [MotionWakeManager] re-anchored after
     * every wake and reset on each screen-dim; the calibration dialog anchored on its FIRST sample
     * and never again. So the moment the room drifted — or the user covered and uncovered the
     * sensor, which is the first thing anyone does while calibrating — the dialog's delta settled
     * at the gap between "now" and "whenever the dialog opened" and parked there. A flat trace at
     * a constant false offset, and a threshold chosen against a quantity the wake rule would never
     * produce.
     *
     * 📌 This file's own header predicted it — *"the picture would stay entirely plausible and the
     * user would be calibrating against a quantity nothing tests"* — and still shipped it, because
     * extracting the arithmetic felt like closing the seam. **A shared formula driving two
     * duplicated state machines is still a hand-mirror.** The state is the contract too.
     *
     * Drive one of these per consumer and the graph plots exactly what the wake path decides.
     */
    class Tracker {
        /** The room's settled level, or [NO_BASELINE] before the first sample. */
        var restingLux: Float = NO_BASELINE
            private set

        /** Forget the resting level — the next sample re-establishes it (screen dim, dialog open). */
        fun reset() { restingLux = NO_BASELINE }

        /**
         * Feed one sensor sample. Returns null while anchoring (the very first reading, which
         * establishes the resting level and decides nothing), otherwise this sample's [Reading].
         *
         * ⚠️ Re-anchors internally on a crossing, exactly as the wake path always did — so a
         * caller must NOT also assign a baseline of its own. That is the duplication this removes.
         */
        fun observe(lux: Float, thresholdLux: Float): Reading? {
            if (restingLux < 0f) {
                restingLux = lux
                return null
            }
            val d = delta(lux, restingLux)
            val crossed = wakes(d, thresholdLux)
            if (crossed) restingLux = lux
            return Reading(d, crossed)
        }
    }
}
