package com.dashieapp.Dashie.halite.voice.stt

import com.dashieapp.Dashie.voice.realtime.LiveTokenClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * HV step 2: the household-key token cache. A fake mint that completes only when the test says so, and a
 * fake clock, so each rule is observed rather than assumed: one token per session, single-flight minting,
 * the 30 s start-window margin, and a failed mint reported as null (never a silent switch of key).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveTokenCacheTest {

    private var clock = 1_000_000L
    private val pending = mutableListOf<(LiveTokenClient.Result?) -> Unit>()
    private var mints = 0
    private val cache = LiveTokenCache(mint = { done -> mints++; pending += done }, now = { clock })

    private fun complete(token: String?, windowMs: Long = 120_000L) {
        val done = pending.removeAt(0)
        done(token?.let { LiveTokenClient.Result(it, clock + windowMs) })
    }

    @Test
    fun `cold acquire mints once and hands that token to the caller`() {
        var got: String? = "unset"
        cache.acquire { got = it }
        assertEquals(1, mints)
        complete("auth_tokens/a")
        assertEquals("auth_tokens/a", got)
    }

    @Test
    fun `a token is handed out once, and the next one is minted ahead`() {
        cache.acquire {}; complete("auth_tokens/a")          // spent by session 1
        assertEquals("replacement minted right after the hand-out", 2, mints)
        complete("auth_tokens/b")                             // held for the next session
        var second: String? = null
        cache.acquire { second = it }
        assertEquals("the held token, no wait", "auth_tokens/b", second)
        assertEquals("…and its replacement is on the way", 3, mints)
    }

    @Test
    fun `concurrent cold acquires share one mint`() {
        var a: String? = "unset"; var b: String? = "unset"
        cache.acquire { a = it }
        cache.acquire { b = it }
        assertEquals("single-flight", 1, mints)
        complete("auth_tokens/a")
        assertEquals("auth_tokens/a", a)
        assertEquals("the second caller is not handed the same token; it waits on a fresh mint", "unset", b)
        complete("auth_tokens/b")
        assertEquals("auth_tokens/b", b)
    }

    @Test
    fun `a held token too close to its start-window end is not handed out`() {
        cache.prewarm(); complete("auth_tokens/old")
        clock += 120_000L - LiveTokenCache.MIN_START_WINDOW_MS + 1   // 29.999 s of window left
        var got: String? = "unset"
        cache.acquire { got = it }
        assertEquals("unset", got)
        assertEquals("a fresh mint instead", 2, mints)
        complete("auth_tokens/new")
        assertEquals("auth_tokens/new", got)
    }

    @Test
    fun `a failed mint reports null and does not retry on its own`() {
        var got: String? = "unset"
        cache.acquire { got = it }
        complete(null)
        assertNull(got)
        assertEquals("no retry storm against an unreachable box", 1, mints)
    }
}
