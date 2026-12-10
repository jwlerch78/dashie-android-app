package com.dashieapp.Dashie.halite.smarthome.ha

import android.util.Log

/**
 * A DROP that repeats on a timer is logged ONCE when it starts, and the number of times it went unlogged is carried on
 * the line that says it stopped (HC 11-12, structure E; O's amendment: "carry the suppressed count on the next
 * transition"). Without the count a DROP that fired 8,600 times and one that fired once would read the same; standing
 * rule 2 wants the drop LOUD, not the line count high. Measured before: two WARNs every 10 s on the Kingtop, all day.
 *
 * The JS twin is js/data/smart-home/drop-once.js (the page's own DROPs); they share no data, only the idea.
 */
class DropOnce(private val tag: String, private val message: String) {
    @Volatile private var firing = false
    @Volatile private var suppressed = 0

    /** The condition holds now. Logs [message] only when it was not already holding. */
    @Synchronized fun fire() {
        if (firing) { suppressed++; return }
        firing = true
        Log.w(tag, message)
    }

    /** The condition stopped. Logs [stopped] with how many repeats went unlogged; silent when it was not firing. */
    @Synchronized fun clear(stopped: String) {
        if (!firing) return
        Log.i(tag, "$stopped (suppressed=$suppressed repeats of: $message)")
        firing = false; suppressed = 0
    }

    internal val suppressedCount: Int get() = suppressed
    internal val isFiring: Boolean get() = firing
}
