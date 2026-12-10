package com.dashieapp.Dashie.webview.delegates

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * JS gets the feed rules WITHOUT logins, and a save of that scrubbed blob keeps the tablet's logins (HC 10-15, O approved
 * as ONE change). The middle leg is the whole mechanism: without it the first JS save wipes every camera login.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JsBridgeCameraDelegateLoginTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val prefs = HalitePreferences(ctx)
    private val d = JsBridgeCameraDelegate(ctx, WebView(ctx)) { prefs }
    private val tapo = "rtsp://cam:s3cret@192.168.86.245:554/stream1"

    @Before fun seed() {
        prefs.videoFeed.configJson = JSONObject().put("enabled", true).put("rules", JSONArray().put(
            JSONObject().put("id", "garage").put("name", "Garage").put("streamSourceType", "rtsp").put("streamSourceUrl", tapo))).toString()
    }
    private fun storedUrl() = prefs.videoFeed.getRules().single().getString("streamSourceUrl")

    @Test fun js_reads_the_rules_without_the_login() {
        val out = d.getVideoFeedSettings()
        assertFalse(out.contains("s3cret") || out.contains("cam:"))
        assertEquals("control: the rest of the URL is there", "rtsp://192.168.86.245:554/stream1",
            JSONObject(out).getJSONArray("rules").getJSONObject(0).getString("streamSourceUrl"))
    }

    // Mutation: drop keepLocalSecrets from saveVideoFeedConfig ⇒ red (the data-loss bug O named).
    @Test fun saving_the_scrubbed_blob_back_keeps_the_stored_login() {
        val fromJs = JSONObject(d.getVideoFeedSettings()).put("enabled", false)   // a real edit of another field
        d.saveVideoFeedConfig(fromJs.toString())
        assertEquals(tapo, storedUrl())
        assertFalse("control: the edit itself was saved", JSONObject(prefs.videoFeed.configJson).getBoolean("enabled"))
    }

    @Test fun saving_a_new_login_replaces_the_stored_one() {
        val fromJs = JSONObject(d.getVideoFeedSettings())
        fromJs.getJSONArray("rules").getJSONObject(0).put("streamSourceUrl", "rtsp://cam:NEWpass@192.168.86.245:554/stream1")
        d.saveVideoFeedConfig(fromJs.toString())
        assertEquals("rtsp://cam:NEWpass@192.168.86.245:554/stream1", storedUrl())
    }
}
