package com.dashieapp.Dashie.halite.bluetooth

import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.preferences.BluetoothHaPreferences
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * The "no local address reaches HA" branch (O, 10-04: an error path with zero executions is where the next crash lives).
 * One origin, always refusing: after a full round it is UNREACHABLE and backs off (no POSTs at all while backed off);
 * once the backoff expires and HA answers, it recovers and the flag clears. Positive control: the POST count rises
 * before backoff, so "no POSTs while backed off" is a real absence.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaBleStreamUnreachableTest {

    private val server = MockWebServer()
    private lateinit var prefs: BluetoothHaPreferences
    private lateinit var stream: HaBleStream

    private val advert = Advert("49:24:03:27:01:C7", -61, "tps", emptyList(), emptyMap(),
        mapOf(10241 to byteArrayOf(1)), null, elapsedRealtimeMs = 0)

    @Before fun setUp() {
        server.start()
        prefs = BluetoothHaPreferences(ApplicationProvider.getApplicationContext())
        prefs.setWebhook("a".repeat(64), server.url("/api/webhook/" + "a".repeat(64)).toString())
        HaBleScannerService.Stats.unreachable = false
        stream = HaBleStream(prefs, { true }, {})
    }

    @After fun tearDown() { server.shutdown(); HaBleScannerService.Stats.unreachable = false }

    private fun batch() { stream.offer(advert.copy(rssi = advert.rssi - server.requestCount)); stream.flush(enabled = true) }

    @Test fun refused_everywhere_goes_unreachable_backs_off_then_recovers() {
        repeat(6) { server.enqueue(MockResponse().setResponseCode(500)) }
        repeat(6) { batch() }
        assertEquals("every failing batch was actually POSTed", 6, server.requestCount)
        assertTrue("a full round of failures on the only origin is UNREACHABLE", HaBleScannerService.Stats.unreachable)

        repeat(5) { batch() }
        assertEquals("backed off: no POSTs at all", 6, server.requestCount)

        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok","accepted":1}"""))
        batch()
        assertEquals("backoff expired: it tries again", 7, server.requestCount)
        assertFalse("a success clears UNREACHABLE", HaBleScannerService.Stats.unreachable)
    }
}
