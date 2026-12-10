package com.dashieapp.Dashie.webview.delegates

import android.content.Context
import android.webkit.WebView
import com.dashieapp.Dashie.halite.diagnostics.PersistentLog
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.preferences.VideoFeedPreferences
import com.dashieapp.Dashie.halite.smarthome.keys.DeviceKeyPair
import com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder
import com.dashieapp.Dashie.halite.smarthome.relay.Go2rtcMedia
import com.dashieapp.Dashie.halite.smarthome.relay.RelayAdmission
import com.dashieapp.Dashie.halite.smarthome.relay.RelayService
import com.dashieapp.Dashie.halite.smarthome.share.HouseholdKeyList
import com.dashieapp.Dashie.halite.smarthome.share.NonceLedger
import com.dashieapp.Dashie.util.DeviceIdentity
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The relay's WebView TRANSPORT (relay structure §5, O's ruling (ii) + conditions, 10-15). The page's private
 * `relay:<owner>` Realtime channel hands each message here UNOPENED ([relayMessage]); every decision is [RelayService]'s.
 * Replies go back through `window.__dashieRelay.send` (contract row: JS_KOTLIN_CONTRACTS "relay bridge").
 * - Smart Home OFF ⇒ nothing runs and no Keystore key is ever minted (the key's first use creates one).
 * - [relayHeartbeat] every 10 s while a session is up, [relaySignallingLost] on unload/sign-out; both end sessions as
 *   `signalling_lost` through RelaySessions (O condition 2). The 1 s tick runs ONLY while a session exists.
 * - Media is go2rtc ([Go2rtcMedia], decision 5) when the APK carries the library; otherwise admitted offers end `no_media`.
 * One background thread: admission fetches the key list, so nothing here may run on the WebView's thread.
 */
class JsBridgeRelayDelegate(
    context: Context,
    /** Resolved at CALL time, never held (`stale_webview_refs`). */
    private val webViewProvider: () -> WebView?,
) {
    private val app = context.applicationContext
    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "smarthome-relay") }
    private var ticker: ScheduledFuture<*>? = null
    private var toldPage = -1

    private val service by lazy {
        RelayService(
            myDeviceId = { DeviceIdentity.registrationId(app) },
            myKey = { DeviceKeyPair.getOrCreate() },
            admission = RelayAdmission({ HouseholdKeyList.fetch(app) }, NonceLedger(app)::firstUse, ::cameraRefs),
            recheckKeys = { HouseholdKeyList.fetch(app) },
            // Decision 5 (10-15): go2rtc in its own process, when this APK carries it; else every offer ends no_media.
            media = if (Go2rtcMedia.availableIn(app)) Go2rtcMedia(app) else null.also {
                PersistentLog.warn(TAG, "DROP: SMARTHOME_RELAY no go2rtc library in this APK: offers end no_media")
            },
            send = ::deliver,
        )
    }

    fun relayMessage(message: String) {
        if (!SmartHomePreferences(app).enabled) {
            PersistentLog.warn(TAG, "DROP: SMARTHOME_RELAY message refused: Smart Home is off on this tablet"); return
        }
        worker.execute {
            runCatching { service.onMessage(message) }.onFailure {
                PersistentLog.warn(TAG, "DROP: SMARTHOME_RELAY onMessage threw ${it.javaClass.simpleName}")
            }
            updateTicker()
        }
    }

    fun relayHeartbeat() {
        if (SmartHomePreferences(app).enabled) worker.execute { service.sessions.heartbeat(System.currentTimeMillis()) }
    }

    fun relaySignallingLost(reason: String) {
        if (SmartHomePreferences(app).enabled) worker.execute { service.sessions.signallingLost(reason.take(64)); updateTicker() }
    }

    /** The 1 s tick exists only while a session does (O: no standing timer on a kid tablet's boot path). */
    private fun updateTicker() {
        val count = service.sessions.sessions.size
        if (count != toldPage) { toldPage = count; callPage("sessions", count.toString()) }
        val live = count > 0
        if (live && ticker == null) {
            ticker = worker.scheduleAtFixedRate({
                service.tick(System.currentTimeMillis()); updateTicker()
            }, 1, 1, TimeUnit.SECONDS)
        } else if (!live) {
            ticker?.cancel(false); ticker = null
        }
    }

    /** The `cam:` refs this tablet can relay: its rtsp feed rules (the same refs `/feeds` lists). */
    private fun cameraRefs(): Set<String> = VideoFeedPreferences(app).getRules()
        .filter { it.optString("streamSourceType") == "rtsp" && it.optString("id").isNotBlank() }
        .map { FeedCredentialSeeder.PREFIX + it.optString("id") }.toSet()

    private fun deliver(message: String) = callPage("send", JSONObject.quote(message))

    /** `window.__dashieRelay.<fn>(<jsArg>)` on the page; [jsArg] is already a JS literal. */
    private fun callPage(fn: String, jsArg: String) {
        val webView = webViewProvider() ?: run {
            PersistentLog.warn(TAG, "DROP: SMARTHOME_RELAY WebView gone; $fn not delivered"); return
        }
        webView.post {
            // BUNDLE-EXEMPT: __dashieRelay — the relay is FULL-MODE ONLY (it needs the account's private Realtime channel;
            // kiosk has no Dashie account, so nothing there joins or calls this bridge). The guarded call REPORTS whether
            // it fired, so a missing module is a DROP, not a phone timing out with no trace.
            webView.evaluateJavascript(
                "(function(){ if (window.__dashieRelay && typeof window.__dashieRelay.$fn === 'function') " +
                    "{ window.__dashieRelay.$fn($jsArg); return 'ok'; } return 'missing'; })()"
            ) { result ->
                if (result?.contains("ok") != true) PersistentLog.warn(TAG, "DROP: SMARTHOME_RELAY window.__dashieRelay.$fn missing; dropped")
            }
        }
    }

    private companion object { const val TAG = "SmartHomeRelay" }
}
