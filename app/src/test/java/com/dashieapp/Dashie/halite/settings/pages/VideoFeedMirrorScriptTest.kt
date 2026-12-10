package com.dashieapp.Dashie.halite.settings.pages

import com.dashieapp.Dashie.halite.videofeed.StreamUrlSecrets
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-322 (HC 10-18): the Kotlin writer of the `dashie-video-feeds-config` localStorage mirror put camera logins in
 * cleartext on the dashboard origin. The script it evaluates must carry the rule but never its login.
 * Mutant: build the script from the raw configJson again ⇒ red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoFeedMirrorScriptTest {
    private val rule = JSONObject().put("id", "front").put("name", "Front door").put("streamSourceType", "rtsp")
        .put("streamSourceUrl", "rtsp://admin:s3cret%40pw@192.168.86.31:554/stream2")
    private val config = JSONObject().put("enabled", true).put("rules", org.json.JSONArray().put(rule)).toString()

    @Test fun the_mirror_script_carries_the_feed_but_never_its_login() {
        val js = videoFeedMirrorScript(config, listOf(rule))
        assertNotNull(js)
        assertFalse("login reached the page: $js", js!!.contains("s3cret"))
        assertFalse(js.contains("admin:"))
        // Control: the script is not vacuous - the rule, its host and the enabled flag all survive.
        assertTrue(js.contains("192.168.86.31:554"))
        assertTrue(js.contains("Front door"))
        assertTrue(js.contains("\"enabled\":true"))
        assertTrue(js.startsWith("localStorage.setItem('dashie-video-feeds-config', '"))
    }

    // The bridge read and the mirror share one builder (seam rule ①), so they cannot drift apart.
    @Test fun the_shared_builder_strips_logins_and_keeps_the_rest() {
        val out = JSONObject(StreamUrlSecrets.scrubConfig(config, listOf(rule)))
        assertEquals(true, out.getBoolean("enabled"))
        assertEquals("rtsp://192.168.86.31:554/stream2", out.getJSONArray("rules").getJSONObject(0).getString("streamSourceUrl"))
    }

    @Test fun an_unparseable_config_writes_nothing() = assertNull(videoFeedMirrorScript("{not json", listOf(rule)))
}
