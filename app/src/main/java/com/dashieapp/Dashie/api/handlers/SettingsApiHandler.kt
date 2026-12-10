package com.dashieapp.Dashie.api.handlers

import com.dashieapp.Dashie.api.ApplyClass
import com.dashieapp.Dashie.api.SettingsApplyPolicy

import android.util.Log
import com.dashieapp.Dashie.api.DashieApiCallbacks
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject

/**
 * Handles settings, dark mode, screensaver config, and kiosk lock/PIN API endpoints.
 *
 * Endpoints: setStringSetting, setBooleanSetting, setDarkMode, getDarkMode,
 * setScreensaverMode, setPhotoSource, setHaMediaFolder,
 * lockKiosk, unlockKiosk, setPin, clearPin, getPinStatus
 */
class SettingsApiHandler(
    private val callbacks: DashieApiCallbacks
) {
    companion object {
        private const val TAG = "SettingsApiHandler"

        // Named once, printed back on rejection. A caller that guessed a key gets told what the
        // real ones are instead of having to read this file — the whole reason the old silent
        // 200 cost people time.
        @JvmStatic internal val STRING_KEYS = "screenBrightness, startUrl, motionWakeMode, textScaling"
        @JvmStatic internal val BOOLEAN_KEYS = "hideSidebar, hideHeader/hideTabs, keepScreenOn, " +
                "startOnBoot, autoBrightness, rtspEnabled, rtspSoftwareEncoding"
    }

    /**
     * Answer with WHAT HAPPENED TO THE DEVICE, not just "the write returned true" (D-100).
     *
     * Every setter used to end in `successResponse`, so a key that changed a preference and left
     * the live state alone was indistinguishable, over the wire, from one that took effect. Home
     * Assistant was told it worked in both cases — which is how `keepScreenOn` stayed broken with
     * nobody able to see it from outside the device. An unclassified key is loud on purpose: it is
     * how the NEXT one gets found without a user reporting it first (standing rule 2).
     */
    private fun appliedResponse(key: String, message: String): NanoHTTPD.Response =
        when (SettingsApplyPolicy.classOf(key)) {
            ApplyClass.APPLIES_NOW -> successResponse(message)
            ApplyClass.READ_ON_DEMAND ->
                successResponse("$message (applies when that feature next runs)")
            ApplyClass.NOT_APPLIED -> {
                Log.w(TAG, "DROP: '$key' WRITTEN but NOT APPLIED - live state keeps its old value until restart")
                successResponse("$message - written, but NOT applied to live state")
            }
            null -> {
                Log.w(TAG, "DROP: '$key' has no SettingsApplyPolicy entry - written, live effect UNKNOWN. " +
                    "Classify it in SettingsApplyPolicy.kt by reading the preference's consumer.")
                successResponse("$message - written; live effect unclassified")
            }
        }

    // ============================================
    // General Settings
    // ============================================

    /**
     * GET /?cmd=setStringSetting&key=[key]&value=[val]
     *
     * Supported keys: screenBrightness, startUrl, motionWakeMode, textScaling
     */
    fun handleSetStringSetting(params: Map<String, String>): NanoHTTPD.Response {
        val key = params["key"] ?: return errorResponse("Missing 'key' parameter")
        val value = params["value"] ?: return errorResponse("Missing 'value' parameter")

        when (key) {
            "screenBrightness" -> {
                val brightness = value.toIntOrNull() ?: return errorResponse("Invalid brightness value")
                callbacks.setBrightness(brightness)
                return appliedResponse("screenBrightness", "Brightness set to $brightness")
            }
            "startUrl" -> {
                callbacks.setStartUrl(value)
                return appliedResponse("startUrl", "Start URL set to $value")
            }
            "motionWakeMode" -> {
                val success = callbacks.setMotionWakeMode(value)
                return if (success) {
                    appliedResponse("motionWakeMode", "Motion wake mode set to $value")
                } else {
                    errorResponse("Failed to set motion wake mode")
                }
            }
            "textScaling" -> {
                val zoom = value.toIntOrNull() ?: return errorResponse("Invalid zoom value")
                if (zoom < 50 || zoom > 200) {
                    return errorResponse("Zoom must be between 50 and 200")
                }
                val success = callbacks.setTextScaling(zoom)
                return if (success) {
                    appliedResponse("textScaling", "Zoom set to $zoom%")
                } else {
                    errorResponse("Failed to set zoom")
                }
            }
            else -> {
                // 🔴 An UNSUPPORTED key is a client error, and it must answer like one. This
                // branch returned HTTP 200 with the words "not supported" in the message body
                // until 2026-08-25 — so `curl` reported success, every scripted caller that
                // checked the status code believed the write had landed, and the setting had
                // silently not moved. Found twice by asking the device — once in a survey of
                // constrained hardware, and again by someone trying to unmute a microphone
                // that stayed muted while the API reported OK. Standing rule 2 — a drop nobody is told about.
                Log.w(TAG, "DROP: unsupported setStringSetting key: $key")
                return errorResponse("Setting '$key' not supported. Supported: $STRING_KEYS")
            }
        }
    }

    /**
     * GET /?cmd=setBooleanSetting&key=[key]&value=[val]
     *
     * Supported keys: hideSidebar, hideHeader, keepScreenOn, startOnBoot,
     * autoBrightness, rtspEnabled, rtspSoftwareEncoding
     */
    fun handleSetBooleanSetting(params: Map<String, String>): NanoHTTPD.Response {
        val key = params["key"] ?: return errorResponse("Missing 'key' parameter")
        val value = params["value"]?.lowercase() in listOf("true", "1", "yes")

        Log.d(TAG, "setBooleanSetting: $key = $value")

        val success = when (key) {
            "hideSidebar" -> callbacks.setHideSidebar(value)
            "hideHeader", "hideTabs" -> callbacks.setHideHeader(value)
            "keepScreenOn" -> callbacks.setKeepScreenOn(value)
            "startOnBoot" -> callbacks.setStartOnBoot(value)
            "autoBrightness" -> callbacks.setAutoBrightness(value)
            "rtspEnabled" -> callbacks.setRtspEnabled(value)
            "rtspSoftwareEncoding" -> callbacks.setRtspSoftwareEncoding(value)
            else -> {
                // See handleSetStringSetting's else-branch: 200-on-rejection, same fix.
                Log.w(TAG, "DROP: unsupported setBooleanSetting key: $key")
                return errorResponse("Setting '$key' not supported. Supported: $BOOLEAN_KEYS")
            }
        }

        return if (success) {
            appliedResponse(key, "Setting '$key' set to $value")
        } else {
            errorResponse("Failed to set '$key'")
        }
    }

    // ============================================
    // Dark Mode
    // ============================================

    /**
     * GET /?cmd=setDarkMode&value=[true|false]
     *
     * Requires WRITE_SECURE_SETTINGS permission.
     */
    fun handleSetDarkMode(params: Map<String, String>): NanoHTTPD.Response {
        val valueStr = params["value"] ?: return errorResponse("Missing 'value' parameter")
        val enabled = valueStr.lowercase() in listOf("true", "1", "yes")

        val success = callbacks.setDarkMode(enabled)
        return if (success) {
            Log.i(TAG, "Dark mode set to $enabled via API")
            successResponse("Dark mode ${if (enabled) "enabled" else "disabled"}")
        } else {
            Log.w(TAG, "Failed to set dark mode - permission may be missing")
            errorResponse("Failed to set dark mode - WRITE_SECURE_SETTINGS permission required")
        }
    }

    /**
     * GET /?cmd=getDarkMode
     */
    fun handleGetDarkMode(): NanoHTTPD.Response {
        val isDark = callbacks.isDarkMode()
        val json = JSONObject().apply {
            put("status", "OK")
            put("isDarkMode", isDark)
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
    }

    // ============================================
    // Screen Off Method
    // ============================================

    /**
     * GET /?cmd=setScreenOffMethod&method=[overlay|hardware]
     *
     * Changes the default screen-off method used when `screenOff` is called
     * without an explicit `method` parameter, or when the device triggers
     * screen off via sleep schedule / inactivity timer.
     *
     * - overlay: Black overlay (app stays active, fast wake, WebSocket stays alive)
     * - hardware: Real hardware screen off via Device Admin lockNow() (lowest power)
     */
    fun handleSetScreenOffMethod(params: Map<String, String>): NanoHTTPD.Response {
        val method = params["method"]?.lowercase()
            ?: return errorResponse("Missing 'method' parameter")

        if (method !in listOf("overlay", "hardware")) {
            return errorResponse("Invalid method: $method. Valid: overlay, hardware")
        }

        val success = callbacks.setScreenOffMethod(method)
        return if (success) {
            Log.i(TAG, "Screen off method set to $method via API")
            val json = JSONObject().apply {
                put("status", "OK")
                put("message", "Screen off method set to $method")
                put("screenOffMethod", method)
            }
            NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
        } else {
            errorResponse("Failed to set screen off method")
        }
    }

    /**
     * GET /?cmd=getScreenOffMethod
     *
     * Returns the current default screen-off method.
     */
    fun handleGetScreenOffMethod(): NanoHTTPD.Response {
        val method = callbacks.getScreenOffMethod()
        val json = JSONObject().apply {
            put("status", "OK")
            put("screenOffMethod", method)
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
    }

    // ============================================
    // Screensaver Settings
    // ============================================

    /**
     * GET /?cmd=setScreensaverMode&mode=[dim|black|off|url|photos|weather|ha_page|app]
     */
    fun handleSetScreensaverMode(params: Map<String, String>): NanoHTTPD.Response {
        val mode = params["mode"] ?: return errorResponse("Missing 'mode' parameter")

        val validModes = listOf("dim", "black", "off", "url", "photos", "weather", "ha_page", "app")
        if (mode.lowercase() !in validModes) {
            return errorResponse("Invalid mode: $mode. Valid modes: ${validModes.joinToString(", ")}")
        }

        val success = callbacks.setScreensaverMode(mode.lowercase())
        return if (success) {
            Log.i(TAG, "Screensaver mode set to $mode via API")
            val json = JSONObject().apply {
                put("status", "OK")
                put("message", "Screensaver mode set to $mode")
                put("screensaverMode", mode.lowercase())
            }
            NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
        } else {
            errorResponse("Failed to set screensaver mode")
        }
    }

    /**
     * GET /?cmd=setPhotoSource&source=<any of ScreensaverPreferences.PHOTO_SOURCES>
     * (none, immich, google, ha_media, unsplash, google_drive, supabase). Accepts every value the pref can hold, so
     * anything set another way can be set back (D-401). The deleted "local" is refused.
     */
    fun handleSetPhotoSource(params: Map<String, String>): NanoHTTPD.Response {
        val source = params["source"] ?: return errorResponse("Missing 'source' parameter")

        // Derived, never typed here (D-401): a hand copy of this list accepted 4 of 8 values.
        val validSources = com.dashieapp.Dashie.halite.screensaver.ScreensaverPreferences.PHOTO_SOURCES
        if (source.lowercase() !in validSources) {
            return errorResponse("Invalid source: $source. Valid sources: ${validSources.joinToString(", ")}")
        }

        val success = callbacks.setPhotoSource(source.lowercase())
        return if (success) {
            Log.i(TAG, "Photo source set to $source via API")
            val json = JSONObject().apply {
                put("status", "OK")
                put("message", "Photo source set to $source")
                put("photoSource", source.lowercase())
            }
            NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
        } else {
            errorResponse("Failed to set photo source")
        }
    }

    /**
     * GET /?cmd=setHaMediaFolder&folder=[folder_name]
     */
    fun handleSetHaMediaFolder(params: Map<String, String>): NanoHTTPD.Response {
        val folder = params["folder"] ?: return errorResponse("Missing 'folder' parameter")

        val success = callbacks.setHaMediaFolder(folder)
        return if (success) {
            Log.i(TAG, "HA Media folder set to $folder via API")
            val json = JSONObject().apply {
                put("status", "OK")
                put("message", "HA Media folder set to $folder")
                put("haMediaFolder", folder)
            }
            NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
        } else {
            errorResponse("Failed to set HA Media folder")
        }
    }

    // ============================================
    // Kiosk Lock / PIN
    // ============================================

    /**
     * GET /?cmd=lockKiosk
     *
     * Lock kiosk mode - sets lockSettings=true.
     * API lock bypasses PIN requirement (intentional for remote management).
     */
    fun handleLockKiosk(): NanoHTTPD.Response {
        callbacks.lockKiosk()
        Log.i(TAG, "Kiosk locked via API (lockSettings=true)")
        return successResponse("Kiosk locked")
    }

    /**
     * GET /?cmd=unlockKiosk
     *
     * Unlock kiosk mode - sets lockSettings=false.
     * API unlock does NOT require PIN (API password is authentication).
     */
    @Suppress("UNUSED_PARAMETER")
    fun handleUnlockKiosk(params: Map<String, String>): NanoHTTPD.Response {
        callbacks.unlockKiosk()
        Log.i(TAG, "Kiosk unlocked via API (lockSettings=false)")
        return successResponse("Kiosk unlocked")
    }

    /**
     * GET /?cmd=setPin&pin=[4-digit PIN]
     */
    fun handleSetPin(params: Map<String, String>): NanoHTTPD.Response {
        val pin = params["pin"] ?: return errorResponse("Missing 'pin' parameter")

        if (!pin.matches(Regex("^\\d{4}$"))) {
            return errorResponse("PIN must be exactly 4 digits")
        }

        val success = callbacks.setPin(pin)
        return if (success) {
            Log.i(TAG, "PIN set via API (lock uses=${callbacks.pinSource()})")
            successResponse("PIN set successfully" + householdNote())
        } else {
            errorResponse("Failed to set PIN")
        }
    }

    /**
     * GET /?cmd=clearPin
     */
    fun handleClearPin(): NanoHTTPD.Response {
        callbacks.clearPin()
        Log.i(TAG, "PIN cleared via API (lock uses=${callbacks.pinSource()})")
        return successResponse("PIN cleared" + householdNote())
    }

    /**
     * setPin/clearPin write the DEVICE PIN (lock_pin). While this tablet is signed in with a household PIN, that is
     * only the fallback after sign-out, so a bare success would be a no-op wearing a success (PIN unify A, O 10-12).
     */
    internal fun householdNote(): String =
        if (callbacks.pinSource() == "household")
            " (device PIN). While signed in, this tablet's lock uses the household PIN from the Dashie app; " +
                "this device PIN applies after sign-out."
        else ""

    /**
     * GET /?cmd=getPinStatus
     */
    fun handleGetPinStatus(): NanoHTTPD.Response {
        val hasPinSet = callbacks.hasPinSet()
        val json = JSONObject().apply {
            put("status", "OK")
            put("hasPinSet", hasPinSet)
            put("pinSource", callbacks.pinSource())
        }
        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", json.toString())
    }
}
