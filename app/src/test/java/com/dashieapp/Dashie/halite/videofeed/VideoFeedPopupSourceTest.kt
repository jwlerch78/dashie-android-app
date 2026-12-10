package com.dashieapp.Dashie.halite.videofeed

import com.dashieapp.Dashie.edition.ApiPaths
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A1 (John 10-18, "video feeds that are set up to play without HA to show in the normal dashboard interface"): the
 * pop-up card's picture source. Mutant: drop the no-HA branch ⇒ the first leg reds with "Cannot show feed".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoFeedPopupSourceTest {
    private val none: (String, String) -> String = { u, _ -> u }
    private fun feed(type: String, url: String = "", entity: String = "") = VideoFeedData.fromJson(JSONObject()
        .put("id", "front").put("name", "Front").put("streamSourceType", type).put("streamSourceUrl", url)
        .put("cameraEntityId", entity).put("fps", 10).put("quality", 8).put("resolution", 480).put("store", "home"))

    private val tapo = "rtsp://admin:pw@192.168.86.31:554/stream2"

    @Test fun with_no_ha_a_home_rtsp_feed_plays_straight_from_the_camera() {
        val s = VideoFeedPopupSource.of(feed("rtsp", tapo), noHa = true, haBaseUrl = "", haToken = "", none)
        assertNotNull("no-HA rtsp feed refused", s)
        assertTrue(s!!.direct)
        assertEquals(tapo, s.data.rtspUrl)
        assertEquals("no HA stream URL is built", "", s.streamUrl)
        assertEquals("", s.snapshotUrl)
    }

    // Control: a feed that can only play through HA is still refused with no HA (DirectFeed.orDrop's DROP).
    @Test fun with_no_ha_an_entity_feed_is_dropped_not_blank() =
        assertNull(VideoFeedPopupSource.of(feed("entity", entity = "camera.porch"), noHa = true, haBaseUrl = "", haToken = "", none))

    @Test fun with_ha_configured_but_no_token_nothing_is_shown() =
        assertNull(VideoFeedPopupSource.of(feed("rtsp", tapo, "camera.front"), noHa = false, haBaseUrl = "http://ha:8123", haToken = "", none))

    // The HA path moved out of the manager verbatim: these pin the URLs it built before.
    @Test fun with_ha_the_mjpeg_and_snapshot_urls_are_unchanged() {
        val b = "http://ha:8123"
        val rtsp = VideoFeedPopupSource.of(feed("rtsp", tapo, "camera.front"), false, "$b/", "tok", none)!!
        assertEquals(false, rtsp.direct)
        assertEquals("$b${ApiPaths.HA}/stream/mjpeg/camera.front?fps=10&quality=8&width=480&source=" +
            java.net.URLEncoder.encode(tapo, "UTF-8"), rtsp.streamUrl)
        assertEquals("$b${ApiPaths.HA}/stream/snapshot/camera.front", rtsp.snapshotUrl)
        assertEquals("", rtsp.data.rtspUrl)
        val go = VideoFeedPopupSource.of(feed("go2rtc", "front_cam"), false, b, "tok", none)!!
        assertEquals("$b/api/go2rtc/stream.mjpeg?src=front_cam", go.streamUrl)
        assertEquals("", go.snapshotUrl)
        val ent = VideoFeedPopupSource.of(feed("entity", entity = "camera.porch"), false, b, "tok", none)!!
        assertEquals("$b${ApiPaths.HA}/stream/mjpeg/camera.porch?fps=10&quality=8&width=480", ent.streamUrl)
    }
}
