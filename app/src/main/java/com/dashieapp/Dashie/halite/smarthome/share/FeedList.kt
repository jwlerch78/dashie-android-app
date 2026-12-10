package com.dashieapp.Dashie.halite.smarthome.share

import android.util.Log
import com.dashieapp.Dashie.halite.smarthome.keys.CredentialStore
import com.dashieapp.Dashie.halite.smarthome.keys.FeedCredentialSeeder
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

/**
 * The `POST /feeds` answer: this tablet's camera LIST for a household phone (contract row 210; HC + U 10-15). Shape:
 *   `{"v":1,"cameras":[…],"omitted":[{"ref","reason"}]}`
 *   rtsp:      `{"ref":"cam:<rule id>","name","kind":"rtsp","enabled","rev"}`
 *   HA entity: `{"ref","name","kind":"ha_entity","reason":"plays_through_home_assistant","enabled","rev"}`
 *
 * 🔴 TRIMMED 10-15 (John's decision 4, B/C: the phone never plays a camera itself; it asks a tablet to relay it by
 * `ref`). The play fields (scheme/host/port/path/streams/transport/has_login) are gone: they existed so a phone could
 * build a play URL, and now they only revealed each camera's place on the LAN. U confirmed nothing parsed them.
 * NO LOGIN, EVER, and nothing derived from one. The rule's URL is still parsed (an unplayable one is `omitted`, since a
 * tablet can't relay it either), but only to decide that and to compute `rev`. `rev` changes when the camera or its
 * stored login changes, from the store's `updated_at`; never a hash of the login, which a weak camera password would make
 * guessable offline.
 * Standing rule 2: a rule the phone can't use is returned with a reason or listed in `omitted` with a DROP, never dropped.
 */
object FeedList {
    private const val TAG = "SmartHomeShare"

    fun build(rules: List<JSONObject>, logins: List<CredentialStore.Meta>, transport: String): JSONObject {
        val loginAt = logins.filter { it.ref.startsWith(FeedCredentialSeeder.PREFIX) }.associate { it.ref to (it.updatedAt ?: 0L) }
        val cameras = JSONArray()
        val omitted = JSONArray()
        for (rule in rules) {
            val id = rule.optString("id")
            val ref = FeedCredentialSeeder.PREFIX + id
            if (id.isBlank() || !CredentialStore.REF.matches(ref)) { omit(omitted, ref, "bad_id"); continue }
            val name = rule.optString("name").ifBlank { rule.optString("cameraName") }
            val enabled = rule.optBoolean("enabled", true)
            when (rule.optString("streamSourceType")) {
                "rtsp" -> rtsp(ref, name, enabled, rule.optString("streamSourceUrl"), transport, loginAt[ref])
                    ?.let(cameras::put) ?: omit(omitted, ref, "unplayable_url")
                "entity" -> cameras.put(JSONObject().put("ref", ref).put("name", name).put("kind", "ha_entity")
                    .put("reason", "plays_through_home_assistant").put("enabled", enabled)
                    .put("rev", rev("ha_entity", rule.optString("cameraEntityId"), name, enabled.toString())))
                else -> omit(omitted, ref, "not_playable_on_phone")
            }
        }
        return JSONObject().put("v", 1).put("cameras", cameras).put("omitted", omitted)
    }

    private fun rtsp(ref: String, name: String, enabled: Boolean, url: String, transport: String, loginAt: Long?): JSONObject? {
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase()?.takeIf { it == "rtsp" || it == "rtsps" } ?: return null
        val host = u.host?.takeIf { it.isNotBlank() } ?: return null
        val port = if (u.port > 0) u.port else if (scheme == "rtsps") 322 else 554
        val pathAndQuery = (u.rawPath?.ifBlank { null } ?: "/") + (u.rawQuery?.let { "?$it" } ?: "")
        return JSONObject().put("ref", ref).put("name", name).put("kind", "rtsp").put("enabled", enabled)
            .put("rev", rev("rtsp", scheme, host, port.toString(), pathAndQuery, name, transport, enabled.toString()) +
                "." + (loginAt ?: 0L))
    }

    private fun omit(omitted: JSONArray, ref: String, reason: String) {
        Log.w(TAG, "DROP: SMARTHOME_FEEDS camera not offered to phones ref=$ref reason=$reason")
        omitted.put(JSONObject().put("ref", ref).put("reason", reason))
    }

    private fun rev(vararg parts: String): String =
        MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray()).take(6)
            .joinToString("") { "%02x".format(it) }
}
