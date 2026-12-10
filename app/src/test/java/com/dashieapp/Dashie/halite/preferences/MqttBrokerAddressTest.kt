package com.dashieapp.Dashie.halite.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Row 178, 2026-09-06 — a Reddit user reports the MQTT broker-host field working only as
 * `mqtt://<ip>`; John: *"Can we make it work without that?"*
 *
 * ## The report and the code disagree, and this fixes it either way
 *
 * `DashieMqttService` composes the URI itself — `"$scheme://${brokerHost}:${brokerPort}"` with
 * `tcp`/`ssl` from the TLS toggle (DashieMqttService.kt:103-104) — so a bare IP is the DESIGNED
 * form and a typed scheme should yield `tcp://mqtt://192.168.1.5:1883`, which is not a URI. The
 * report says the opposite happened. Only a device can settle which of us is describing that
 * user's box (deferred: no device claim this session), and settling it is not required to fix
 * the product: **both forms are made to work**, so neither answer leaves a user stuck.
 *
 * The whole point is that a URL-shaped address is not a user error. It is the string already
 * sitting in their HA config, their broker's docs and their clipboard.
 *
 * ## Where the legs are aimed
 *
 * The last leg is the one that matters and the rest support it: it asserts on the URI
 * `DashieMqttService` will actually build, because "the parser returns a clean host" is a
 * component-level green and the user's complaint is about connecting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MqttBrokerAddressTest {

    private lateinit var mqtt: MqttPreferences

    @Before fun setup() {
        mqtt = MqttPreferences(RuntimeEnvironment.getApplication())
    }

    // ── the parser ──────────────────────────────────────────────────────────────

    @Test fun `a bare IP is left completely alone — the designed form must not regress`() {
        val a = MqttPreferences.parseBrokerAddress("192.168.1.100")
        assertEquals("192.168.1.100", a.host)
        assertNull("no port was typed, so brokerPort is not this field's business", a.port)
        assertNull("no scheme was typed, so the user's TLS toggle stands", a.tls)
    }

    @Test fun `the form the user reported — mqtt scheme on a bare IP`() {
        val a = MqttPreferences.parseBrokerAddress("mqtt://192.168.1.5")
        assertEquals("192.168.1.5", a.host)
        assertEquals("mqtt:// means plaintext", false, a.tls)
        assertNull(a.port)
    }

    @Test fun `a secure scheme with a port settles both`() {
        val a = MqttPreferences.parseBrokerAddress("mqtts://broker.example.com:8883")
        assertEquals("broker.example.com", a.host)
        assertEquals(8883, a.port)
        assertEquals(true, a.tls)
    }

    @Test fun `a trailing slash and a path are not part of a host`() {
        assertEquals("broker.lan", MqttPreferences.parseBrokerAddress("ssl://broker.lan/").host)
        assertEquals("broker.lan", MqttPreferences.parseBrokerAddress("tcp://broker.lan/mqtt").host)
    }

    /**
     * ⚠️ **Measured, not assumed: this leg cannot be reddened by removing EITHER guard alone.**
     * `parseBrokerAddress` has two that both cover `[fd00::1]` — the bracket comparison
     * (`lastColon > closingBracket`) and the numeric/range check on the tail (`1]` is not a
     * number) — and either one on its own is sufficient. Removing the bracket guard left every
     * leg green (rule-9 addendum, the behaviour-equivalent kind); removing the numeric check
     * reddened only the unparseable-tail leg below. Removing BOTH reddens this one, host
     * corrupted to `[fd00:`. So the honest claim is: this leg pins the OUTCOME, and the
     * redundancy is deliberate belt-and-braces rather than something a single injection proves.
     */
    @Test fun `an IPv6 literal keeps its colons`() {
        assertEquals("[fd00::1]", MqttPreferences.parseBrokerAddress("[fd00::1]").host)
        assertNull("the colons are inside the brackets — none of them is a port separator",
            MqttPreferences.parseBrokerAddress("[fd00::1]").port)

        val withPort = MqttPreferences.parseBrokerAddress("mqtts://[fd00::1]:8883")
        assertEquals("[fd00::1]", withPort.host)
        assertEquals(8883, withPort.port)
    }

    @Test fun `an unparseable tail is kept, never silently dropped`() {
        // Losing part of a host the user typed is the one outcome worse than not parsing it —
        // they would see a field that quietly disagrees with what they entered.
        assertEquals("broker.lan:notaport",
            MqttPreferences.parseBrokerAddress("broker.lan:notaport").host)
        assertEquals("out of range, so not a port", "broker.lan:99999",
            MqttPreferences.parseBrokerAddress("broker.lan:99999").host)
    }

    @Test fun `an unknown scheme is stripped but says nothing about TLS`() {
        val a = MqttPreferences.parseBrokerAddress("xyz://broker.lan")
        assertEquals("a scheme in a HOST field is wrong however you read it", "broker.lan", a.host)
        assertNull("but we know nothing about its transport, so leave the toggle alone", a.tls)
    }

    // ── the setter, which is where every writer meets the parser ────────────────

    @Test fun `the setter moves an embedded port and flips TLS`() {
        mqtt.brokerPort = 1883
        mqtt.useTls = false

        mqtt.brokerHost = "mqtts://broker.example.com:8883"

        assertEquals("broker.example.com", mqtt.brokerHost)
        assertEquals(8883, mqtt.brokerPort)
        assertTrue(mqtt.useTls)
    }

    @Test fun `a bare host does not disturb port or TLS`() {
        mqtt.brokerPort = 8883
        mqtt.useTls = true

        mqtt.brokerHost = "  192.168.1.100  "

        assertEquals("still trimmed, as it always was", "192.168.1.100", mqtt.brokerHost)
        assertEquals("a host edit must not silently retune the port", 8883, mqtt.brokerPort)
        assertTrue("nor the transport the user chose", mqtt.useTls)
    }

    // ── the outcome: the URI DashieMqttService will actually build ──────────────

    @Test fun `both forms produce the same broker URI — the user's actual complaint`() {
        fun uriAfterTyping(typed: String): String {
            mqtt.brokerPort = MqttPreferences.DEFAULT_PORT
            mqtt.useTls = false
            mqtt.brokerHost = typed
            // Exactly DashieMqttService.kt:103-104.
            val scheme = if (mqtt.useTls) "ssl" else "tcp"
            return "$scheme://${mqtt.brokerHost}:${mqtt.brokerPort}"
        }

        assertEquals("tcp://192.168.1.5:1883", uriAfterTyping("192.168.1.5"))
        assertEquals(
            "the reported form must land on the identical URI — before this change it composed " +
                "tcp://mqtt://192.168.1.5:1883, which is not an address at all",
            "tcp://192.168.1.5:1883",
            uriAfterTyping("mqtt://192.168.1.5")
        )
        assertEquals("ssl://192.168.1.5:8883", uriAfterTyping("mqtts://192.168.1.5:8883"))
    }
}
