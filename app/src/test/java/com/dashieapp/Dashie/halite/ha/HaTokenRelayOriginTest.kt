package com.dashieapp.Dashie.halite.ha

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.DeviceMetricsInterface
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Contract row "HA TOKEN RELAY": a relayed hassTokens blob is stored only when its hassUrl is native's own HA box.
 * Samsung vc384 (VH): native on a test VM, the web panel on the household box; the relay overwrote native's tokens and
 * the live-token mint sent the household token to the VM (`Live token HTTP 401`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaTokenRelayOriginTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = ctx.getSharedPreferences("dashie_lite_prefs", Context.MODE_PRIVATE)

    @Before fun clean() { prefs.edit().clear().commit(); ShadowLog.clear() }

    private fun relay(hassUrl: String?, token: String) {
        val o = JSONObject().put("access_token", token).put("refresh_token", "r-$token").put("expires", 4_000_000_000_000L)
        if (hassUrl != null) o.put("hassUrl", hassUrl)
        DeviceMetricsInterface(ctx, WebView(ctx)).syncHaTokens(o.toString())
    }

    private fun stored() = prefs.getString("ha_access_token", null)
    private fun drops() = ShadowLog.getLogs().filter { it.msg.startsWith("DROP: ha-tokens") }.map { it.msg }

    @Test fun another_box_is_refused_and_native_tokens_survive() {
        ConnectionPreferences(ctx).haBaseUrl = "http://10.0.0.9:8123"   // native: the VM
        prefs.edit().putString("ha_access_token", "vm-token").commit()
        relay("http://10.0.0.5:8123", "household-token")                 // panel: the household box
        assertEquals("vm-token", stored())
        assertTrue(drops().toString(), drops().any { it.startsWith("DROP: ha-tokens-origin-mismatch") })
    }

    @Test fun control_the_same_box_is_stored() {
        ConnectionPreferences(ctx).haBaseUrl = "http://10.0.0.5:8123"
        relay("http://10.0.0.5:8123/", "household-token")
        assertEquals("household-token", stored())
        assertTrue(drops().isEmpty())
    }

    @Test fun port_80_spelled_either_way_is_the_same_box() {
        ConnectionPreferences(ctx).haBaseUrl = "http://10.0.0.5"
        relay("http://10.0.0.5:80", "t80")
        assertEquals("t80", stored())
    }

    @Test fun no_hassUrl_is_refused_when_native_has_a_box() {
        ConnectionPreferences(ctx).haBaseUrl = "http://10.0.0.5:8123"
        relay(null, "anon")
        assertNull(stored())
        assertTrue(drops().any { it.startsWith("DROP: ha-tokens-no-origin") })
    }

    @Test fun no_native_box_yet_stores() {
        relay("http://10.0.0.5:8123", "first")
        assertEquals("first", stored())
    }

    @Test fun origin_normalises() {
        assertEquals("http://ha.local", HaTokenOrigin.origin("HTTP://HA.local:80/lovelace?x"))
        assertEquals("https://ha.example", HaTokenOrigin.origin("https://ha.example:443"))
        assertEquals("http://ha.local:8123", HaTokenOrigin.origin("http://ha.local:8123/"))
        assertNull(HaTokenOrigin.origin("not a url"))
    }
}
