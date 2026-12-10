package com.dashieapp.Dashie.webview.delegates

import android.content.Context
import android.util.Log
import android.webkit.WebView
import com.dashieapp.Dashie.halite.preferences.AlphaSurfaces
import com.dashieapp.Dashie.halite.preferences.ConnectionPreferences
import com.dashieapp.Dashie.halite.preferences.FeatureVisibilityPreferences
import com.dashieapp.Dashie.halite.preferences.HaConfigured
import com.dashieapp.Dashie.halite.preferences.SmartHomePreferences
import com.dashieapp.Dashie.halite.smarthome.ha.HaReplies
import com.dashieapp.Dashie.halite.smarthome.ha.TabletHa
import org.json.JSONObject

/**
 * The Smart Home widget's bridge (HC-STRUCTURE-20261014_SMART_HOME_WIDGET_HA, John 10-14).
 *
 *  - [smartHomeWidgetMode]: THE one answer to "does this tablet show the widget, and where". JS never re-derives it.
 *  - [haInventory] / [haPerform]: the plugin fixture's two Home Assistant calls (`dashie-home-plugin.json`), answered
 *    by [TabletHa], so every action passes its gates (connection mode, a HOUSEHOLD row, this tablet's own HA).
 *    Replies arrive at `window.__dashieHomeReply(requestId, reply)`, shaped exactly as the fixture's.
 *
 * Kid tablets: "off" here (no widget is drawn), AND every action is refused by [TabletHa] at action time. The second
 * is the gate (U 10-14: proximity is the only control on the garage); [com.dashieapp.Dashie.sidebar.KidTabletGate]'s
 * view allow-list (no `home`, no `smart-home`) is a third, drawing-only layer.
 */
