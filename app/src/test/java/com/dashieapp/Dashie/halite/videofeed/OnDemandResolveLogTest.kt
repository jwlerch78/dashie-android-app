package com.dashieapp.Dashie.halite.videofeed

import android.util.Log
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * D-471: HA's on-demand resolve answer carries the camera's RTSP URL, login included, and two log lines printed it raw.
 * Floor: this proves the two helpers redact; that the resolve path CALLS them is by read (VideoFeedOverlayManager).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnDemandResolveLogTest {
    private val pass = "Pz7@k:w/9%q"
    private val url = "rtsp://viewer:Pz7%40k%3Aw%2F9%25q@192.168.86.31:554/stream1"
    private val host = "@192.168.86.31:554/stream1"

    @Before fun clean() = ShadowLog.clear()

    private fun logged() = ShadowLog.getLogs().joinToString("\n") { it.msg }

    @Test fun the_resolved_line_keeps_the_camera_and_drops_the_login() {
        VideoFeedOverlayManager.logResolved("camera.front", url)
        assertTrue(logged().contains("camera.front") && logged().contains(host))
        assertFalse("a camera password reached the log", LogSecretScan.found(pass) || logged().contains("viewer:"))
    }

    @Test fun the_body_line_drops_the_login_plain_and_json_escaped() {
        VideoFeedOverlayManager.logResolveBody("""{"rtsp_url": "$url", "entity_id": "camera.front"}""")
        VideoFeedOverlayManager.logResolveBody("""{"rtsp_url":"${url.replace("/", "\\/")}"}""")
        assertTrue(logged().contains("camera.front"))
        assertFalse("a camera password reached the log", LogSecretScan.found(pass) || logged().contains("viewer:"))
    }

    /** CONTROL: the same scan FINDS the password when the URL is logged as the old line did. */
    @Test fun control_the_scan_finds_an_unredacted_url() {
        Log.i("VideoFeedOverlayMgr", "On-demand RTSP resolved: camera.front → $url")
        assertTrue(LogSecretScan.found(pass))
    }
}
