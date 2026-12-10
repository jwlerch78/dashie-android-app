package com.dashieapp.Dashie.api.handlers

import android.util.Log
import com.dashieapp.Dashie.api.DashieApiCallbacks
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject

/**
 * Handles RTSP camera streaming API endpoints for the Dashie REST API.
 *
 * Endpoints: startRtspStream, stopRtspStream, getRtspStatus,
 * setRtspResolution, setRtspFps, setRtspBitrate, getRtspConfig
 */
class RtspApiHandler(
    private val callbacks: DashieApiCallbacks
) {
    companion object {
        private const val TAG = "RtspApiHandler"

        /**
         * 🔴 ALWAYS FALSE, DELIBERATELY, AND IT IS NOT A READING.
         *
         * This process cannot observe MediaCodec teardown. `stopStream()` hands the encoders to
         * the RootEncoder library, which releases them on its own threads with no completion
         * signal back to us, and `Camera2MotionVideoSource.release()` calls `quitSafely()`, which
         * returns before its thread has drained. So there is no value we could truthfully compute
         * here — reporting a constant false is the honest answer, and inventing a timer to flip it
         * would be the same lie with a delay in front of it.
         *
         * ⇒ **Read this as "never treat a stop response as evidence that capacity is free."** The
         * ground truth is `dumpsys media.resource_manager` on the device, which is external to
         * this process by necessity.
         *
         * 📌 It is a named constant rather than a literal so that the day something CAN observe
         * release, there is exactly one place to change and this KDoc is standing next to it.
         * Narrowing one of the two gaps (the `quitSafely()` one, which is ours) would still not
         * justify flipping this to true — the library's half would remain unobservable, and a
         * field that reads as "all clear" while covering half the question is how this defect
         * would come back wearing a fix.
         */
        internal const val RESOURCES_CONFIRMED_RELEASED = false
    }

    /**
     * GET /?cmd=startRtspStream
     *
     * Start the RTSP camera stream. Returns the stream URL on success.
     */
    fun handleStartRtspStream(): NanoHTTPD.Response {
        val success = callbacks.startRtspStream()
        return if (success) {
            val url = callbacks.getRtspStreamUrl()
            Log.i(TAG, "RTSP stream started via API: $url")
            val json = JSONObject().apply {
                put("status", "OK")
                put("message", "RTSP stream started")
                put("streamUrl", url)
            }
            NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
        } else {
            errorResponse("Failed to start RTSP stream")
        }
    }

    /**
     * GET /?cmd=stopRtspStream
     *
     * 🔴 REPORTS A REQUEST, NOT A COMPLETED STOP — and that distinction is the whole point of
     * this endpoint's shape (D-162, HC on the SM-X200, 2026-09-27).
     *
     * This used to answer `{"message":"RTSP stream stopped"}` unconditionally, having consulted
     * nothing. `RtspCameraServer2.stopServer()` calls the library's `stopStream()` and then sets
     * `isServerRunning`/`isStreaming` false on the very next lines, so those flags describe the
     * REQUEST rather than the world: HC measured BOTH ENCODERS still allocated at +5 s (gone by
     * +35 s) while this endpoint said stopped and `getRtspStatus` said `isStreaming=false`.
     * Anything that stops a stream and immediately measures capacity therefore got a wrong
     * answer, which cost a 50-minute bench run before HC learned to read
     * `dumpsys media.resource_manager` instead of believing this response.
     *
     * ⚠️ DO NOT "FIX" THIS BY MAKING THE HANDLER WAIT. The pull toward a synchronous, truthful
     * stop is strong and it is a trap: the encoders were held for up to 35 s, so blocking here
     * would hang an HTTP request for half a minute and be reported as a new bug the same day.
     * **Honest reporting beats a slow lie.** The caller that needs certainty must measure the
     * resource, not ask the process that requested the release.
     *
     * ⚠️ AND THIS DOES NOT MAKE THE RESPONSE OMNISCIENT. `resourcesConfirmedReleased` is a
     * hard-coded false, not a reading — see [RESOURCES_CONFIRMED_RELEASED].
     */
    fun handleStopRtspStream(): NanoHTTPD.Response {
        callbacks.stopRtspStream()
        Log.i(TAG, "RTSP stream stop REQUESTED via API (encoder release is asynchronous)")
        val json = JSONObject().apply {
            put("status", "OK")
            put("message", "RTSP stream stop requested")
            put("stopRequested", true)
            put("resourcesConfirmedReleased", RESOURCES_CONFIRMED_RELEASED)
        }
        return NanoHTTPD.newFixedLengthResponse(
            NanoHTTPD.Response.Status.OK, "application/json", json.toString()
        )
    }

    /**
     * GET /?cmd=getRtspStatus
     *
     * Get current RTSP stream status (running state, URL, client count).
     */
    fun handleGetRtspStatus(): NanoHTTPD.Response {
        val isRunning = callbacks.isRtspStreamRunning()
        val url = callbacks.getRtspStreamUrl()
        val clientCount = callbacks.getRtspClientCount()
        val hasFailed = callbacks.hasRtspFailed()
        val failureReason = callbacks.getRtspFailureReason()

        val json = JSONObject().apply {
            put("status", "OK")
            put("isStreaming", isRunning)
            put("streamUrl", if (isRunning) url else "")
            put("clientCount", clientCount)
            put("hasFailed", hasFailed)
            // Same caveat as the stop endpoint, because this is where a caller actually POLLS.
            // `isStreaming` above is the SERVER flag; it goes false the instant a stop is
            // requested and says nothing about whether the encoders are free.
            put("resourcesConfirmedReleased", RESOURCES_CONFIRMED_RELEASED)
            if (hasFailed && failureReason != null) {
                put("failureReason", failureReason)
            }
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
    }

    /**
     * GET /?cmd=setRtspResolution&width=[w]&height=[h]
     *
     * Changes take effect on next stream start.
     */
    fun handleSetRtspResolution(params: Map<String, String>): NanoHTTPD.Response {
        val width = params["width"]?.toIntOrNull()
            ?: return errorResponse("Missing or invalid 'width' parameter")
        val height = params["height"]?.toIntOrNull()
            ?: return errorResponse("Missing or invalid 'height' parameter")

        if (width < 320 || width > 3840 || height < 240 || height > 2160) {
            return errorResponse("Invalid resolution: ${width}x${height}. Valid range: 320-3840 x 240-2160")
        }

        callbacks.setRtspResolution(width, height)
        Log.i(TAG, "RTSP resolution set via API: ${width}x${height}")

        val json = JSONObject().apply {
            put("status", "OK")
            put("message", "Resolution set to ${width}x${height}. Restart stream to apply.")
            put("width", width)
            put("height", height)
            put("requiresRestart", true)
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
    }

    /**
     * GET /?cmd=setRtspFps&fps=[fps]
     *
     * Valid range: 10-30 FPS. Changes take effect on next stream start.
     */
    fun handleSetRtspFps(params: Map<String, String>): NanoHTTPD.Response {
        val fps = params["fps"]?.toIntOrNull()
            ?: return errorResponse("Missing or invalid 'fps' parameter")

        if (fps < 10 || fps > 30) {
            return errorResponse("Invalid FPS: $fps. Valid range: 10-30")
        }

        callbacks.setRtspFps(fps)
        Log.i(TAG, "RTSP FPS set via API: $fps")

        val json = JSONObject().apply {
            put("status", "OK")
            put("message", "FPS set to $fps. Restart stream to apply.")
            put("fps", fps)
            put("requiresRestart", true)
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
    }

    /**
     * GET /?cmd=setRtspBitrate&bitrate=[bps]
     *
     * Valid range: 500000 (500 Kbps) to 10000000 (10 Mbps). Changes take effect on next stream start.
     */
    fun handleSetRtspBitrate(params: Map<String, String>): NanoHTTPD.Response {
        val bitrate = params["bitrate"]?.toIntOrNull()
            ?: return errorResponse("Missing or invalid 'bitrate' parameter")

        if (bitrate < 500_000 || bitrate > 10_000_000) {
            return errorResponse("Invalid bitrate: $bitrate. Valid range: 500000-10000000 bps")
        }

        callbacks.setRtspBitrate(bitrate)
        Log.i(TAG, "RTSP bitrate set via API: $bitrate bps")

        val json = JSONObject().apply {
            put("status", "OK")
            put("message", "Bitrate set to ${bitrate / 1_000_000.0} Mbps. Restart stream to apply.")
            put("bitrate", bitrate)
            put("requiresRestart", true)
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
    }

    /**
     * GET /?cmd=getRtspConfig
     *
     * Get current RTSP configuration.
     */
    fun handleGetRtspConfig(): NanoHTTPD.Response {
        val config = callbacks.getRtspConfig()

        val json = JSONObject().apply {
            put("status", "OK")
            put("width", config.width)
            put("height", config.height)
            put("fps", config.fps)
            put("bitrate", config.bitrate)
            put("port", config.port)
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
    }
}
