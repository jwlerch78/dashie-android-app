package com.dashieapp.Dashie.halite.videofeed

import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.webview.delegates.JsBridgeHaDelegate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * HC P0 (Smart Home build plan 20260930): camera logins inside feed stream URLs never reach the cloud copy of the
 * `home_assistant` blob, and the scrubbed copy coming back never wipes the login the tablet holds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreamUrlSecretsTest {

    private val tapo = "rtsp://cam%40home:p%40ss@192.168.86.31:554/stream2"
    private val tapoBare = "rtsp://192.168.86.31:554/stream2"

    @Test fun strip_removes_userinfo_and_nothing_else() {
        assertEquals(tapoBare, StreamUrlSecrets.strip(tapo))
        assertEquals("rtsp://h:554/s", StreamUrlSecrets.strip("rtsp://u:raw@pass@h:554/s")) // raw @ in a password: whole login goes
        assertEquals("rtsp://h/s?x=a@b", StreamUrlSecrets.strip("rtsp://u:p@h/s?x=a@b"))    // an @ after the path is not a login
        assertEquals(tapoBare, StreamUrlSecrets.strip(tapoBare))
        assertEquals("camera.front", StreamUrlSecrets.strip("camera.front"))
        assertEquals("rtsp://***@192.168.86.31:554/stream2", StreamUrlSecrets.redact(tapo))
    }

    @Test fun scrubRules_strips_every_string_including_a_name_that_is_the_url_and_leaves_the_source_alone() {
        val rule = JSONObject().put("id", "r1").put("streamSourceType", "go2rtc").put("streamSourceUrl", tapo).put("name", tapo)
        val out = StreamUrlSecrets.scrubRules(listOf(rule)).getJSONObject(0)
        assertEquals(tapoBare, out.getString("streamSourceUrl"))
        assertEquals(tapoBare, out.getString("name"))
        assertEquals(tapo, rule.getString("streamSourceUrl")) // the tablet's own rule is not mutated
    }

    @Test fun keepLocalSecrets_restores_the_login_only_when_the_address_is_unchanged() {
        val local = listOf(JSONObject().put("id", "r1").put("streamSourceUrl", tapo))
        val same = JSONArray().put(JSONObject().put("id", "r1").put("streamSourceUrl", tapoBare))
        assertEquals(tapo, StreamUrlSecrets.keepLocalSecrets(same, local).getJSONObject(0).getString("streamSourceUrl"))

        val moved = JSONArray().put(JSONObject().put("id", "r1").put("streamSourceUrl", "rtsp://192.168.86.99:554/stream2"))
        assertEquals("rtsp://192.168.86.99:554/stream2",
            StreamUrlSecrets.keepLocalSecrets(moved, local).getJSONObject(0).getString("streamSourceUrl"))

        val other = JSONArray().put(JSONObject().put("id", "r2").put("streamSourceUrl", tapoBare))
        assertEquals(tapoBare, StreamUrlSecrets.keepLocalSecrets(other, local).getJSONObject(0).getString("streamSourceUrl"))
    }

    /** The real seam: what JS uploads is getHomeAssistantSettings(); what a restore applies is setHomeAssistantSettings(). */
    @Test fun ha_blob_round_trip_uploads_no_login_and_keeps_the_local_one() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = HalitePreferences(ctx)
        val rule = JSONObject().put("id", "r1").put("name", "Front").put("streamSourceType", "rtsp").put("streamSourceUrl", tapo)
        prefs.videoFeed.configJson = JSONObject().put("enabled", true).put("rules", JSONArray().put(rule)).toString()
        val delegate = JsBridgeHaDelegate(ctx, WebView(ctx)) { prefs }

        val uploaded = delegate.getHomeAssistantSettings()
        assertTrue("positive control: the rule is in the blob", uploaded.contains("192.168.86.31"))
        assertFalse("no login in the cloud copy: $uploaded", Regex("rtsp:\\\\?/\\\\?/[^/\"]*@").containsMatchIn(uploaded))

        delegate.setHomeAssistantSettings(uploaded)
        assertEquals(tapo, prefs.videoFeed.getRules().single().getString("streamSourceUrl"))
    }
}
