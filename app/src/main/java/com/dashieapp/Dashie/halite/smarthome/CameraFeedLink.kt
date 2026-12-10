package com.dashieapp.Dashie.halite.smarthome

import com.dashieapp.Dashie.halite.smarthome.discovery.DiscoveredDevice
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder

/**
 * A found camera ↔ a Video Feed. Smart Home does NOT keep its own camera list: "Add camera" opens the existing Video
 * Feed editor pre-filled, and a camera counts as ADDED when a feed's stream URL points at its address. One camera
 * store, so the Cameras page and the Video Feeds page can never disagree (standing rule 1, the seam test).
 *
 * The login goes where Video Feeds already keeps it — inside the stream URL. That rule list IS uploaded (inside the
 * `home_assistant` device blob, and to HA's `/feeds`); [com.dashieapp.Dashie.halite.videofeed.StreamUrlSecrets]
 * strips the login from the cloud copy and keeps it on this tablet. Household sharing of it is the Smart Home
 * build plan P3/P4.
 */
object CameraFeedLink {

    /** Tapo: stream1 = full resolution, stream2 = the ~480p sub-stream the tablets are sized for (HC §11). */
    fun tapoRtspUrl(ip: String, username: String, password: String, stream: String = "stream2"): String =
        "rtsp://${enc(username)}:${enc(password)}@$ip:554/$stream"

    /** RTSP userinfo is percent-encoded; URLEncoder is form-encoding (space → '+'), so fix that one case. */
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** The camera addresses already set up as Video Feeds (RTSP sources only). */
    fun addedHosts(feedRules: List<JSONObject>): Set<String> = feedRules.mapNotNull { r ->
        val url = r.optString("streamSourceUrl").takeIf { it.startsWith("rtsp://") } ?: return@mapNotNull null
        runCatching { URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() }
    }.toSet()

    fun isAdded(d: DiscoveredDevice, feedRules: List<JSONObject>): Boolean = d.ip in addedHosts(feedRules)

    /** The feed rule that plays this camera, if any. */
    fun ruleFor(d: DiscoveredDevice, feedRules: List<JSONObject>): JSONObject? = feedRules.firstOrNull { r ->
        val url = r.optString("streamSourceUrl").takeIf { it.startsWith("rtsp://") } ?: return@firstOrNull false
        runCatching { URI(url).host }.getOrNull() == d.ip
    }

    /** [url] with its login replaced (host, port, stream kept): "Change login" on an added camera. */
    fun withLogin(url: String, username: String, password: String): String {
        val bare = com.dashieapp.Dashie.halite.videofeed.StreamUrlSecrets.strip(url)
        return "rtsp://${enc(username)}:${enc(password)}@" + bare.removePrefix("rtsp://")
    }
}
