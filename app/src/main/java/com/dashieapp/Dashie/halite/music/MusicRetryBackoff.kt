package com.dashieapp.Dashie.halite.music

/**
 * GitHub dashie-android-app#24: how long a music loop waits after its Nth failure in a row.
 *
 * The MA poller and the recently-played loop both retried on a FIXED short delay forever (5 s and 3 s), so a
 * tablet with no reachable Music Assistant opened a socket every few seconds for as long as it ran. Doubling from
 * [baseMs] to [capMs] keeps the first retries quick (a server that is restarting comes back fast) and makes an
 * absent server cost one attempt a minute. Callers reset the streak to 0 on any success.
 *
 * One function for both loops, so the two cannot drift into different curves.
 */
object MusicRetryBackoff {
    const val CAP_MS = 60_000L

    /** Delay before the next attempt after [failureStreak] consecutive failures (1 = the first failure). */
    fun delayMs(failureStreak: Int, baseMs: Long, capMs: Long = CAP_MS): Long {
        if (failureStreak <= 1) return baseMs
        val shift = (failureStreak - 1).coerceAtMost(20)  // 2^20 x base is far past any cap; avoids overflow
        return (baseMs shl shift).coerceAtMost(capMs)
    }
}
