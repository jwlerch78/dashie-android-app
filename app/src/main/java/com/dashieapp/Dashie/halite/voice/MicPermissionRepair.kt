package com.dashieapp.Dashie.halite.voice

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.permissions.PermissionRepairFlow

/**
 * One tap from "voice is on but the tablet cannot hear" to fixed (board D-227; John, 2026-10-03:
 * *"Agree with those recs on mic permissions"*).
 *
 * The Voice & AI card used to show green on `voiceEnabled` alone, so a denied microphone looked
 * healthy, and nothing on resume would ask again — the state was observed on the Samsung before
 * any test that night. The card now shows the denial and its tap lands here. Prompt-vs-settings
 * is decided by the shared [PermissionRepairFlow] (also used by the screen-wake notifications card).
 *
 * Deliberately NOT here: re-prompting on resume. It nags, Android throttles it, and a wall tablet
 * resumes on every wake. A user who grants the mic in system Settings comes back through resume,
 * where `MainLifecycleHandler.checkHaliteVoiceOnResume()` already inits voice once it is granted.
 */
object MicPermissionRepair {

    /** Control Center card action (routed by the `fix-` prefix; see `lint:cc-card-routing`). */
    const val ACTION = "fix-mic-permission"

    private const val TAG = "MicRepair"

    private val flow = PermissionRepairFlow("MIC", "MIC_REPAIR", Manifest.permission.RECORD_AUDIO) { activity ->
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
    }

    fun isGranted(activity: Activity): Boolean = flow.isGranted(activity)

    /** The card tap. */
    fun start(activity: Activity, voice: HaliteVoiceController?) {
        if (flow.isGranted(activity)) {
            Log.i(TAG, "MIC_REPAIR mic already granted — starting voice")
            voice?.checkPermissionAndInit()
            return
        }
        if (flow.isPermanentlyDenied(activity)) {
            flow.openSettings(activity, "permanently denied — the system will not prompt again")
            return
        }
        if (voice == null) {
            PersistentLog.warn("MIC", "DROP: MIC_REPAIR no voice controller to request through — opening app settings")
            flow.openSettings(activity, "no voice controller")
            return
        }
        flow.markRequesting()
        voice.checkPermissionAndInit()   // launches the voice permission launcher; the result comes to onResult
    }

    /**
     * Called where the voice permission RESULT lands — every request path converges there.
     * @return true when it sent the user to app settings.
     */
    fun onResult(activity: Activity, granted: Boolean): Boolean = flow.onResult(activity, granted)
}
