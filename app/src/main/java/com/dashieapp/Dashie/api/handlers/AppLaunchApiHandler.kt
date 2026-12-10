package com.dashieapp.Dashie.api.handlers

import android.content.Context
import android.util.Log
import com.dashieapp.Dashie.halite.apps.AppLaunchRegistry
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject

/**
 * App-launch API endpoints.
 *
 * Endpoint: listApps
 *
 * ⚠️ **There is deliberately no `openApp` here.** The launcher this would have duplicated
 * already exists as `?cmd=startApplication&package=…`, which now routes through
 * `AppLaunchBridge` → `AppLaunchController` and so gets lock-task stop and the floating return
 * button. Adding a second launch command would have been a sixth mirror and — worse — two HTTP
 * commands with different kiosk behaviour, which is the support question nobody could answer.
 * See X-status s6 cont.6.
 */
class AppLaunchApiHandler(
    private val context: Context
) {
    companion object {
        private const val TAG = "AppLaunchApiHandler"
    }

    /**
     * GET /?cmd=listApps
     *
     * Every launchable app on the device as `{package, label}`, so a hand-written dashboard
     * button can name the right package for THIS device rather than a guessed one.
     *
     * Sorted by label so the output is stable between calls — a caller diffing two responses
     * should see real changes, not PackageManager's ordering.
     */
    fun handleListApps(): NanoHTTPD.Response {
        return try {
            val apps = AppLaunchRegistry.queryInstalledApps(context)
                .sortedBy { it.second.lowercase() }

            val array = JSONArray()
            apps.forEach { (packageName, label) ->
                array.put(JSONObject().apply {
                    put("package", packageName)
                    put("label", label)
                })
            }

            val json = JSONObject().apply {
                put("status", "OK")
                put("count", apps.size)
                put("apps", array)
            }
            Log.i(TAG, "listApps: ${apps.size} launchable apps")
            NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.OK, "application/json", json.toString()
            )
        } catch (e: Exception) {
            // PackageManager can throw on a device with a very large package set (the
            // TransactionTooLargeException family). Say so rather than answering an empty list,
            // which would read as "no apps installed".
            Log.e(TAG, "DROP: listApps failed", e)
            errorResponse("Failed to list apps: ${e.message}")
        }
    }
}
