package com.dashieapp.Dashie.halite.smarthome

import com.dashieapp.Dashie.halite.videofeed.DirectFeed
import com.dashieapp.Dashie.halite.videofeed.VideoFeedData
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket

/** Adding a camera with no HA (build plan P4a): the login check against a real socket, and direct playback. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraAddTest {

    /** Independent vector: Python hashlib, md5(md5(u:realm:p):nonce:md5(DESCRIBE:uri)). */
    @Test fun digest_matches_an_independent_implementation() {
        assertEquals("7ea46f09355c4b60a2569caca17c8666",
            RtspLoginCheck.digest("admin", "TP-Link IP-Camera", "secret", "DESCRIBE", "rtsp://192.168.86.245:554/stream2", "abc123"))
    }

    /** A camera that answers 401 + Digest, then 200 only for the right signed request. */
    private fun fakeCamera(password: String): Int {
        val server = ServerSocket(0)
        Thread {
            server.use { ss ->
                ss.accept().use { s ->
                    val r = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                    val out = s.getOutputStream()
                    fun request(): Map<String, String> = buildMap {
                        put("line", r.readLine() ?: "")
                        while (true) { val l = r.readLine() ?: break; if (l.isEmpty()) break; put(l.substringBefore(':').lowercase(), l.substringAfter(':').trim()) }
                    }
                    request()
                    out.write("RTSP/1.0 401 Unauthorized\r\nCSeq: 1\r\nWWW-Authenticate: Basic realm=\"cam\"\r\nWWW-Authenticate: Digest realm=\"TP-Link IP-Camera\", nonce=\"abc123\"\r\n\r\n".toByteArray())
                    val second = request()
                    val uri = second["line"]!!.split(' ')[1]
                    val want = RtspLoginCheck.digest("admin", "TP-Link IP-Camera", password, "DESCRIBE", uri, "abc123")
                    val ok = second["authorization"].orEmpty().startsWith("Digest") && "response=\"$want\"" in second["authorization"].orEmpty()
                    val body = "v=0\r\n"
                    out.write((if (ok) "RTSP/1.0 200 OK\r\nCSeq: 2\r\nContent-Length: ${body.length}\r\n\r\n$body" else "RTSP/1.0 401 Unauthorized\r\nCSeq: 2\r\n\r\n").toByteArray())
                    out.flush()
                }
            }
        }.start()
        return server.localPort
    }

    @Test fun right_login_is_ok_and_wrong_login_is_refused() {
        val ok = fakeCamera("s3cret!")
        assertEquals(RtspLoginCheck.Result.OK, RtspLoginCheck.check("rtsp://admin:s3cret%21@127.0.0.1:$ok/stream2"))
        val bad = fakeCamera("s3cret!")
        assertEquals(RtspLoginCheck.Result.WRONG_LOGIN, RtspLoginCheck.check("rtsp://admin:wrong@127.0.0.1:$bad/stream2"))
    }

    @Test fun nothing_listening_is_unreachable() {
        val port = ServerSocket(0).use { it.localPort }
        assertEquals(RtspLoginCheck.Result.UNREACHABLE, RtspLoginCheck.check("rtsp://a:b@127.0.0.1:$port/stream2", timeoutMs = 1000))
    }

    @Test fun no_ha_rtsp_feed_plays_straight_from_the_camera_and_other_feeds_do_not() {
        val url = "rtsp://u:p@192.168.86.245:554/stream2"
        val rtsp = VideoFeedData.fromJson(JSONObject().put("id", "r1").put("streamSourceType", "rtsp").put("streamSourceUrl", url))
        assertEquals(url, DirectFeed.of(rtsp) { u, _ -> u }!!.rtspUrl)
        val entity = VideoFeedData.fromJson(JSONObject().put("id", "r2").put("streamSourceType", "entity").put("cameraEntityId", "camera.front"))
        assertNull(DirectFeed.of(entity) { u, _ -> u })
    }

    @Test fun change_login_replaces_only_the_login() {
        assertEquals("rtsp://new%20user:p%40ss@192.168.86.245:554/stream1",
            CameraFeedLink.withLogin("rtsp://old:wrong@192.168.86.245:554/stream1", "new user", "p@ss"))
        val d = com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice(
            ip = "192.168.86.245", name = "C120", brand = "TP-Link Tapo", model = "C120",
            kind = com.dashieapp.Dashie.halite.smarthome.discovery.DeviceKind.CAMERA, haDomain = "camera",
            protocols = setOf("onvif"), access = com.dashieapp.Dashie.halite.smarthome.discovery.LocalAccess.LOCAL)
        val rules = listOf(JSONObject().put("id", "a").put("streamSourceUrl", "rtsp://x:y@192.168.86.50:554/stream2"),
            JSONObject().put("id", "b").put("streamSourceUrl", "rtsp://x:y@192.168.86.245:554/stream2"))
        assertEquals("b", CameraFeedLink.ruleFor(d, rules)!!.getString("id"))
    }

    /** The player's refusal arrives wrapped (ExoPlaybackException → RtspPlaybackException "DESCRIBE 401"). */
    @Test fun a_refused_login_is_told_apart_from_a_network_fault() {
        val refused = RuntimeException("Source error", java.io.IOException("x", RuntimeException("DESCRIBE 401")))
        assertEquals(true, com.dashieapp.Dashie.halite.videofeed.CameraLoginStatus.isRejectedError(refused))
        val offline = RuntimeException("Source error", java.net.NoRouteToHostException("Host unreachable"))
        assertEquals(false, com.dashieapp.Dashie.halite.videofeed.CameraLoginStatus.isRejectedError(offline))
    }

    @Test fun tapo_stream_choice_swaps_only_the_stream() {
        val url = "rtsp://u:p@192.168.86.245:554/stream2"
        assertEquals("stream2", DirectFeed.tapoStream(url))
        assertEquals("rtsp://u:p@192.168.86.245:554/stream1", DirectFeed.withTapoStream(url, DirectFeed.HIGH))
        assertNull(DirectFeed.tapoStream("rtsp://192.168.1.9:554/h264"))
        assertEquals("rtsp://192.168.1.9:554/h264", DirectFeed.withTapoStream("rtsp://192.168.1.9:554/h264", DirectFeed.HIGH))
    }
}
