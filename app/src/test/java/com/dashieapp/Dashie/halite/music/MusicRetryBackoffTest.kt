package com.dashieapp.Dashie.halite.music

import org.junit.Assert.assertEquals
import org.junit.Test

/** GitHub #24: the music loops back off on repeated failure instead of retrying every few seconds forever. */
class MusicRetryBackoffTest {

    @Test
    fun `the poller's curve - 5s doubling to a 60s cap`() {
        val delays = (1..7).map { MusicRetryBackoff.delayMs(it, 5_000) }
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L, 60_000L), delays)
    }

    @Test
    fun `the recently-played curve - 3s doubling to a 60s cap`() {
        val delays = (1..7).map { MusicRetryBackoff.delayMs(it, 3_000) }
        assertEquals(listOf(3_000L, 6_000L, 12_000L, 24_000L, 48_000L, 60_000L, 60_000L), delays)
    }

    @Test
    fun `a long outage stays at the cap and never overflows`() {
        assertEquals(60_000L, MusicRetryBackoff.delayMs(10_000, 5_000))
        assertEquals(60_000L, MusicRetryBackoff.delayMs(Int.MAX_VALUE, 3_000))
    }

    @Test
    fun `the first failure and a reset streak retry at the base`() {
        assertEquals(5_000L, MusicRetryBackoff.delayMs(1, 5_000))
        assertEquals(5_000L, MusicRetryBackoff.delayMs(0, 5_000))
    }
}
