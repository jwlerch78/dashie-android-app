package com.dashieapp.Dashie.halite.preferences

import androidx.test.core.app.ApplicationProvider
import com.dashieapp.Dashie.halite.videofeed.DirectFeed
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A2 (HC 10-18, O approved): the sidebar camera button shows only when it has something to open. Mutant: hasShowableFeeds
 * returns `enabled` alone (the old button rule) ⇒ the HA-side-only leg reds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoFeedShowableTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val prefs = VideoFeedPreferences(ctx)
    private val rtsp = JSONObject().put("id", "front").put("name", "Front").put("streamSourceType", "rtsp")
        .put("streamSourceUrl", "rtsp://192.168.86.31:554/stream2").put("enabled", true)

    @Test fun the_fixture_tablet_has_no_ha() = assertTrue("precondition: test runs as a no-HA tablet", DirectFeed.noHa(ctx))

    @Test fun cameras_on_with_no_feeds_shows_no_button() {
        prefs.configJson = """{"enabled":true,"rules":[]}"""
        assertFalse(prefs.hasShowableFeeds())
    }

    // John's case: a no-HA tablet whose only feed lives on the HA side (no store:"home") has nothing it can open.
    @Test fun cameras_on_with_only_an_ha_side_feed_on_a_no_ha_tablet_shows_no_button() {
        prefs.configJson = JSONObject().put("enabled", true).put("rules", org.json.JSONArray().put(rtsp)).toString()
        assertTrue("control: switch is on", prefs.enabled)
        assertFalse(prefs.hasShowableFeeds())
    }

    // Control: the same feed saved on this tablet is a Smart Home feed (store:"home") and the button shows.
    @Test fun a_feed_saved_on_this_no_ha_tablet_shows_the_button() {
        prefs.configJson = """{"enabled":true,"rules":[]}"""
        prefs.saveRule(JSONObject(rtsp.toString()))
        assertTrue(prefs.hasShowableFeeds())
        prefs.enabled = false
        assertFalse("cameras off hides it", prefs.hasShowableFeeds())
    }
}
