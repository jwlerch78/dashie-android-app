package com.dashieapp.Dashie.halite.hadiscovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HaDiscovery
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Fresh HA OS installs default to port 80 since 2026.8 (home-assistant.io/integrations/http), and while
 * onboarding is unfinished :8123 redirects to :80 (core PR #174278). The probe must not follow that
 * redirect: it would record the box at :8123, which stops answering once onboarding ends.
 * A port-80 instance is spelled "http://ip", the origin every other layer uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaDiscoveryPortTest {
    private lateinit var server: MockWebServer
    private val manifest = """{"name":"Home Assistant","short_name":"Assistant"}"""

    @Before fun up() { server = MockWebServer().apply { start() }; ShadowLog.clear() }
    @After fun down() { server.shutdown() }

    private fun discovery() = HaDiscovery(ApplicationProvider.getApplicationContext<Context>())

    @Test fun a_manifest_answer_is_home_assistant() {
        server.enqueue(MockResponse().setBody(manifest))
        assertTrue(discovery().isHomeAssistant("127.0.0.1", server.port))
    }

    @Test fun an_onboarding_redirect_is_not_followed_and_is_logged() {
        // The redirect target serves the manifest: a probe that followed it would say true.
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/manifest.json").toString()))
        server.enqueue(MockResponse().setBody(manifest))
        assertFalse(discovery().isHomeAssistant("127.0.0.1", server.port))
        assertEquals(1, server.requestCount)
        assertTrue(ShadowLog.getLogsForTag("HaDiscovery").any { it.msg.startsWith("HA_PROBE_REDIRECT") })
    }

    @Test fun a_non_ha_manifest_is_not_home_assistant() {
        server.enqueue(MockResponse().setBody("""{"name":"Printer"}"""))
        assertFalse(discovery().isHomeAssistant("127.0.0.1", server.port))
    }

    @Test fun port_80_is_spelled_without_a_port_and_others_keep_theirs() {
        assertEquals("http://10.0.0.5", HaDiscovery.DiscoveredInstance(ip = "10.0.0.5", port = 80).url)
        assertEquals("http://10.0.0.5:8123", HaDiscovery.DiscoveredInstance(ip = "10.0.0.5", port = 8123).url)
        assertEquals("http://10.0.0.5:8123", HaDiscovery.DiscoveredInstance(ip = "10.0.0.5").url)
    }
}
