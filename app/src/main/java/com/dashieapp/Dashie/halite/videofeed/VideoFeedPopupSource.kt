package com.dashieapp.Dashie.halite.videofeed

import android.util.Log
import com.dashieapp.Dashie.edition.ApiPaths

/**
 * Where a pop-up card ([VideoFeedOverlayManager.showFeed]) gets its picture. Pulled out of the manager (3,375 lines)
 * so the decision is a plain unit test rather than a view-bound one.
 *
 * - No Home Assistant on this tablet: the feed plays straight from the camera ([DirectFeed.orDrop]); no HA stream or
 *   snapshot URL is built. A feed that can only play through HA is a loud DROP, never a blank card. Until 10-18 this
 *   path refused every feed with "Cannot show feed: missing HA base URL or token", so voice "show all cameras", the
 *   PiP card and the sidebar popout's + could not show a camera on a no-HA tablet, while the strip and drawer could
 *   (03ac91705 converted those, not this).
 * - With HA: the HA MJPEG re-encode URL (and snapshot), byte-for-byte what the manager built before.
 */
internal object VideoFeedPopupSource {

    data class Source(val data: VideoFeedData, val streamUrl: String, val snapshotUrl: String, val direct: Boolean)

    fun of(data: VideoFeedData, noHa: Boolean, haBaseUrl: String, haToken: String, login: (String, String) -> String): Source? {
        if (noHa) {
            val direct = DirectFeed.orDrop(data, "showFeed", login) ?: return null
            return Source(direct, streamUrl = "", snapshotUrl = "", direct = true)
        }
        val baseUrl = haBaseUrl.trimEnd('/')
        if (baseUrl.isBlank() || haToken.isBlank()) {
            Log.e(TAG, "Cannot show feed: missing HA base URL or token")
            return null
        }
        val widthParam = if (data.resolution > 0) "&width=${data.resolution}" else ""
        val streamUrl = when (data.streamSourceType) {
            "rtsp" -> {
                val encodedSource = java.net.URLEncoder.encode(data.streamSourceUrl, "UTF-8")
                "$baseUrl${ApiPaths.HA}/stream/mjpeg/${data.cameraEntityId}?fps=${data.fps}&quality=${data.quality}$widthParam&source=$encodedSource"
            }
            "go2rtc" -> "$baseUrl/api/go2rtc/stream.mjpeg?src=${java.net.URLEncoder.encode(data.streamSourceUrl, "UTF-8")}"
            else -> "$baseUrl${ApiPaths.HA}/stream/mjpeg/${data.cameraEntityId}?fps=${data.fps}&quality=${data.quality}$widthParam"
        }
        val snapshotUrl = if (data.cameraEntityId.isNotBlank()) "$baseUrl${ApiPaths.HA}/stream/snapshot/${data.cameraEntityId}" else ""
        return Source(data, streamUrl, snapshotUrl, direct = false)
    }

    private const val TAG = "VideoFeedOverlayMgr"
}
