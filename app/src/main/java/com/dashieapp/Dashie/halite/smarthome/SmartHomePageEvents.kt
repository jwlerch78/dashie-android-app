package com.dashieapp.Dashie.halite.smarthome

import android.util.Log

/**
 * What the tablet tells the dashboard page about the Smart Home widget (HC 11-11; structure
 * HC-STRUCTURE-20261111_HOME_REFRESH_AND_HA_CONNECTION.md, O-approved with changes). Read by
 * `js/core/widget-data/smart-home-refresh-loop.js`; contract row in JS_KOTLIN_CONTRACTS.md, gated by
 * `smart-home-refresh-loop.test.js`, which reads [EVENT] and [KIND_LOGINS] / [KIND_SCREENSAVER] from this file.
 *
 *  - [loginsChanged]: a login was just stored on this tablet (TP-Link keys pushed from a phone, or a sibling pull). The
 *    page re-reads every tile AT ONCE: this is the fix for "keys arrived and every tile still said Sign in" (John, Kingtop).
 *  - [screensaver]: Dashie's screensaver/sleep overlay went up or down. It is native and the WebView stays `visible`
 *    under it (measured on the Fire 10-12), so without this the page would poll all night behind it (O 11-11).
 *    [screensaverActive] is the same fact for a page that loads while the overlay is already up
 *    (`DashieNative.smartHomeScreensaverActive()`).
 *
 * [sink] is set by the bridge delegate, which holds the WebView provider. With no sink, an event is a DROP, never silent.
 */
object SmartHomePageEvents {
    private const val TAG = "SmartHomeRefresh"
    const val EVENT = "smart-home-native-event"
    const val KIND_LOGINS = "logins"
    const val KIND_SCREENSAVER = "screensaver"

    /** Evaluates one line of JS in the dashboard page. Set by JsBridgeSmartHomeDelegate; null before the page exists. */
    @Volatile var sink: ((String) -> Unit)? = null

    @Volatile var screensaverActive: Boolean = false
        private set

    fun loginsChanged(source: String) {
        Log.i(TAG, "SMARTHOME_PAGE_EVENT kind=$KIND_LOGINS source=$source")
        dispatch(KIND_LOGINS, "{kind:'$KIND_LOGINS'}")
    }

    fun screensaver(active: Boolean) {
        if (screensaverActive == active) return
        screensaverActive = active
        // Waking is when someone looks: the next read takes HA's registries fresh, not the kept ones (HC 11-12, E).
        if (!active) com.dashieapp.Dashie.halite.smarthome.ha.TabletHa.forgetRegistries("wake")
        dispatch(KIND_SCREENSAVER, "{kind:'$KIND_SCREENSAVER',active:$active}")
    }

    internal fun script(detail: String) = "window.dispatchEvent(new CustomEvent('$EVENT', { detail: $detail }));"

    private fun dispatch(kind: String, detail: String) {
        val s = sink ?: run { Log.w(TAG, "DROP: SMARTHOME_PAGE_EVENT kind=$kind no page yet"); return }
        runCatching { s(script(detail)) }.onFailure { Log.w(TAG, "DROP: SMARTHOME_PAGE_EVENT kind=$kind ${it.message}") }
    }
}
