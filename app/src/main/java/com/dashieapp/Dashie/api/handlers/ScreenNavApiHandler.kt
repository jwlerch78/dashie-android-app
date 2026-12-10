package com.dashieapp.Dashie.api.handlers

import android.util.Log
import com.dashieapp.Dashie.api.AppLaunchBridge
import com.dashieapp.Dashie.api.DashieApiCallbacks
import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Handles screen control, navigation, app/WebView management, and camera API endpoints.
 *
 * Endpoints: screenOn, screenOff, startScreensaver, stopScreensaver,
 * loadUrl, loadStartUrl, restartApp, rebootDevice, toForeground,
 * startApplication, setOverlayMessage, triggerMotion, clearCache,
 * clearWebstorage, refreshWebView, getCamshot
 */
class ScreenNavApiHandler(
    private val callbacks: DashieApiCallbacks
) {
    companion object {
        private const val TAG = "ScreenNavHandler"
    }

    // ============================================
    // Screen Control
    // ============================================

    fun handleScreenOn(): NanoHTTPD.Response {
        callbacks.onScreenOn()
        return successResponse("Screen turned on")
    }

    fun handleScreenOff(params: Map<String, String>): NanoHTTPD.Response {
        val method = params["method"]?.lowercase()  // "overlay", "hardware", or null
        if (method != null && method !in listOf("overlay", "hardware")) {
            return errorResponse("Invalid method: $method. Valid: overlay, hardware")
        }
        callbacks.onScreenOff(method)
        val suffix = if (method != null) " (method=$method)" else ""
        return successResponse("Screen turned off$suffix")
    }

    fun handleStartScreensaver(): NanoHTTPD.Response {
        callbacks.startScreensaver()
        return successResponse("Screensaver started")
    }

    fun handleStopScreensaver(): NanoHTTPD.Response {
        callbacks.stopScreensaver()
        return successResponse("Screensaver stopped")
    }

    // ============================================
    // Navigation
    // ============================================

    fun handleLoadUrl(params: Map<String, String>): NanoHTTPD.Response {
        val url = params["url"] ?: return errorResponse("Missing 'url' parameter")
        callbacks.onLoadUrl(url)
        return successResponse("Loading URL: $url")
    }

    fun handleLoadStartUrl(): NanoHTTPD.Response {
        callbacks.onLoadStartUrl()
        return successResponse("Loading start URL")
    }

    fun handleRestartApp(): NanoHTTPD.Response {
        callbacks.onRestartApp()
        return successResponse("Restarting app")
    }

    /**
     * GET /?cmd=rebootDevice
     * Requires REBOOT permission - only works on rooted devices or if installed as system app.
     */
    fun handleRebootDevice(): NanoHTTPD.Response {
        // 🔴 Issue #6 (stranger-filed off the Reddit post). This used to call through and answer
        // successResponse UNCONDITIONALLY. The catches below could never fire: the reboot is
        // posted to the UI thread, so this method had already returned, and the SecurityException
        // was caught down there and shown as a Toast. Home Assistant's reboot button reported
        // success on devices that cannot reboot at all. The answer now comes from the work.
        return try {
            val reason = callbacks.onRebootDevice()
            if (reason == null) successResponse("Rebooting device")
            else {
                android.util.Log.w("ScreenNavApi", "DROP: rebootDevice — $reason")
                errorResponse("Reboot failed: $reason")
            }
        } catch (e: SecurityException) {
            errorResponse("Reboot failed: requires root or system app (${e.message})")
        } catch (e: Exception) {
            errorResponse("Reboot failed: ${e.message}")
        }
    }

    fun handleToForeground(): NanoHTTPD.Response {
        callbacks.onToForeground()
        return successResponse("Brought to foreground")
    }

    // ============================================
    // App / WebView Management
    // ============================================

    fun handleStartApplication(params: Map<String, String>): NanoHTTPD.Response {
        val packageName = params["package"] ?: return errorResponse("Missing 'package' parameter")
        // Optional; absent = shown. A value we don't recognise is refused, never guessed.
        val showReturnButton = AppLaunchBridge.parseReturnButton(params["returnButton"])
            ?: return errorResponse("Invalid 'returnButton' value '${params["returnButton"]}' — use true or false")
        val success = callbacks.startApplication(packageName, showReturnButton)
        return if (success) {
            successResponse("Started application: $packageName")
        } else {
            errorResponse("Failed to start application: $packageName")
        }
    }

    fun handleSetOverlayMessage(params: Map<String, String>): NanoHTTPD.Response {
        val text = params["text"] ?: return errorResponse("Missing 'text' parameter")
        val duration = params["duration"]?.toIntOrNull() ?: 3000
        callbacks.showOverlayMessage(text, duration)
        return successResponse("Showing message: $text")
    }

    fun handleTriggerMotion(): NanoHTTPD.Response {
        callbacks.triggerMotion()
        return successResponse("Motion triggered")
    }

    fun handleClearCache(): NanoHTTPD.Response {
        callbacks.clearCache()
        return successResponse("Cache cleared")
    }

    fun handleClearWebstorage(): NanoHTTPD.Response {
        callbacks.clearWebstorage()
        return successResponse("Web storage cleared")
    }

    /**
     * GET /?cmd=refreshWebView
     *
     * Trigger WebView memory release.
     *
     * ⚠️ CORRECTED 2026-10-15 (D-214). This said "by navigating to about:blank for 500ms then
     * back to the current page". That was the PREVIOUS implementation and has not been true for
     * a long time: [MainMemoryManager.triggerApiWebViewRefresh] passes `isCritical = true`, so
     * `performWebViewReload` takes the critical branch and calls `recreateWebView` — the WebView
     * is DESTROYED AND RECREATED (MainWebViewRecreation.kt:192+), because about:blank released
     * page content but not the WebView's own native allocations. The success message below said
     * the same wrong thing and now matches the code.
     *
     * Why the difference matters and is not pedantry: the HA integration exposes this as a
     * "Refresh WebView" button, and a reporter on GitHub #16 can consistently produce a black
     * dashboard by pressing it and letting the screensaver raise immediately afterwards. A
     * navigate-away-and-back and a destroy-and-recreate are not the same hazard — recreation has
     * no knowledge of the screensaver, so the new WebView can be asked to make its first paint
     * while an opaque overlay covers it. Anyone reasoning about that bug from this comment would
     * have been reasoning about code that no longer exists.
     */
    fun handleRefreshWebView(): NanoHTTPD.Response {
        Log.i(TAG, "API: refreshWebView requested")

        val latch = CountDownLatch(1)
        var success = false

        callbacks.refreshWebView { result ->
            success = result
            latch.countDown()
        }

        val completed = latch.await(5, TimeUnit.SECONDS)

        return if (!completed) {
            Log.w(TAG, "refreshWebView timed out")
            errorResponse("WebView refresh timed out")
        } else if (success) {
            successResponse("WebView refresh triggered (WebView destroyed and recreated)")
        } else {
            errorResponse("WebView refresh throttled (max once per 60s)")
        }
    }

    // ============================================
    // Camera
    // ============================================

    /**
     * GET /?cmd=getScreenshot
     *
     * Capture a JPEG screenshot of what's currently displayed on screen.
     * Returns the raw JPEG bytes with image/jpeg content type.
     */
    fun handleGetScreenshot(): NanoHTTPD.Response {
        Log.d(TAG, "API: getScreenshot requested")

        val startMs = System.currentTimeMillis()
        val latch = CountDownLatch(1)
        var imageBytes: ByteArray? = null

        callbacks.getScreenshot { bytes ->
            imageBytes = bytes
            latch.countDown()
        }

        val success = latch.await(5, TimeUnit.SECONDS)
        val elapsedMs = System.currentTimeMillis() - startMs

        return if (success && imageBytes != null) {
            Log.i(TAG, "Returning screenshot: ${imageBytes!!.size} bytes (${elapsedMs}ms)")
            NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.OK,
                "image/jpeg",
                java.io.ByteArrayInputStream(imageBytes),
                imageBytes!!.size.toLong()
            )
        } else {
            // success=false → latch timed out (capture took >5s); success=true with null
            // bytes → capture ran but failed (no WebView size, draw/compress exception).
            val reason = if (!success) "timed out after ${elapsedMs}ms" else "returned null after ${elapsedMs}ms"
            Log.e(TAG, "Screenshot capture failed: $reason")
            errorResponse("Screenshot capture failed")
        }
    }

    /**
     * GET /?cmd=getCamshot
     *
     * Capture a JPEG image from the camera.
     * Returns the raw JPEG bytes with image/jpeg content type.
     */
    fun handleGetCamshot(): NanoHTTPD.Response {
        Log.d(TAG, "API: getCamshot requested")

        val latch = CountDownLatch(1)
        var imageBytes: ByteArray? = null

        callbacks.getCamshot { bytes ->
            imageBytes = bytes
            latch.countDown()
        }

        val success = latch.await(10, TimeUnit.SECONDS)

        return if (success && imageBytes != null) {
            Log.i(TAG, "Returning camera image: ${imageBytes!!.size} bytes")
            NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.OK,
                "image/jpeg",
                java.io.ByteArrayInputStream(imageBytes),
                imageBytes!!.size.toLong()
            )
        } else {
            Log.e(TAG, "Camera capture failed or timed out")
            errorResponse("Camera capture failed")
        }
    }
}
