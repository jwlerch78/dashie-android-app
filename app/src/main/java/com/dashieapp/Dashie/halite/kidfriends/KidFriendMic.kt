package com.dashieapp.Dashie.halite.kidfriends

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.app.ActivityCompat
import com.dashieapp.Dashie.halite.permissions.PermissionRepairFlow

/**
 * The microphone for the kid tablet's "Talk to a friend" — and ONLY the microphone.
 *
 * 🔴 Deliberately NOT [com.dashieapp.Dashie.halite.voice.MicPermissionRepair]: that requests through
 * `HaliteVoiceController.checkPermissionAndInit()`, which also STARTS the voice pipeline (wake word) once
 * granted. John, 2026-10-04: Talk to a friend is "no voice code. It's a plus feature" — allowing the mic for a
 * friend must not switch on household voice as a side effect. Prompt-vs-settings is the shared
 * [PermissionRepairFlow] (a known permanent denial goes straight to app settings).
 *
 * The result is not delivered by callback: the page re-reads [state] when it regains focus / on a short poll.
 */
object KidFriendMic {
    private const val TAG = "KidFriendMic"
    private const val REQUEST_CODE = 0x6B46   // "kF"; result is read back via state(), not onRequestPermissionsResult

    private val flow = PermissionRepairFlow("KIDFRIEND", "KIDFRIEND_MIC", Manifest.permission.RECORD_AUDIO) { activity ->
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
    }

    /** "granted" | "ask" (the system will show a prompt) | "blocked" (only app settings can change it). */
    fun state(activity: Activity): String = when {
        flow.isGranted(activity) -> "granted"
        flow.isPermanentlyDenied(activity) -> "blocked"
        else -> "ask"
    }

    /** The talk screen's "Allow the microphone" button. */
    fun request(activity: Activity) {
        when (state(activity)) {
            "granted" -> Log.i(TAG, "KIDFRIEND_MIC already granted")
            "blocked" -> flow.openSettings(activity, "permanently denied - the system will not prompt again")
            else -> {
                flow.markRequesting()
                ActivityCompat.requestPermissions(activity, arrayOf(flow.permission), REQUEST_CODE)
            }
        }
    }
}
