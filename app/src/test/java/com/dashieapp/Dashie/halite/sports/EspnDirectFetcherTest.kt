package com.dashieapp.Dashie.halite.sports

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The device-direct ESPN transport.
 *
 * 🔴 THE LEG THAT MATTERS MOST IS THE USER-AGENT ONE, and it is not a style assertion. John ruled
 * okhttp (2026-09-21) and the execution is to set **no** `User-Agent` at all, letting OkHttp's
 * `BridgeInterceptor` supply its own. The failure that leg prevents is invisible in code review: a
 * later "let's identify ourselves politely" edit adds a branded string, ESPN 403s it, and **every
 * sports card in every household goes empty** with a failure that reads as ESPN blocking Dashie
 * rather than as a string change. Measured 2026-09-21: `okhttp/<version>` → 200 at every version tried;
 * a Chrome string, `Dashie/1.1.5` and `Dashie/1.1.5 (+https://dashieapp.com)` → 403; no UA → 403.
 *
 * ⚠️ The assertion is that the request ARRIVES carrying `okhttp/…` and that we set nothing
 * ourselves — a leg that only checked "no explicit header" would pass on a build that stripped the
 * UA entirely, which is one of the 403 cases.
 */
@RunWith(RobolectricTestRunner::class)
// targetSdk is 36 and Robolectric's max is 35, so an unpinned run fails to CONFIGURE — not a
// test failure, an initialisation error that names no assertion. Pinned like every other
// suite here (`ImmichAlbumFetchTest` uses 34).
@Config(sdk = [34])
class EspnDirectFetcherTest {

    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    // ── the host gate, which is pure and needs no server ─────────────────────────────────────────

    @Test fun `only the ESPN host is allowed`() {
        assertTrue(EspnDirectFetcher.hostAllowed("https://site.api.espn.com/apis/site/v2/sports/football/nfl/scoreboard"))
        assertFalse(EspnDirectFetcher.hostAllowed("https://evil.example.com/apis/site/v2/x"))
        assertFalse(EspnDirectFetcher.hostAllowed("https://site.api.espn.com.evil.example.com/x"))
        assertFalse(EspnDirectFetcher.hostAllowed("not a url"))
        assertFalse(EspnDirectFetcher.hostAllowed(""))
    }

    @Test fun `a refused host still ANSWERS, so the page does not wait out its timeout`() {
        val latch = CountDownLatch(1)
        var answer: String? = null
        EspnDirectFetcher.fetch("req-9", "https://evil.example.com/x") { answer = it; latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        val env = JSONObject(answer!!)
        assertFalse(env.getBoolean("success"))
        assertTrue(env.getString("error").contains("refused host"))
    }

    // ── the user agent ───────────────────────────────────────────────────────────────────────────

    @Test fun `WE set no user agent - the header we build carries none`() {
        // Half the claim, and the half a later edit would break: a branded string added here 403s.
        assertNull(EspnDirectFetcher.buildRequest("https://site.api.espn.com/x").header("User-Agent"))
        assertEquals("application/json", EspnDirectFetcher.buildRequest("https://site.api.espn.com/x").header("Accept"))
    }

    @Test fun `and it ARRIVES carrying okhttp's own - which is the half that matters`() {
        // 🔴 "We set no header" is NOT the same claim as "the request carries okhttp/…": sending no UA
        // at all is one of the measured 403 cases, so a leg that only checked our own builder would
        // pass on a build that stripped it. This sends a request built by the SHIPPED builder through
        // a real OkHttp client and reads what the far end actually received.
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"events":[]}"""))
        OkHttpClient().newCall(EspnDirectFetcher.buildRequest(server.url("/x").toString())).execute().close()
        val ua = server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("User-Agent")
        assertTrue("arrived with User-Agent=$ua", ua != null && ua.startsWith("okhttp/"))
    }

    @Test fun `the host gate is not bypassable - a refused URL never reaches the network`() {
        val latch = CountDownLatch(1)
        EspnDirectFetcher.fetch("req-2", server.url("/x").toString()) { latch.countDown() }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertEquals("a refused host must not reach the network", 0, server.requestCount)
    }

    // ── the envelope, which is a registered cross-boundary contract ───────────────────────────────

    @Test fun `the envelope key set is exactly the one the page reads`() {
        // 🔴 KEY SET, not "the strings appear" (A's review): a check that greps for "requestId" passes
        // while one side emits {requestId, ok} and the other {requestId, success} — which IS the drift.
        val ok = JSONObject(EspnDirectFetcher.envelope("r", true, 200, "{}", null))
        assertEquals(setOf("requestId", "success", "status", "data"), ok.keys().asSequence().toSet())
        val bad = JSONObject(EspnDirectFetcher.envelope("r", false, 403, null, "http-403"))
        assertEquals(setOf("requestId", "success", "status", "error"), bad.keys().asSequence().toSet())
        assertEquals("r", ok.getString("requestId"))
        assertEquals(200, ok.getInt("status"))
        assertTrue(ok.getBoolean("success"))
    }

    @Test fun `a success carries data and no error, a failure the reverse`() {
        val ok = JSONObject(EspnDirectFetcher.envelope("r", true, 200, """{"events":[]}""", null))
        assertEquals("""{"events":[]}""", ok.getString("data"))
        assertFalse(ok.has("error"))
        val bad = JSONObject(EspnDirectFetcher.envelope("r", false, 0, null, "boom"))
        assertFalse("a failure must not carry a body the caller might upload", bad.has("data"))
        assertEquals("boom", bad.getString("error"))
    }

    @Test fun `an empty error and an empty data are omitted rather than sent as null`() {
        // `JSONObject.put(key, null as String?)` REMOVES the key; this pins that the two are built
        // the same way, because a literal "null" string reaching the page would parse as a body.
        val ok = JSONObject(EspnDirectFetcher.envelope("r", true, 200, "x", null))
        assertNull(ok.opt("error"))
    }
}
