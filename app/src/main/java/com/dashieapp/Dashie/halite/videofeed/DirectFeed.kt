package com.dashieapp.Dashie.halite.videofeed

/**
 * Playing a feed on a tablet with NO Home Assistant (Smart Home build plan P4a).
 *
 * With HA, every feed is drawn from HA: an MJPEG re-encode at the rule's fps/resolution/quality, and ExoPlayer
 * RTSP only for URLs HA resolves. Without HA none of that exists, so an RTSP feed plays straight from the camera
 * through the card's existing ExoPlayer path (`VideoFeedData.rtspUrl` → RenderMode.RTSP), and the camera decides
 * the picture (Tapo `stream1` full, `stream2` sub-stream). Anything that needs HA (entity and go2rtc feeds,
 * snapshots, triggers, the availability scan) is not offered.
 */
object DirectFeed {

    fun playable(data: VideoFeedData): Boolean =
        data.streamSourceType == "rtsp" && data.streamSourceUrl.startsWith("rtsp://", ignoreCase = true)

    /**
     * [data] set up for ExoPlayer straight from the camera, or null when it can only play through HA. [login] fills a
     * stored camera login into a URL that has none ([storedLogin]): a login entered on a phone reaches this tablet's
     * CredentialStore, never the rule's URL (the server strips it), so without this the tablet's own screen could not
     * play it (camera plan B1, HC 10-24). No default on purpose: a caller that forgot it would silently play without.
     */
    fun of(data: VideoFeedData, login: (url: String, ruleId: String) -> String): VideoFeedData? =
        if (playable(data)) data.copy(rtspUrl = login(data.streamSourceUrl, data.ruleId)) else null

    /**
     * The real [of] login: this tablet's own stored `cam:<rule id>`. A tablet with no stored login creates no device key.
     * Every no-HA show path passes this, so it is also where an open camera asks a sibling for a login it lacks (John
     * 10-24: "It should ask when the camera interface opens too"). That pull does not rescue THIS open: the next one plays.
     */
    fun storedLogin(context: android.content.Context): (String, String) -> String {
        val store = com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore(context)
        return { url, ruleId ->
            com.dashieapp.Dashie.halite.smarthome.share.LoginShareListener.cameraOpened(context, url, ruleId)
            com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder.withStoredLogin(url, ruleId, store)
        }
    }

    /** This tablet has no Home Assistant, so feeds play only straight from the camera. */
    fun noHa(context: android.content.Context): Boolean =
        !com.dashieapp.Dashie.halite.preferences.HaConfigured.of(com.dashieapp.Dashie.halite.preferences.ConnectionPreferences(context))

    /** [of], or null after a loud drop (standing rule 2) naming the entry point [where]. */
    fun orDrop(data: VideoFeedData, where: String, login: (String, String) -> String): VideoFeedData? = of(data, login) ?: null.also {
        android.util.Log.w("VideoFeedOverlayMgr", "DROP: $where: feed ${data.ruleId} (${data.streamSourceType}) needs Home Assistant to play; this tablet has none")
    }

    // ── Tapo stream choice (replaces fps/resolution/quality on a no-HA tablet) ──

    const val STANDARD = "stream2"
    const val HIGH = "stream1"

    /** "stream1"/"stream2" when the URL ends in one (a Tapo camera), else null: no choice to offer. */
    fun tapoStream(url: String): String? =
        url.substringBefore('?').substringAfterLast('/').takeIf { it == STANDARD || it == HIGH }

    fun withTapoStream(url: String, stream: String): String {
        val current = tapoStream(url) ?: return url
        val q = url.indexOf('?')
        val path = if (q < 0) url else url.substring(0, q)
        return path.removeSuffix(current) + stream + (if (q < 0) "" else url.substring(q))
    }
}
