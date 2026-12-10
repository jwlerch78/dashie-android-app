package com.dashieapp.Dashie.webview.delegates

import android.app.Activity
import android.content.Context
import android.webkit.WebView
import com.dashieapp.Dashie.halite.HalitePreferences
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.kidboot.KidsSurfaceGate
import com.dashieapp.Dashie.halite.kidfriends.KidFriendCapture
import com.dashieapp.Dashie.halite.kidfriends.KidFriendMic
import org.json.JSONObject

/**
 * The kid tablet's "Talk to a friend" bridge (js/shared/kid-tablet/kid-friend-deps.js): microphone permission and
 * one-utterance capture that need NO voice pipeline (John, 2026-10-04: "no voice code. It's a plus feature").
 *
 * Results reach the page as window events, not through the voice lane's `onDashieVoiceEvent`:
 *   'kid-friend-transcript'    detail { text }   ('' = no speech)
 *   'kid-friend-capture-error' detail { error }  ('mic-permission', 'mic-busy', 'stt: …')
 */
class JsBridgeKidFriendDelegate(
    private val context: Context,
    private val webView: WebView,
    private val halitePrefs: () -> HalitePreferences?,
) {
    private val capture by lazy {
        KidFriendCapture(context) {
            val conn = halitePrefs()?.connection
            if (conn != null && conn.hasSupabaseJwt && !conn.isSupabaseJwtExpired) conn.supabaseJwt else null
        }
    }

    private fun activity(): Activity? = context as? Activity

    /** The Dashie Kids STORE build has no Talk to a friend (KidsSurfaceGate.refuseKidFriends): refuse loudly, once per call. */
    private fun refused(method: String): Boolean {
        if (!KidsSurfaceGate.refuseKidFriends()) return false
        com.dashieapp.Dashie.util.NativeRouteDrop.drop(
            "JsBridgeKidFriendDelegate.$method",
            "Talk to a friend is not in the Dashie Kids store build",
            "refused (no microphone, no capture); a page calling this is stale or its set was mis-built",
        )
        return true
    }

    fun micState(): String {
        if (refused("micState")) return "denied"
        val a = activity() ?: return "ask".also { PersistentLog.warn("KIDFRIEND", "DROP: KIDFRIEND micState - no activity") }
        return KidFriendMic.state(a)
    }

    fun requestMic() {
        if (refused("requestMic")) return
        val a = activity()
        if (a == null) {
            PersistentLog.warn("KIDFRIEND", "DROP: KIDFRIEND requestMic - no activity")
            return
        }
        a.runOnUiThread { KidFriendMic.request(a) }
    }

    fun startCapture(maxSeconds: Int) {
        if (refused("startCapture")) {
            // Answer the page so it does not wait for a transcript that will never come.
            dispatch("kid-friend-capture-error", JSONObject().put("error", "unavailable"))
            return
        }
        capture.start(
            maxSeconds.coerceIn(3, 60),
            onFinal = { text -> dispatch("kid-friend-transcript", JSONObject().put("text", text)) },
            onError = { error -> dispatch("kid-friend-capture-error", JSONObject().put("error", error)) },
        )
    }

    fun cancelCapture() = capture.cancel()

    private fun dispatch(event: String, detail: JSONObject) {
        // detail is serialized JSON (strings escaped by JSONObject), so a kid's quote or apostrophe cannot break it.
        val js = "window.dispatchEvent(new CustomEvent('$event', { detail: $detail }));"
        webView.post { webView.evaluateJavascript(js, null) }
    }
}
