package com.dashieapp.Dashie.halite.videofeed

import android.util.Log
import android.view.View
import android.widget.TextView
import java.util.concurrent.ConcurrentHashMap

/**
 * Which cameras turned down their saved login, by camera address (John, 09-30: "check and surface that when
 * entered"). Fed from both ends: the player, when a stream is refused with RTSP 401, and Smart Home's login check
 * (on entry, on Change login, and each time the Cameras page opens). Process memory only: the Cameras page
 * re-checks on open, so nothing needs to survive a restart.
 */
object CameraLoginStatus {

    private const val TAG = "SmartHomeScan"
    private val rejected = ConcurrentHashMap<String, Boolean>()

    fun isRejected(host: String): Boolean = rejected[host] == true

    fun set(host: String, isRejected: Boolean) {
        if (isRejected) rejected[host] = true else rejected.remove(host)
    }

    /** The player's error is the camera refusing the login (not a network fault worth retrying). */
    fun isRejectedError(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.take(6).any { it.message?.contains("DESCRIBE 401") == true }

    /**
     * Called by the card instead of retrying: stop the spinner and say why nothing is playing. [hasLogin] false is a
     * Smart Home camera added on another tablet: the login stays where it was typed (build plan D6), so this tablet
     * needs it entered once, until logins are shared over the home network (P2/P3).
     */
    fun onPlayerRejected(host: String?, overlay: TextView?, spinner: View?, hasLogin: Boolean = true) {
        if (hasLogin) host?.let { set(it, true) }
        Log.w(TAG, "SMARTHOME_CAMERA_LOGIN_REJECTED host=$host by=player reason=${if (hasLogin) "wrong-login" else "no-login-on-this-tablet"}")
        spinner?.visibility = View.GONE
        overlay?.apply {
            text = if (hasLogin) "Camera login rejected\nUpdate it in Settings → Smart Home → Cameras"
                else "This tablet needs the camera's login\nEnter it in Settings → Smart Home → Cameras"
            visibility = View.VISIBLE
        }
    }
}
