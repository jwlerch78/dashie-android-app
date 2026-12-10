package com.dashieapp.Dashie.halite.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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

/**
 * D-242 — the Music Assistant URL must resolve to a candidate that ANSWERS, not the first one that
 * happens to be non-empty.
 *
 * Background: a household's HA box changed IP; the MA URL did not follow. The stale value lives in
 * HOME ASSISTANT (`music_token_store.py`), survives an app reinstall, and is only replaced by a
 * SUCCESSFUL MA login — so it is a deadlock, because the stale value is what breaks the login.
 *
 * Two of these legs are the ones O required at review: a healed case that names the winner, and an
 * all-fail case that names every loser. The silent-failure arm matters most — the defect being fixed
 * is a function that returned something while nobody could tell it was wrong.
 *
 * ⚠️ Each assertion was shown able to fail; the injections are named per leg.
 *
 * Port note: the derived rungs rebuild a host on MA's fixed port 8095, so the live server binds 8095
 * explicitly. A machine already using 8095 fails these legs loudly rather than silently.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MaUrlResolverTest {

    /** Port 1 is reserved and never listening — a connection here refuses immediately. */
    private val dead = "http://127.0.0.1:1"
    private val deadAlt = "http://127.0.0.1:9"

    private lateinit var prefs: HalitePreferences
    private var server: MockWebServer? = null

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = HalitePreferences(ctx)
    }

    @After
    fun tearDown() {
        server?.shutdown()
    }

    /** A live server on MA's real port, so the HA-derived rung can actually win. */
    private fun startOnMaPort(): MockWebServer =
        MockWebServer().also {
            it.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            it.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            it.start(8095)
            server = it
        }

    /**
     * Leg 1 — the repair, end to end: two dead rungs are SKIPPED and the HA-derived rung wins.
     *
     * This is the reporter's exact shape: HA moved, the stored MA host is the old one, and the
     * correct address is derivable from the HA host we are talking to.
     *
     * Fault injection: making `resolve` return the first non-empty candidate (the pre-fix behaviour)
     * reds this on both the url and the healed flag.
     */
    @Test
    fun `skips dead rungs and heals from the HA host`() {
        startOnMaPort()
        prefs.connection.haBaseUrl = "http://127.0.0.1:8123"
        prefs.connection.maApiUrl = dead

        val outcome = MaUrlResolver.resolve(prefs, centralUrl = deadAlt)

        assertEquals("http://127.0.0.1:8095", outcome.url)
        assertEquals("ha-derived", outcome.source)
        assertTrue("the stored url was wrong, so this had to heal", outcome.healedLocally)
        assertEquals(
            "the heal must persist, or the next call repeats the whole probe",
            "http://127.0.0.1:8095", prefs.connection.maApiUrl
        )
    }

    /**
     * Leg 2 — THE LOUD ARM. Nothing answers, so nothing is adopted and every loser is named.
     *
     * The requirement is not merely that it returns null: it is that `tried` accounts for EVERY
     * candidate, because the bug being fixed was a silent wrong answer.
     *
     * Fault injection: returning the first candidate when all probes fail reds the null assertion;
     * dropping entries from `tried` reds the size assertion.
     */
    @Test
    fun `names every candidate when none answer`() {
        prefs.connection.haBaseUrl = "http://127.0.0.1:8123"
        prefs.connection.maApiUrl = dead
        prefs.connection.maServerUrl = deadAlt

        val outcome = MaUrlResolver.resolve(prefs, centralUrl = "http://127.0.0.1:7")

        assertNull("no candidate answered, so none may be adopted", outcome.url)
        assertEquals("none", outcome.source)
        assertFalse(outcome.healedLocally)
        assertEquals(
            "every candidate must be accounted for: ${outcome.tried}",
            MaUrlResolver.candidatesFor(prefs, "http://127.0.0.1:7").size, outcome.tried.size
        )
        assertTrue(
            "each loser must say it did not answer: ${outcome.tried}",
            outcome.tried.all { it.endsWith("no answer") }
        )
        assertEquals(
            "a failed resolve must not touch the stored url",
            dead, prefs.connection.maApiUrl
        )
    }

    /**
     * Leg 3 — the control that protects working households: a stored url that ANSWERS is returned
     * unchanged and nothing is healed.
     *
     * Without this leg the fix could "repair" every working setup onto the HA host, which breaks any
     * household running MA on a separate box. That is the failure mode this whole design avoids by
     * probing rather than comparing hosts.
     *
     * Fault injection: preferring the HA-derived rung over a working stored one reds the source.
     */
    @Test
    fun `leaves a working stored url alone`() {
        val live = startOnMaPort()
        val liveUrl = "http://127.0.0.1:${live.port}"
        // A DIFFERENT, unreachable HA host: if the resolver preferred derivation it would fail here.
        prefs.connection.haBaseUrl = "http://127.0.0.1:1"
        prefs.connection.maApiUrl = liveUrl

        val outcome = MaUrlResolver.resolve(prefs)

        assertEquals(liveUrl, outcome.url)
        assertEquals("stored", outcome.source)
        assertFalse("nothing was wrong, so nothing should have been healed", outcome.healedLocally)
        assertFalse(outcome.publishedCentrally)
    }

    /**
     * Leg 4 — the household write is GATED (O's review): a device that reached HA over a NON-LOCAL
     * host heals itself but must not publish to everyone else.
     *
     * Why this gate exists: a probe answers "can I reach this, now, from THIS network". A device on
     * cellular or a guest VLAN can win a wrong fallback, and publishing that centrally would
     * re-infect the household through the very mechanism D-242 documents.
     *
     * Fault injection: removing the `isLocalHost` gate reds `publishedCentrally`.
     */
    @Test
    fun `heals locally but does not publish when HA was reached remotely`() {
        val live = startOnMaPort()
        val liveUrl = "http://127.0.0.1:${live.port}"
        prefs.connection.haBaseUrl = "https://example.duckdns.org:8123"
        prefs.connection.maApiUrl = dead
        prefs.connection.maApiToken = "a-token-so-the-publish-is-otherwise-eligible"

        val outcome = MaUrlResolver.resolve(prefs, centralUrl = liveUrl)

        assertEquals(liveUrl, outcome.url)
        assertTrue("the device still fixes itself", outcome.healedLocally)
        assertFalse(
            "a device off the home network does not get a vote on the household value",
            outcome.publishedCentrally
        )
    }

    /**
     * Leg 5 — precedence and de-duplication are unchanged, asserted without any network.
     *
     * The order is the contract: central, stored, streams-derived, HA-derived. Changing it silently
     * would change which host a household converges on.
     */
    @Test
    fun `candidate order is central then stored then derived, de-duplicated`() {
        prefs.connection.haBaseUrl = "http://192.168.1.250:8123"
        prefs.connection.maApiUrl = "http://192.168.1.248:8095"
        prefs.connection.maServerUrl = "http://192.168.1.249:8097"

        val sources = MaUrlResolver.candidatesFor(prefs, "http://192.168.1.247:8095").map { it.source }
        assertEquals(listOf("central", "stored", "streams-derived", "ha-derived"), sources)

        val urls = MaUrlResolver.candidatesFor(prefs, "http://192.168.1.247:8095").map { it.url }
        assertEquals(
            listOf(
                "http://192.168.1.247:8095",
                "http://192.168.1.248:8095",
                "http://192.168.1.249:8095",
                "http://192.168.1.250:8095",
            ),
            urls
        )

        // The same host arriving twice must collapse, or a probe is wasted and the log doubles up.
        prefs.connection.maApiUrl = "http://192.168.1.250:8095"
        val deduped = MaUrlResolver.candidatesFor(prefs, "http://192.168.1.250:8095")
        assertEquals(1, deduped.count { it.url == "http://192.168.1.250:8095" })
    }
}
