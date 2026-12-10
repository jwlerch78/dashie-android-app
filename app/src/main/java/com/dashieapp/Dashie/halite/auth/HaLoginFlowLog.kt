package com.dashieapp.Dashie.halite.auth

import org.json.JSONObject

/**
 * What HaLoginActivity may log about a login-flow step's 200 response (D-476): its SHAPE, never its values. A completed
 * step's `result` IS the auth code HA exchanges for tokens (HaLoginActivity.exchangeCodeForToken), and `Log.d` is not
 * stripped from release builds (proguard-rules.pro has no `-assumenosideeffects`), so logging the raw body put a live
 * credential in a shipping app's logcat. `type` and `step_id` are HA's fixed step names ("create_entry", "mfa"), not
 * user data.
 */
object HaLoginFlowLog {
    fun describe(json: JSONObject): String =
        "type=${json.optString("type", "-")} step_id=${json.optString("step_id", "-")} " +
            "keys=${json.keys().asSequence().sorted().toList()}"
}
