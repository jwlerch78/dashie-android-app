package com.dashieapp.Dashie.halite.smarthome.relay

/**
 * D-301: consecutive misses per session (an unanswered media read, or a send counter that stopped moving), so a silent
 * state becomes a visible line without flooding the log. The relay polls once a second, so an unlimited line would be
 * ~3600 per hour per session. [line] answers the text to log on miss [firstAt] and every [EVERY]th after it, else null;
 * [hit] (any good read) resets the run. ONE copy for every reader, not hand-rolled counters.
 * [drop] = the line is a `DROP:` (something could not be read). A state observation (a stalled sender) is not a drop and
 * logs without the prefix (O 10-18: the DROP marker stays grep-able for real drops).
 */
internal class RelayMisses(private val marker: String, private val firstAt: Int = 1, private val drop: Boolean = true) {
    private val runs = HashMap<String, Int>()

    fun line(sessionId: String, why: String? = null, detail: String? = null): String? {
        val n = (runs[sessionId] ?: 0) + 1
        runs[sessionId] = n
        // firstAt = 1 keeps the original 1, 10, 20, ...; firstAt = 5 gives 5, 14, 24, ...
        if (n != firstAt && (n < firstAt || (n - firstAt + 1) % EVERY != 0)) return null
        return "${if (drop) "DROP: " else ""}$marker session=$sessionId${why?.let { " why=$it" } ?: ""}${detail?.let { " $it" } ?: ""} n=$n"
    }

    fun hit(sessionId: String) { runs.remove(sessionId) }

    /** The current run (0 after a hit). ONE run drives both a line and any action taken on it, so they cannot disagree. */
    fun count(sessionId: String): Int = runs[sessionId] ?: 0

    companion object { const val EVERY = 10 }
}