class JsBridgeSmartHomeDelegate(
    private val context: Context,
    /** Resolved at CALL time, never held (`stale_webview_refs`): an HA call takes seconds. */
    private val webViewProvider: () -> WebView?,
) {
    init {
        // The page events (login arrived, screensaver up/down) reach the page through this delegate's WebView (HC 11-11).
        com.dashieapp.Dashie.halite.smarthome.SmartHomePageEvents.sink = { js ->
            val wv = webViewProvider()
            if (wv == null) Log.w(TAG, "DROP: SMARTHOME_PAGE_EVENT WebView gone") else wv.post { wv.evaluateJavascript(js, null) }
        }
    }

    fun smartHomeWidgetMode(): String = currentMode(context)

    /** Is Dashie's screensaver/sleep overlay up? The page cannot tell (the WebView stays visible under it). */
    fun smartHomeScreensaverActive(): Boolean = com.dashieapp.Dashie.halite.smarthome.SmartHomePageEvents.screensaverActive

    fun haInventory(requestId: String) = answer(requestId, "haInventory") {
        // The widget opening warms the household list its taps are checked against (Fire 10-14: it was never pulled).
        com.dashieapp.Dashie.halite.smarthome.household.HouseholdSync.pullIfStale(context)
        HaReplies.toJson(TabletHa.inventory(context, force = true))
    }

    fun haPerform(requestId: String, argsJson: String) = answer(requestId, "haPerform") {
        val a = runCatching { JSONObject(argsJson) }.getOrNull()
        val entityId = a?.optString("entityId").orEmpty()
        val action = a?.optString("action").orEmpty()
        if (a == null || entityId.isBlank() || action.isBlank()) {
            Log.w(TAG, "DROP: SMARTHOME_BRIDGE haPerform bad args refused before TabletHa")
            HaReplies.toJson(HaReplies.Perform(false, null, "not_controllable"))
        } else {
            val value = a.opt("value").takeUnless { it == JSONObject.NULL }
            HaReplies.toJson(TabletHa.performEntity(context, entityId, action, value))
        }
    }

    /**
     * The plugin fixture's `perform` (TP-Link) on a tablet (HC 10-26): same args, same replies, so the widget's JS asks a
     * tablet exactly what it asks a phone. Gated here by the widget mode (off ⇒ not_on_tablet, as an old APK answers),
     * then by [com.dashieapp.Dashie.halite.smarthome.tplink.TabletTplink] (kid tablet, household-chosen device).
     */
    fun tplinkPerform(requestId: String, argsJson: String) = answer(requestId, "tplinkPerform") {
        val a = runCatching { JSONObject(argsJson) }.getOrNull()
        when {
            a == null -> { Log.w(TAG, "DROP: SMARTHOME_BRIDGE tplinkPerform bad args refused"); JSONObject().put("ok", false).put("reason", "device_error") }
            currentMode(context) == OFF -> { Log.w(TAG, "DROP: SMARTHOME_BRIDGE tplinkPerform widget off"); JSONObject().put("ok", false).put("reason", "not_on_tablet") }
            else -> com.dashieapp.Dashie.halite.smarthome.tplink.TabletTplink.perform(context, a)
        }
    }

    /** Runs [work] off the main thread and hands its reply to the page. Any throw is `device_error`, never silence. */
    private fun answer(requestId: String, method: String, work: () -> JSONObject) {
        if (!REQUEST_ID.matches(requestId)) {
            Log.w(TAG, "DROP: SMARTHOME_BRIDGE $method bad requestId refused"); return
        }
        Thread {
            val reply = try { work() } catch (e: Exception) {
                Log.w(TAG, "DROP: SMARTHOME_BRIDGE $method threw: ${e.javaClass.simpleName}")
                JSONObject().put("ok", false).put("reason", "device_error")
            }
            deliver(requestId, method, reply)
        }.apply { name = "smarthome-bridge-$method" }.start()
    }

    private fun deliver(requestId: String, method: String, reply: JSONObject) {
        val webView = webViewProvider() ?: run {
            Log.w(TAG, "DROP: SMARTHOME_BRIDGE $method WebView gone before the answer for $requestId"); return
        }
        webView.post {
            // BUNDLE-EXEMPT: __dashieHomeReply — the Smart Home widget is FULL-MODE ONLY (a dashboard layout widget;
            // kiosk has no Dashie account, so smartHomeWidgetMode() is "off" there and nothing calls this bridge).
            // The guarded call REPORTS whether it fired, so a missing module is a DROP, not a timeout blamed on HA.
            webView.evaluateJavascript(
                "(function(){ if (typeof window.__dashieHomeReply === 'function') " +
                    "{ window.__dashieHomeReply(${JSONObject.quote(requestId)}, $reply); return 'ok'; } return 'missing'; })()"
            ) { result ->
                if (result?.contains("ok") != true)
                    Log.w(TAG, "DROP: SMARTHOME_BRIDGE window.__dashieHomeReply missing; $method answer for $requestId dropped")
            }
        }
    }

    companion object {
        private const val TAG = "SmartHomeBridge"
        private val REQUEST_ID = Regex("^[A-Za-z0-9_-]{1,64}$")

        const val REPLACE_HA = "replace_ha"
        const val OWN_BUTTON = "own_button"
        const val OFF = "off"
        val MODES = listOf(REPLACE_HA, OWN_BUTTON, OFF)

        /**
         * John 10-14. The cohort + HA + toggle part is [AlphaSurfaces.smartHome] (ONE place); this only says where:
         *  - (an HA tablet never passes it any more: the toggle that made the widget replace the HA dashboard is retired, HC 11-12);
         *  - a tablet without HA that passes it → its own button, only with Enable Smart Home on ("only if it's turned on");
         *  - everything else, including pre-sync `""`, → off.
         */
        fun mode(accessLevel: String, haConfigured: Boolean, smartHomeEnabled: Boolean, isKidTablet: Boolean): String = when {
            isKidTablet -> OFF
            !AlphaSurfaces.smartHome(accessLevel, haConfigured) -> OFF
            // REPLACE_HA is never returned any more (HC 11-12: John retired the toggle that led to it). It stays in MODES:
            // an OLDER APK can still report it, and the page keeps handling it (widget-mode.js, smart-home-swap.js).
            smartHomeEnabled -> OWN_BUTTON
            else -> OFF
        }

        /** This tablet's mode, from its prefs. The bridge's [smartHomeWidgetMode] and the sidebar's house-button picture
         *  (NativeSidebarController.homeShowsSmartHome) both read it here, so the two cannot disagree. */
        fun currentMode(context: Context): String {
            val conn = ConnectionPreferences(context)
            return mode(FeatureVisibilityPreferences(context).accessLevel, HaConfigured.of(conn),
                SmartHomePreferences(context).enabled, TabletHa.isKidTablet(context))
        }
    }
}
