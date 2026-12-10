package com.dashieapp.Dashie.halite.mqtt

import com.dashieapp.Dashie.halite.preferences.MqttPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Row 192, 2026-09-06 — bjamm, on the MQTT connection failing: *"can't verify since it doesn't
 * display any details."* He was right, and it was one line in the wrong place.
 *
 * ## The defect
 *
 * `DashieMqttService`'s client-construction `catch` called `setState(ConnectionState.ERROR)`
 * **before** `lastError = e.message`. `setState` READS `lastError` — twice: once through
 * `isAuthError(lastError)` to choose `STATUS_AUTH_ERROR` vs `STATUS_ERROR`, and again to publish
 * `prefs.lastError`. Both reads therefore saw a stale `null`, so the Settings screen rendered
 * `friendlyError("")` = a bare "Connection failed" with the cause discarded. The sibling
 * `onFailure` path always had the order right; only this one did not.
 *
 * ## What is asserted, and where
 *
 * On **`prefs.lastError`** — the value Settings actually renders — not on the logcat line. The
 * user's complaint is that the SCREEN says nothing; a log statement would satisfy a reviewer and
 * not the user. This is the same seam discipline as issue #5: assert where the lie was told.
 *
 * ⚠️ **The injection O originally routed for this no longer reproduces, and that is worth knowing
 * rather than discovering mid-run.** The proposal was to type `mqtt://` into the broker field.
 * Row 178's normaliser (`MqttPreferences.parseBrokerAddress`, landed the SAME DAY) now **strips a
 * leading scheme**, so `mqtt://host` is stored as a clean `host` and produces a perfectly valid
 * URI. The routed repro was overtaken by our own fix. This uses a host containing a SPACE, which
 * the normaliser does not remove and which `MqttAsyncClient`'s constructor rejects.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MqttErrorCausePublishedTest {

    private lateinit var prefs: MqttPreferences
    private lateinit var service: DashieMqttService

    @Before fun setup() {
        val context = RuntimeEnvironment.getApplication()
        prefs = MqttPreferences(context)
        // 🔴 `enabled` is NOT optional and its absence is why the first version of this fixture
        // did nothing: `connectInternal` opens with
        // `if (!prefs.enabled || !prefs.hasConnectionConfig) return`, so without it `connect()`
        // returned before reaching the code under test and the legs below measured an app that
        // never tried. Same class as round 183's fixture — a green (or a red) from a fixture that
        // does not reproduce the shape is not a fact about the product.
        prefs.enabled = true
        // A host the row-178 normaliser leaves alone and the Paho constructor refuses.
        // (`hasConnectionConfig` is satisfied by a non-empty host.)
        prefs.brokerHost = "not a valid host"
        prefs.brokerPort = 1883
        service = DashieMqttService(context, prefs)
    }

    /**
     * `connect()` hops to a single-thread executor, so the assertions wait for it to land.
     *
     * 🔴 Returns **null** on timeout, and that is a correction to my own first version, which
     * returned the string `"<<no ERROR state reached…>>"`. That sentinel is non-empty, so the
     * `assertNotEquals("", …)` leg below **passed when nothing had happened at all** — a leg that
     * could not fail for the reason it exists, sitting right beside one that could. The run that
     * exposed it reported 739/1: one honest red and one vacuous green, and only the red was
     * visible in the count. A timeout must be indistinguishable from nothing, never from success.
     */
    private fun awaitError(timeoutMs: Long = 5_000): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val status = prefs.lastStatus
            if (status == MqttPreferences.STATUS_ERROR || status == MqttPreferences.STATUS_AUTH_ERROR) {
                return prefs.lastError
            }
            Thread.sleep(25)
        }
        return null
    }

    @Test fun `a failed connection publishes the CAUSE, not an empty string`() {
        service.connect()
        val published = awaitError()

        // The fixture-integrity check comes FIRST, because everything after it is meaningless if
        // the connect never ran. This is the assertion my first version was missing.
        assertNotNull(
            "the fixture never reached an ERROR state — the connect did not run, so nothing " +
                "below is a fact about row 192 (check prefs.enabled / hasConnectionConfig)",
            published
        )
        assertNotEquals(
            "THE DEFECT (row 192). The connection failed and Settings was handed an EMPTY cause, " +
                "so it renders friendlyError(\"\") = a bare \"Connection failed\" — which is " +
                "exactly bjamm's \"it doesn't display any details\".",
            "", published
        )
        assertTrue(
            "the published cause must be the real one, not a placeholder — got: $published",
            !published.isNullOrBlank()
        )
    }

    @Test fun `the failure is classified as an error state at all`() {
        // Supporting leg: if the state never reaches ERROR the assertion above would be vacuous
        // for the wrong reason, and a green would mean "nothing happened" rather than "it worked".
        service.connect()
        awaitError()

        assertEquals("the failed connect must publish an ERROR status",
            MqttPreferences.STATUS_ERROR, prefs.lastStatus)
    }
}
