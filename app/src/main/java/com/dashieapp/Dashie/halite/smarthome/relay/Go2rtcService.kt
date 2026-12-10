package com.dashieapp.Dashie.halite.smarthome.relay

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.util.Log
import org.json.JSONObject

/**
 * Hosts go2rtc in its OWN process (manifest: `android:process=":go2rtc"`), bound by [Go2rtcMedia] in Dashie's process.
 * Measured on the Samsung SM-X200 / Android 14 (HC 10-15, pins/hc/go2rtc-samsung): the library loads unextracted, serves
 * on loopback, and killing this process leaves Dashie alive.
 * - The API listens on 127.0.0.1 only, behind a per-start random secret with `local_auth` on, so nothing else on the
 *   device can read the streams' source URLs (they carry camera logins). Every other listener is off; WebRTC ICE uses
 *   ephemeral UDP ports.
 * - Started ONCE per process (go2rtc's Init can't run twice). When the last client unbinds, the process is killed:
 *   a Go runtime can't be stopped any other way, and a fresh process per use is what makes Init-once safe.
 * Logs are this process's logcat only, under [TAG]; no secret or URL is ever logged.
 */
class Go2rtcService : Service() {
    override fun onBind(intent: Intent): IBinder? {
        val port = intent.getIntExtra(EXTRA_PORT, 0)
        val secret = intent.getStringExtra(EXTRA_SECRET).orEmpty()
        if (port !in 1024..65535 || secret.length < 32) {
            Log.w(TAG, "DROP: SMARTHOME_GO2RTC bind refused: bad port or secret"); return null
        }
        if (!Go2rtcNative.load()) {
            Log.w(TAG, "DROP: SMARTHOME_GO2RTC library absent in this APK (scripts/build-go2rtc.sh not run)"); return null
        }
        val started = runCatching { Go2rtcNative.start(config(port, secret)) }
        Log.i(TAG, "SMARTHOME_GO2RTC_START pid=${Process.myPid()} result=${started.getOrNull() ?: started.exceptionOrNull()?.javaClass?.simpleName}")
        return if (started.getOrNull() in setOf(0, 1)) Binder() else null
    }

    override fun onUnbind(intent: Intent): Boolean {
        Log.i(TAG, "SMARTHOME_GO2RTC_STOP pid=${Process.myPid()} (last client gone; process ends)")
        Process.killProcess(Process.myPid())
        return false
    }

    companion object {
        private const val TAG = "SmartHomeGo2rtc"
        const val EXTRA_PORT = "port"
        const val EXTRA_SECRET = "secret"
        const val USER = "dashie"

        /** The whole config, as a string: no file, no persisted streams (fork patch 0002). */
        fun config(port: Int, secret: String): String = JSONObject()
            .put("api", JSONObject().put("listen", "127.0.0.1:$port").put("username", USER).put("password", secret).put("local_auth", true))
            .put("rtsp", JSONObject().put("listen", ""))
            // No fixed WebRTC port: ICE takes ephemeral UDP per peer (U's Fire 3-viewer window: 3 sockets per peer).
            .put("webrtc", JSONObject().put("listen", ""))
            .put("log", JSONObject().put("level", "warn"))
            .toString()
    }
}
