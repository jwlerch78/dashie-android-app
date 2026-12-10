package com.dashieapp.Dashie.webview.delegates

import android.content.Context
import com.dashieapp.Dashie.halite.auth.KidsRefreshStore
import org.json.JSONObject

/**
 * The page's door to the Dashie Kids refresh credential (U 11-09). Three methods, one contract with
 * js/data/auth/kids-refresh-credential.js (JS_KOTLIN_CONTRACTS "KIDS REFRESH CREDENTIAL"): get returns "" or
 * {"token","deviceId"} JSON, set returns whether it was stored, clear forgets it. The token is never logged.
 */
class JsBridgeKidsRefreshDelegate(context: Context, private val store: KidsRefreshStore = KidsRefreshStore(context)) {

    fun get(): String = store.read()?.let { JSONObject().put("token", it.token).put("deviceId", it.deviceId).toString() } ?: ""

    fun set(token: String?, deviceId: String?): Boolean = store.write(token.orEmpty(), deviceId.orEmpty())

    fun clear() { store.clear() }
}
